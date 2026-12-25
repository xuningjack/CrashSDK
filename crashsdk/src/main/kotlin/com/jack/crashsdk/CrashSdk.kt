package com.jack.crashsdk

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.Process
import android.util.Log
import com.jack.crashsdk.anr.ExitInfoReconciler
import com.jack.crashsdk.anr.SigQuitAnrEngine
import com.jack.crashsdk.internal.NativeBridge
import com.jack.crashsdk.kotlin.IsolatedThreadJavaEngine
import com.jack.crashsdk.kotlin.SafeModeManager
import com.jack.crashsdk.model.CrashCategory
import com.jack.crashsdk.model.CrashRecord
import com.jack.crashsdk.model.CrashSummary
import com.jack.crashsdk.model.OomSnapshot
import com.jack.crashsdk.model.SafeModeLevel
import com.jack.crashsdk.model.SafeModeState
import com.jack.crashsdk.nativecrash.SignalNativeCrashEngine
import com.jack.crashsdk.oom.CompositeOomEngine
import com.jack.crashsdk.spi.CrashEventSink
import com.jack.crashsdk.spi.IAnrEngine
import com.jack.crashsdk.spi.ICrashUploader
import com.jack.crashsdk.spi.IJavaCrashEngine
import com.jack.crashsdk.spi.ILogStoreEngine
import com.jack.crashsdk.spi.INativeCrashEngine
import com.jack.crashsdk.spi.IOomEngine
import com.jack.crashsdk.store.MmapTombstoneStore
import com.jack.crashsdk.upload.TieredCrashUploader
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * CrashSDK 2.0 唯一顶层微内核门面（全 Kotlin 实现）
 */
object CrashSdk {
    private const val TAG = "CrashSDK"

