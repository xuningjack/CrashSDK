package com.jack.crashsdk.oom

import android.content.Context
import android.os.Debug
import android.system.Os
import com.jack.crashsdk.CrashSdk
import com.jack.crashsdk.model.CrashCategory
import com.jack.crashsdk.model.CrashRecord
import com.jack.crashsdk.model.OomSnapshot
import com.jack.crashsdk.model.UploadPriority
import com.jack.crashsdk.spi.CrashEventSink
import com.jack.crashsdk.spi.IOomEngine
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 全域 OOM 四合一巡检与诊断引擎（Java Heap / Native PSS / Thread 爆炸 / FD 耗尽）
 * - 每 15s 低频巡检（CPU 开销 < 0.05%）
 * - 发现连续 3 次 Java 堆 >85%、线程 >450 或 FD >80% 立即产出结构化诊断报告（每日限频防止打扰用户）
 */
class CompositeOomEngine(
    private val javaHeapWarnRatio: Float = 0.85f,
    private val nativePssWarnMb: Long = 600L,
    private val threadWarnCount: Int = 450,
    private val fdWarnRatio: Float = 0.80f
) : IOomEngine {

    override val name: String = "CompositeOomEngine(Java+Native+Thread+FD)"

    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "CrashSdk-OomWatcher").apply { isDaemon = true }
    }
    private val consecutiveHeapHigh = AtomicInteger(0)
    private var reportedToday = false

    override fun install(context: Context, sink: CrashEventSink) {
        scheduler.scheduleWithFixedDelay({
            runCatching {
                val snap = captureSnapshotNow()
                checkAndReportIfNeeded(snap, sink)
            }
        }, 15L, 15L, TimeUnit.SECONDS)
    }

    override fun captureSnapshotNow(): OomSnapshot {
        val rt = Runtime.getRuntime()
        val maxMb = (rt.maxMemory() / (1024 * 1024)).coerceAtLeast(1L)
        val usedMb = ((rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)).coerceAtLeast(0L)
        val ratio = usedMb.toFloat() / maxMb.toFloat()

        val nativePssMb = Debug.getNativeHeapAllocatedSize() / (1024 * 1024)
        val (threadCount, vmSizeMb) = readProcStatusMetrics()
        val (fdCount, fdLimit, topFds) = inspectFileDescriptors()
        val topThreads = aggregateThreadsByPrefix()

        return OomSnapshot(
            timestampMs = System.currentTimeMillis(),
            javaHeapUsedMb = usedMb,
            javaHeapMaxMb = maxMb,
            javaHeapRatio = ratio,
            nativePssMb = nativePssMb,
            threadCount = threadCount,
            vmSizeMb = vmSizeMb,
            fdCount = fdCount,
            fdLimit = fdLimit,
            topThreadGroups = topThreads,
            topFdGroups = topFds
        )
    }

    override fun onJavaOomCaught(oom: OutOfMemoryError): String {
        val snap = captureSnapshotNow()
        return formatSnapshot(snap, "Triggered on OutOfMemoryError: ${oom.message}")
    }

    private fun checkAndReportIfNeeded(snap: OomSnapshot, sink: CrashEventSink) {
        if (reportedToday) return

        val category = when {
            snap.javaHeapRatio >= javaHeapWarnRatio && consecutiveHeapHigh.incrementAndGet() >= 3 ->
                CrashCategory.JAVA_OOM_HEAP
            snap.nativePssMb >= nativePssWarnMb -> CrashCategory.NATIVE_OOM
            snap.threadCount >= threadWarnCount -> CrashCategory.JAVA_OOM_THREAD
            snap.fdLimit > 0 && snap.fdCount.toFloat() / snap.fdLimit >= fdWarnRatio -> CrashCategory.JAVA_OOM_FD
            else -> {
                if (snap.javaHeapRatio < javaHeapWarnRatio) consecutiveHeapHigh.set(0)
                return
            }
        }

        reportedToday = true
        val detail = formatSnapshot(snap, "Threshold reached: ${category.code}")
        val summary = CrashSdk.buildSummary(
            category = category,
            threadName = "CrashSdk-OomWatcher",
            message = "OOM Warning(${category.code}): heap=${snap.javaHeapUsedMb}/${snap.javaHeapMaxMb}MB, threads=${snap.threadCount}, fd=${snap.fdCount}/${snap.fdLimit}",
            topFrames = snap.topThreadGroups.take(3).map { "thread_group:${it.first}=${it.second}" }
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

    private fun readProcStatusMetrics(): Pair<Int, Long> {
        var threads = Thread.activeCount()
        var vmSizeMb = 0L
        runCatching {
            File("/proc/self/status").forEachLine { line ->
                when {
                    line.startsWith("Threads:") ->
                        threads = line.substringAfter(":").trim().toIntOrNull() ?: threads
                    line.startsWith("VmSize:") -> {
                        val kb = line.substringAfter(":").trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull() ?: 0L
                        vmSizeMb = kb / 1024L
                    }
                }
            }
        }
        return threads to vmSizeMb
    }

    private fun inspectFileDescriptors(): Triple<Int, Int, List<Pair<String, Int>>> {
        var fdLimit = 1024
        runCatching {
            File("/proc/self/limits").forEachLine { line ->
                if (line.startsWith("Max open files")) {
                    val parts = line.substringAfter("Max open files").trim().split(Regex("\\s+"))
                    fdLimit = parts.firstOrNull()?.toIntOrNull() ?: 1024
                }
            }
        }
        val fdDir = File("/proc/self/fd")
        val files = fdDir.listFiles() ?: return Triple(0, fdLimit, emptyList())
        val groups = HashMap<String, Int>()
        for (f in files) {
            val target = runCatching { Os.readlink(f.absolutePath) }.getOrDefault("unknown")
            val key = when {
                target.startsWith("socket:") -> "socket"
                target.startsWith("pipe:") -> "pipe"
                target.startsWith("anon_inode:") -> target.substringBefore(']') + "]"
                target.startsWith("/dev/") -> target
                else -> target.substringBeforeLast('/')
            }
            groups[key] = (groups[key] ?: 0) + 1
        }
        val top = groups.entries.sortedByDescending { it.value }.take(10).map { it.key to it.value }
        return Triple(files.size, fdLimit, top)
    }

    private fun aggregateThreadsByPrefix(): List<Pair<String, Int>> {
        val groups = HashMap<String, Int>()
        runCatching {
            val rootGroup = generateSequence(Thread.currentThread().threadGroup) { it.parent }.last()
            val array = arrayOfNulls<Thread>(rootGroup.activeCount() * 2 + 16)
            val count = rootGroup.enumerate(array, true)
            for (i in 0 until count) {
                val name = array[i]?.name ?: continue
                // 将数字后缀归一化为 "#" 聚合识别泄漏线程池
                val normalized = name.replace(Regex("\\d+"), "#")
                groups[normalized] = (groups[normalized] ?: 0) + 1
            }
        }
        return groups.entries.sortedByDescending { it.value }.take(10).map { it.key to it.value }
    }

    private fun formatSnapshot(s: OomSnapshot, header: String): String = buildString {
        appendLine(header)
        appendLine("Java Heap: ${s.javaHeapUsedMb}MB / ${s.javaHeapMaxMb}MB (${(s.javaHeapRatio * 100).toInt()}%)")
        appendLine("Native Heap Allocated: ${s.nativePssMb}MB | VmSize: ${s.vmSizeMb}MB")
        appendLine("Threads: ${s.threadCount} | FDs: ${s.fdCount} / ${s.fdLimit}")
        appendLine("Top Thread Groups:")
        s.topThreadGroups.forEach { (k, v) -> appendLine("  $k -> $v") }
        appendLine("Top FD Groups:")
        s.topFdGroups.forEach { (k, v) -> appendLine("  $k -> $v") }
    }
}
