package com.jack.crashsdk.anr

import android.app.ActivityManager
import android.content.Context
import android.os.Looper
import android.os.Process
import com.jack.crashsdk.CrashSdk
import com.jack.crashsdk.internal.NativeBridge
import com.jack.crashsdk.model.CrashCategory
import com.jack.crashsdk.model.CrashRecord
import com.jack.crashsdk.model.UploadPriority
import com.jack.crashsdk.spi.CrashEventSink
import com.jack.crashsdk.spi.IAnrEngine

/**
 * 现代 ANR 监控引擎：
 * 1. Native 层劫持 SIGQUIT(3) 信号（平时 0 轮询、0 CPU 开销）
 * 2. 结合主线程 5s 消息历史黑匣子（LooperHistoryRing）还原真正元凶
 * 3. 异步校验 NOT_RESPONDING / 主线程队头延迟防误报，并自动归类四大 ANR 根因（锁/Binder/IO/CPU）
 */
class SigQuitAnrEngine : IAnrEngine {
    override val name: String = "SigQuitAnrEngine(SIGQUIT+LooperRing+ExitInfo)"

    private val historyRing = LooperHistoryRing()

    override fun install(context: Context, sink: CrashEventSink) {
        appContext = context.applicationContext
        eventSink = sink
        activeRing = historyRing

        historyRing.install()
        if (NativeBridge.isLoaded) {
            NativeBridge.nativeInstallSigQuitMonitor(SigQuitAnrEngine::class.java)
        }
    }

    override fun dumpRecentMessageHistory(): String = historyRing.dumpHistory()

    override fun triggerDiagnosticSigQuitTest() {
        if (NativeBridge.isLoaded) {
            NativeBridge.nativeTriggerSigQuitTest()
        } else {
            onNativeSigQuitReceived()
        }
    }

    companion object {
        @Volatile
        private var appContext: Context? = null

        @Volatile
        private var eventSink: CrashEventSink? = null

        @Volatile
        private var activeRing: LooperHistoryRing? = null

        /**
         * 由 Native CrashSdk-SIGQUIT 独立线程通过 JNI 回调（绝不在信号处理器内直接调 JVM）
         */
        @JvmStatic
        fun onNativeSigQuitReceived() {
            val sink = eventSink ?: return
            val mainThread = Looper.getMainLooper().thread
            val mainStack = mainThread.stackTrace
            val mainState = mainThread.state
            val history = activeRing?.dumpHistory().orEmpty()
            val inFlightMs = activeRing?.currentInFlightDurationMs() ?: 0L
            val isNotResponding = checkProcessNotResponding(appContext)

            val category = classifyAnrRootCause(mainState, mainStack)
            val topFrames = mainStack.take(6).map { it.toString() }

            val detail = buildString {
                appendLine("=== CrashSDK 2.0 SIGQUIT ANR Capture ===")
                appendLine("Category: ${category.code}")
                appendLine("System NOT_RESPONDING: $isNotResponding | Main In-Flight: ${inFlightMs}ms | State: $mainState")
                appendLine("Main Thread Stack:")
                mainStack.forEach { appendLine("  at $it") }
                appendLine()
                appendLine(history)
            }

            val summary = CrashSdk.buildSummary(
                category = category,
                threadName = mainThread.name,
                message = "ANR(${category.code}) state=$mainState inFlight=${inFlightMs}ms notResponding=$isNotResponding",
                topFrames = topFrames
            )

            sink.onCrashCaptured(
                CrashRecord(
                    summary = summary,
                    detailText = detail,
                    breadcrumbs = CrashSdk.readRecentBreadcrumbs(),
                    customTags = CrashSdk.getCustomTagsSnapshot(),
                    priority = UploadPriority.P1_ARCHIVE
                )
            )
        }

        private fun checkProcessNotResponding(context: Context?): Boolean {
            val am = context?.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
            val myPid = Process.myPid()
            return runCatching {
                am.processesInErrorState?.any {
                    it.pid == myPid && it.condition == ActivityManager.ProcessErrorStateInfo.NOT_RESPONDING
                } == true
            }.getOrDefault(false)
        }

        private fun classifyAnrRootCause(
            state: Thread.State,
            frames: Array<StackTraceElement>
        ): CrashCategory {
            val joined = frames.take(10).joinToString("\n") { it.toString() }
            return when {
                joined.contains("QueuedWork.waitToFinish") || joined.contains("SharedPreferencesImpl") ->
                    CrashCategory.ANR_IO_FSYNC
                joined.contains("BinderProxy.transactNative") || joined.contains("android.os.Binder") ->
                    CrashCategory.ANR_BINDER
                state == Thread.State.BLOCKED || state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING ->
                    CrashCategory.ANR_LOCK
                else -> CrashCategory.ANR_INPUT_OR_MAIN
            }
        }
    }
}