    private val initialized = AtomicBoolean(false)
    private val foregroundActivities = AtomicInteger(0)
    private val customTags = ConcurrentHashMap<String, String>()
    private val crashObservers = CopyOnWriteArraySet<(CrashRecord) -> Unit>()
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "CrashSdk-IO").apply { isDaemon = true }
    }

    @Volatile
    internal var startTimeMs: Long = System.currentTimeMillis()
        private set

    @Volatile
    internal var currentPage: String = "unknown"
        private set

    @Volatile
    internal var isForeground: Boolean = false
        private set

    @Volatile
    internal var processName: String = "unknown"
        private set

    @Volatile
    private lateinit var config: CrashSdkConfig

    @Volatile
    private lateinit var logStore: ILogStoreEngine

    @Volatile
    private lateinit var uploader: ICrashUploader

    @Volatile
    private var javaEngine: IJavaCrashEngine? = null

    @Volatile
    private var nativeEngine: INativeCrashEngine? = null

    @Volatile
    private var anrEngine: IAnrEngine? = null

    @Volatile
    private var oomEngine: IOomEngine? = null

    @Volatile
    private lateinit var safeModeManager: SafeModeManager

    @Volatile
    private var safeModeState: SafeModeState = SafeModeState(0, SafeModeLevel.NORMAL)

    private lateinit var rootDir: File
    private lateinit var tombstoneDir: File

    fun init(sdkConfig: CrashSdkConfig) {
        if (!initialized.compareAndSet(false, true)) return

        config = sdkConfig
        startTimeMs = System.currentTimeMillis()
        val app = sdkConfig.application
        processName = resolveProcessName(app)

        rootDir = File(app.filesDir, "crashsdk_v2").apply { mkdirs() }
        tombstoneDir = File(rootDir, "tombstones").apply { mkdirs() }

        // 1. 安装高性能 mmap 本地存储引擎（彻底替代 OrmLite SQLite）
        logStore = sdkConfig.logStoreEngine ?: MmapTombstoneStore()
        logStore.install(app, rootDir)

        // 2. 启动连续闪退三级安全自愈检测（<5s 记为启动闪退）
        safeModeManager = SafeModeManager(rootDir)
        safeModeState = safeModeManager.onProcessStart()
        if (safeModeState.level != SafeModeLevel.NORMAL) {
            logBreadcrumb("W", TAG, "SafeMode triggered: count=${safeModeState.consecutiveStartupCrashCount}, level=${safeModeState.level}")
            sdkConfig.onSafeModeTriggered?.invoke(safeModeState)
        }

        // 3. 安装分级上传器
        uploader = sdkConfig.uploader ?: TieredCrashUploader(sdkConfig.uploadEndpoint, sdkConfig.debuggable)

        val sink = CrashEventSink { record ->
            val savedFile = logStore.commitRecordSync(record)
            val savedRecord = record.copy(storageFile = savedFile)
            sdkConfig.onCrashCapturedListener?.invoke(savedRecord)
            crashObservers.forEach { observer -> runCatching { observer(savedRecord) } }
            if (sdkConfig.debuggable) {
                Log.i(TAG, "Captured ${record.summary.category} -> ${savedFile.absolutePath}")
            }
        }

        // 4. 注册 Activity 生命周期面包屑自动追踪
        registerLifecycleTracker(app)

        // 5. 按配置装配四大现代收集引擎（SPI 解耦）
        if (sdkConfig.enableOomMonitor) {
            oomEngine = (sdkConfig.oomEngine ?: CompositeOomEngine()).also {
                it.install(app, sink)
            }
        }
        if (sdkConfig.enableJavaCrash) {
            javaEngine = (sdkConfig.javaEngine ?: IsolatedThreadJavaEngine(oomEngine)).also {
                it.install(app, sink)
            }
        }
        if (sdkConfig.enableNativeCrash) {
            nativeEngine = (sdkConfig.nativeEngine ?: SignalNativeCrashEngine()).also {
                it.install(app, tombstoneDir, sink)
            }
        }
        if (sdkConfig.enableAnrMonitor) {
            anrEngine = (sdkConfig.anrEngine ?: SigQuitAnrEngine()).also {
                it.install(app, sink)
            }
        }

        logBreadcrumb(
            "I",
            TAG,
            "CrashSDK 2.0 initialized: proc=$processName, native=${nativeEngine?.name}, anr=${anrEngine?.name}, oom=${oomEngine?.name}, store=${logStore.name}"
        )

        // 6. 同步归档上一次崩溃遗留的轻量 Native Tombstone（仅几 KB，避免首屏查询出现时序空窗）
        val reconciledNativePids = reconcileNativeTombstones(sink)

        // 7. 首屏 IdleHandler 后台执行 Android 11+ ApplicationExitInfo 兜底对账（按 PID 去重）+ 历史补传
        Looper.getMainLooper().queue.addIdleHandler {
            ioExecutor.execute {
                ExitInfoReconciler.reconcile(app, rootDir, sink, reconciledNativePids)
                triggerUploadPendingInternal()
            }
            false
        }

        // 8. 启动满 5 秒后清除连续启动闪退计数，标记本次冷启动健康
        android.os.Handler(Looper.getMainLooper()).postDelayed({
            safeModeManager.markStartupHealthy()
        }, 5000L)
    }

    fun isInitialized(): Boolean = initialized.get()

    fun addCrashCapturedObserver(observer: (CrashRecord) -> Unit) {
        crashObservers.add(observer)
    }

    fun removeCrashCapturedObserver(observer: (CrashRecord) -> Unit) {
        crashObservers.remove(observer)
    }

    fun logBreadcrumb(level: String, tag: String, message: String) {
        if (!initialized.get()) return
        logStore.appendBreadcrumb(level, tag, message)
    }

    fun readRecentBreadcrumbs(): String {
        if (!initialized.get()) return ""
        return logStore.readRecentBreadcrumbs()
    }

    fun putTag(key: String, value: String) {
        if (customTags.size >= 50 && !customTags.containsKey(key)) return
        val k = key.take(100)
        val v = value.take(500)
        customTags[k] = v
        nativeEngine?.putCustomHeader(k, v)
    }

    fun setUserId(userId: String) {
        putTag("user_id", userId.ifBlank { "anonymous" })
    }

    fun getCustomTagsSnapshot(): Map<String, String> = HashMap(customTags)

    fun getSafeModeState(): SafeModeState = safeModeState

    fun getNativeEngineName(): String = nativeEngine?.name ?: "disabled"

    fun listPendingReportFiles(): List<File> {
        if (!initialized.get()) return emptyList()
        return logStore.listPendingFiles()
    }

    fun clearAllLocalReports() {
        if (!initialized.get()) return
        logStore.clearAll()
        tombstoneDir.listFiles()?.forEach { it.delete() }
    }

    fun dumpRecentAnrHistory(): String = anrEngine?.dumpRecentMessageHistory() ?: "ANR engine disabled"

    fun captureOomSnapshot(): OomSnapshot? = oomEngine?.captureSnapshotNow()

    fun triggerUploadNow(onFinished: ((Int) -> Unit)? = null) {
        if (!initialized.get()) return
        ioExecutor.execute {
            val count = triggerUploadPendingInternal()
            onFinished?.invoke(count)
        }
    }

    // ---- 压测验证快捷触发接口（仅供 Demo / QA 使用） ----
    fun testTriggerNativeSigsegv() {
        nativeEngine?.triggerTestSigsegv()
    }

    fun testTriggerNativeSigabrt() {
        nativeEngine?.triggerTestSigabrt()
    }

    fun testTriggerCppException() {
        nativeEngine?.triggerTestCppException()
    }

    fun testTriggerSigQuitAnr() {
        anrEngine?.triggerDiagnosticSigQuitTest()
    }

    internal fun buildSummary(
        category: CrashCategory,
        threadName: String,
        message: String,
        topFrames: List<String>
    ): CrashSummary {
        val fingerprint = computeFingerprint(category, topFrames, message)
        return CrashSummary(
            recordId = UUID.randomUUID().toString(),
            category = category,
            fingerprint = fingerprint,
            timestampMs = System.currentTimeMillis(),
            processName = processName,
            appVersion = if (::config.isInitialized) config.appVersion else "unknown",
            osVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            threadName = threadName,
            isForeground = isForeground,
            currentPage = currentPage,
            uptimeMs = (System.currentTimeMillis() - startTimeMs).coerceAtLeast(0L),
            message = message.take(512),
            topFrames = topFrames.take(5)
        )
    }

    internal fun computeFingerprint(
        category: CrashCategory,
        frames: List<String>,
        fallbackMsg: String
    ): String {
        val cleaned = frames
            .filterNot { it.startsWith("android.os.Handler.") || it.startsWith("com.android.internal.os.ZygoteInit") }
            .take(3)
            .joinToString("|")
            .ifBlank { fallbackMsg.take(128) }
        val raw = "${category.code}::$cleaned"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    private fun reconcileNativeTombstones(sink: CrashEventSink): Set<Int> {
        val engine = nativeEngine ?: return emptySet()
        val pending = engine.collectPendingTombstones(tombstoneDir)
        val reconciledPids = HashSet<Int>()
        val pidRegex = Regex("""PID:\s*(\d+)""")

        for (file in pending) {
            runCatching {
                val rawContent = file.readText()
                pidRegex.find(rawContent)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
                    reconciledPids.add(it)
                }

                // 二阶段安全符号解码：仅在正常冷启动进程调用 abi::__cxa_demangle
                val decodedContent = demangleTombstoneSymbols(rawContent)
                val category = if (decodedContent.contains("CPP_EXCEPTION")) {
                    CrashCategory.CPP_EXCEPTION
                } else {
                    CrashCategory.NATIVE_SIGNAL
                }

                val faultPcLine = decodedContent.lineSequence().firstOrNull { it.startsWith("Fault PC:") }
                val callerLrLine = decodedContent.lineSequence().firstOrNull { it.startsWith("Caller LR:") }
                val backtraceLines = decodedContent.lineSequence()
                    .map { it.trim() }
                    .filter { it.startsWith("#") }
                    .toList()

                // 优先定位第一条带有明确符号名且非系统 libc / 信号处理器本身的具体 Native 崩溃位置
                val isBusinessNativeFrame: (String) -> Boolean = { line ->
                    !line.contains("libc.so") &&
                        !line.contains("libsigchain.so") &&
                        !line.contains("cppTerminateHandler") &&
                        !line.contains("signalHandler") &&
                        !line.contains("dumpBacktraceSafe") &&
                        !line.contains("__cxa_") &&
                        !line.contains("std::__terminate") &&
                        !line.contains("libart.so") &&
                        !line.contains("<unmapped>")
                }
                val primaryNativeFrame = backtraceLines.firstOrNull { it.contains("(") && isBusinessNativeFrame(it) }
                    ?: backtraceLines.firstOrNull(isBusinessNativeFrame)
                    ?: faultPcLine?.removePrefix("Fault PC:")?.trim()
                    ?: backtraceLines.firstOrNull()
                    ?: "unknown_native_frame"

                val primaryKotlinFrame = decodedContent.lineSequence()
                    .map { it.trim() }
                    .firstOrNull { it.startsWith("at ") }

                val firstLine = decodedContent.lineSequence()
                    .firstOrNull { it.startsWith("Signal:") || it.startsWith("What:") || it.startsWith("Exception:") }
                    ?: "Native crash tombstone"

                val crashLocationHeader = buildString {
                    appendLine(">>> Crash Location (精确崩溃定位) <<<")
                    appendLine("  Native Frame : $primaryNativeFrame")
                    if (!faultPcLine.isNullOrBlank()) appendLine("  $faultPcLine")
                    if (!callerLrLine.isNullOrBlank()) appendLine("  $callerLrLine")
                    if (!primaryKotlinFrame.isNullOrBlank()) {
                        appendLine("  Kotlin Caller: $primaryKotlinFrame")
                    }
                    appendLine()
                }

                val summaryMessage = buildString {
                    append(firstLine)
                    append(" | Native=")
                    append(primaryNativeFrame)
                    if (!primaryKotlinFrame.isNullOrBlank()) {
                        append(" | Caller=")
                        append(primaryKotlinFrame)
                    }
                }

                val summary = buildSummary(
                    category = category,
                    threadName = "native",
                    message = summaryMessage,
                    topFrames = backtraceLines.take(5)
                )
                sink.onCrashCaptured(
                    CrashRecord(
                        summary = summary,
                        detailText = crashLocationHeader + decodedContent,
                        breadcrumbs = readRecentBreadcrumbs(),
                        customTags = getCustomTagsSnapshot()
                    )
                )
                file.delete()
            }
        }
        return reconciledPids
    }

    private fun demangleTombstoneSymbols(content: String): String {
        if (!NativeBridge.isLoaded) return content
        val symRegex = Regex("""\((_Z[0-9A-Za-z_]+)\+(\d+)\)""")
        return symRegex.replace(content) { match ->
            val mangled = match.groupValues[1]
            val offset = match.groupValues[2]
            val decoded = runCatching { NativeBridge.nativeDemangleSymbol(mangled) }.getOrDefault(mangled)
            "($decoded+$offset)"
        }
    }

    private fun triggerUploadPendingInternal(): Int {
        val files = logStore.listPendingFiles(maxCount = 20)
        var uploaded = 0
        for (file in files) {
            val ok = uploader.uploadP1Archive(file)
            if (ok) {
                logStore.deleteUploadedFile(file)
                uploaded++
            }
        }
        return uploaded
    }

    private fun registerLifecycleTracker(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                currentPage = activity.javaClass.simpleName
                logBreadcrumb("I", "Page", "onCreate: $currentPage")
            }

            override fun onActivityStarted(activity: Activity) {
                val count = foregroundActivities.incrementAndGet()
                isForeground = count > 0
                currentPage = activity.javaClass.simpleName
                nativeEngine?.updateAppState(isForeground, currentPage)
            }

            override fun onActivityResumed(activity: Activity) {
                currentPage = activity.javaClass.simpleName
                nativeEngine?.updateAppState(true, currentPage)
                logBreadcrumb("I", "Page", "onResume: $currentPage")
            }

            override fun onActivityPaused(activity: Activity) {}

            override fun onActivityStopped(activity: Activity) {
                val count = foregroundActivities.decrementAndGet().coerceAtLeast(0)
                isForeground = count > 0
                nativeEngine?.updateAppState(isForeground, currentPage)
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

            override fun onActivityDestroyed(activity: Activity) {
                logBreadcrumb("I", "Page", "onDestroy: ${activity.javaClass.simpleName}")
            }
        })
    }

    private fun resolveProcessName(app: Application): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return Application.getProcessName() ?: app.packageName
        }
        return runCatching {
            File("/proc/${Process.myPid()}/cmdline").readText().trim('\u0000', ' ', '\n')
        }.getOrDefault(app.packageName)
    }
}
