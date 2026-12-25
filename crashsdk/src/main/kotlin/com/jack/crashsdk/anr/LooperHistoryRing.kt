package com.jack.crashsdk.anr

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Printer

/**
 * 主线程 5~10s 消息调度历史黑匣子（彻底告别每秒 Thread.getAllStackTraces() 引发的 STW 卡顿）：
 * - 记录每条消息的 WallTime（墙钟耗时）与 ThreadCpuTime（主线程真实 CPU 耗时）
 * - <50ms 快消息自动合并计数；>=300ms 慢消息触发单次仅针对主线程的定向抓栈
 */
internal class LooperHistoryRing(
    private val slowThresholdMs: Long = 300L,
    private val maxEntries: Int = 120
) : Printer {

    data class MessageEntry(
        val startElapsedMs: Long,
        val wallTimeMs: Long,
        val cpuTimeMs: Long,
        val count: Int,
        val targetInfo: String,
        val mainThreadStack: String = ""
    )

    private val entries = ArrayDeque<MessageEntry>(maxEntries)
    private val lock = Any()

    private val samplerThread = HandlerThread("CrashSdk-SlowMsgSampler", Process.THREAD_PRIORITY_BACKGROUND).apply {
        start()
    }
    private val samplerHandler = Handler(samplerThread.looper)

    @Volatile
    private var currentStartWallMs: Long = 0L

    @Volatile
    private var currentStartCpuMs: Long = 0L

    @Volatile
    private var currentMsgTag: String = ""

    @Volatile
    private var lastCapturedSlowStack: String = ""

    private val slowStackRunnable = Runnable {
        // 严禁调用 Thread.getAllStackTraces()！仅定向抓取主线程堆栈，消除全局 SuspendAll STW
        val frames = Looper.getMainLooper().thread.stackTrace
        lastCapturedSlowStack = frames.take(20).joinToString("\n") { "  at $it" }
    }

    fun install() {
        Looper.getMainLooper().setMessageLogging(this)
    }

    override fun println(x: String?) {
        if (x == null) return
        if (x.startsWith(">>>>> Dispatching to")) {
            currentStartWallMs = SystemClock.elapsedRealtime()
            currentStartCpuMs = SystemClock.currentThreadTimeMillis()
            currentMsgTag = x.removePrefix(">>>>> Dispatching to ").take(96)
            lastCapturedSlowStack = ""
            samplerHandler.postDelayed(slowStackRunnable, slowThresholdMs)
        } else if (x.startsWith("<<<<< Finished to")) {
            samplerHandler.removeCallbacks(slowStackRunnable)
            if (currentStartWallMs == 0L) return
            val wall = (SystemClock.elapsedRealtime() - currentStartWallMs).coerceAtLeast(0L)
            val cpu = (SystemClock.currentThreadTimeMillis() - currentStartCpuMs).coerceAtLeast(0L)
            recordEntry(currentStartWallMs, wall, cpu, currentMsgTag, lastCapturedSlowStack)
            currentStartWallMs = 0L
        }
    }

    private fun recordEntry(startMs: Long, wallMs: Long, cpuMs: Long, tag: String, stack: String) {
        synchronized(lock) {
            if (wallMs < 50L && entries.isNotEmpty() && entries.last().targetInfo == "FAST_BATCH") {
                val prev = entries.removeLast()
                entries.addLast(
                    prev.copy(
                        wallTimeMs = prev.wallTimeMs + wallMs,
                        cpuTimeMs = prev.cpuTimeMs + cpuMs,
                        count = prev.count + 1
                    )
                )
                return
            }
            if (entries.size >= maxEntries) {
                entries.removeFirst()
            }
            val label = if (wallMs < 50L) "FAST_BATCH" else tag
            entries.addLast(MessageEntry(startMs, wallMs, cpuMs, 1, label, stack))
        }
    }

    fun currentInFlightDurationMs(): Long {
        val start = currentStartWallMs
        return if (start > 0L) (SystemClock.elapsedRealtime() - start).coerceAtLeast(0L) else 0L
    }

    fun dumpHistory(): String = synchronized(lock) {
        buildString {
            appendLine("--- Main Looper Recent Message History ---")
            val inFlight = currentInFlightDurationMs()
            if (inFlight > 0L) {
                appendLine("[IN-FLIGHT] wall=${inFlight}ms msg=$currentMsgTag")
            }
            for (e in entries.takeLast(30)) {
                appendLine("wall=${e.wallTimeMs}ms cpu=${e.cpuTimeMs}ms count=${e.count} msg=${e.targetInfo}")
                if (e.mainThreadStack.isNotEmpty()) {
                    appendLine(e.mainThreadStack)
                }
            }
        }
    }
}
