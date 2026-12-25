package com.jack.crashsdk.kotlin

import android.content.Context
import android.os.DeadObjectException
import android.os.DeadSystemException
import android.os.Build
import com.jack.crashsdk.CrashSdk
import com.jack.crashsdk.model.CrashCategory
import com.jack.crashsdk.model.CrashRecord
import com.jack.crashsdk.model.UploadPriority
import com.jack.crashsdk.spi.CrashEventSink
import com.jack.crashsdk.spi.IJavaCrashEngine
import com.jack.crashsdk.spi.IOomEngine
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 现代原生 Java/Kotlin Crash 收集引擎：
 * 1. 预热独立干净 Dump 线程（防 StackOverflowError / OOM 崩溃线程自身二次崩溃）
 * 2. AtomicBoolean 并发重入熔断
 * 3. 同步完成 <50ms 原子落盘后再无条件委托 oldHandler（彻底修复旧版 AsyncTask 丢单缺陷）
 */
class IsolatedThreadJavaEngine(
    private val oomEngine: IOomEngine? = null
) : IJavaCrashEngine {

    override val name: String = "IsolatedThreadJavaEngine"

    private val handling = AtomicBoolean(false)
    private val lock = Object()

    @Volatile
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    @Volatile
    private var pendingThread: Thread? = null

    @Volatile
    private var pendingThrowable: Throwable? = null

    @Volatile
    private var doneLatch: CountDownLatch? = null

    @Volatile
    private var dumpThreadAlive: Boolean = false

    override fun install(context: Context, sink: CrashEventSink) {
        startReservedDumperThread(sink)

        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (handling.compareAndSet(false, true)) {
                runCatching {
                    if (dumpThreadAlive) {
                        val latch = CountDownLatch(1)
                        synchronized(lock) {
                            pendingThread = thread
                            pendingThrowable = throwable
                            doneLatch = latch
                            lock.notifyAll()
                        }
                        // 崩溃线程最多等待 3 秒确保同步原子落盘，绝不永久阻塞
                        latch.await(3000L, TimeUnit.MILLISECONDS)
                    } else {
                        handleCrashSafely(thread, throwable, sink)
                    }
                }
            }
            // 无条件链式转交前任 UncaughtExceptionHandler（兼容系统默认杀进程与三方 SDK）
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    private fun startReservedDumperThread(sink: CrashEventSink) {
        val thread = Thread({
            dumpThreadAlive = true
            while (true) {
                var targetThread: Thread? = null
                var targetThrowable: Throwable? = null
                var latch: CountDownLatch? = null
                synchronized(lock) {
                    while (pendingThrowable == null) {
                        try {
                            lock.wait()
                        } catch (_: InterruptedException) {
                            dumpThreadAlive = false
                            return@Thread
                        }
                    }
                    targetThread = pendingThread
                    targetThrowable = pendingThrowable
                    latch = doneLatch
                    pendingThread = null
                    pendingThrowable = null
                    doneLatch = null
                }
                try {
                    if (targetThread != null && targetThrowable != null) {
                        handleCrashSafely(targetThread!!, targetThrowable!!, sink)
                    }
                } finally {
                    latch?.countDown()
                }
            }
        }, "CrashSdk-JavaDumper")
        thread.isDaemon = true
        thread.priority = Thread.MAX_PRIORITY
        thread.start()
    }

    private fun handleCrashSafely(thread: Thread, throwable: Throwable, sink: CrashEventSink) {
        val category = classifyThrowable(throwable)
        val stackString = formatStackTrace(throwable)
        val topFrames = throwable.stackTrace.take(8).map { it.toString() }

        val oomDiagnostic = if (throwable is OutOfMemoryError) {
            oomEngine?.onJavaOomCaught(throwable).orEmpty()
        } else {
            ""
        }

        val detail = buildString {
            appendLine("=== Java/Kotlin Uncaught Exception ===")
            appendLine("Category: ${category.code}")
            appendLine("Thread: ${thread.name} (id=${thread.id})")
            appendLine("Page: ${CrashSdk.currentPage} | Foreground: ${CrashSdk.isForeground}")
            appendLine("StackTrace:")
            appendLine(stackString)
            if (oomDiagnostic.isNotBlank()) {
                appendLine("=== OOM Deep Diagnostic ===")
                appendLine(oomDiagnostic)
            }
        }

        val summary = CrashSdk.buildSummary(
            category = category,
            threadName = thread.name,
            message = "${throwable.javaClass.name}: ${throwable.message.orEmpty()}",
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

    private fun classifyThrowable(t: Throwable): CrashCategory {
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is OutOfMemoryError) {
                val msg = cur.message.orEmpty()
                return when {
                    msg.contains("pthread_create", ignoreCase = true) -> CrashCategory.JAVA_OOM_THREAD
                    msg.contains("Too many open files", ignoreCase = true) ||
                        msg.contains("Could not allocate JNI Env", ignoreCase = true) -> CrashCategory.JAVA_OOM_FD
                    else -> CrashCategory.JAVA_OOM_HEAP
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && cur is DeadSystemException) {
                return CrashCategory.OS_SYSTEM_NOISE
            }
            if (cur is DeadObjectException) {
                return CrashCategory.OS_SYSTEM_NOISE
            }
            cur = cur.cause
        }
        return CrashCategory.JAVA_CRASH
    }

    private fun formatStackTrace(t: Throwable): String {
        val sw = StringWriter(1024)
        PrintWriter(sw).use { t.printStackTrace(it) }
        return sw.toString()
    }
}
