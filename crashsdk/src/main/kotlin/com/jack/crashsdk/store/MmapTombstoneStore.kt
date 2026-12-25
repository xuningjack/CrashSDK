package com.jack.crashsdk.store

import android.content.Context
import com.jack.crashsdk.internal.NativeBridge
import com.jack.crashsdk.model.CrashCategory
import com.jack.crashsdk.model.CrashRecord
import com.jack.crashsdk.spi.ILogStoreEngine
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 高性能零丢失本地存储引擎（彻底移除重型 OrmLite SQLite）：
 * 1. 128KB Linux mmap 环形面包屑日志（进程被 SIGKILL 强杀由 OS 内核自动落盘，零丢失）
 * 2. 预分配空白墓碑槽位（防磁盘满 ENOSPC / FD 耗尽 EMFILE）+ 50MB / 7天配额淘汰
 */
class MmapTombstoneStore(
    private val mmapCapacityBytes: Int = 128 * 1024,
    private val maxQuotaBytes: Long = 50L * 1024L * 1024L
) : ILogStoreEngine {

    override val name: String = "MmapTombstoneStore(128KB-mmap)"

    private lateinit var recordsDir: File
    private lateinit var reservedDir: File
    private val dateFmt = ThreadLocal.withInitial {
        SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    }

    override fun install(context: Context, rootDir: File) {
        recordsDir = File(rootDir, "records").apply { mkdirs() }
        reservedDir = File(rootDir, "reserved").apply { mkdirs() }

        val mmapFile = File(rootDir, "breadcrumbs.mmap")
        if (NativeBridge.isLoaded) {
            NativeBridge.nativeInitMmapLog(mmapFile.absolutePath, mmapCapacityBytes)
        }
        preallocateSlots()
        enforceQuota()
    }

    override fun appendBreadcrumb(level: String, tag: String, message: String) {
        val ts = dateFmt.get()?.format(Date()) ?: ""
        val cleanMsg = message.replace('\n', ' ').take(1024)
        val line = "$ts|$level|$tag|$cleanMsg\n"
        if (NativeBridge.isLoaded) {
            NativeBridge.nativeAppendMmapLog(line)
        }
    }

    override fun readRecentBreadcrumbs(): String {
        return if (NativeBridge.isLoaded) NativeBridge.nativeReadMmapLog() else ""
    }

    override fun allocateTombstoneSlot(category: CrashCategory): File {
        val target = File(recordsDir, "${System.currentTimeMillis()}_${category.code}.log")
        val slot = reservedDir.listFiles()?.firstOrNull()
        if (slot != null && slot.renameTo(target)) {
            return target
        }
        return target
    }

    override fun commitRecordSync(record: CrashRecord): File {
        val file = allocateTombstoneSlot(record.summary.category)
        val s = record.summary
        val payload = buildString {
            appendLine("=== CrashSDK 2.0 Report ===")
            appendLine("RecordId: ${s.recordId}")
            appendLine("Category: ${s.category.code} | Fingerprint: ${s.fingerprint}")
            appendLine("Time: ${s.timestampMs} | UptimeMs: ${s.uptimeMs}")
            appendLine("App: ${s.appVersion} | Process: ${s.processName} | ABI: ${s.abi}")
            appendLine("Device: ${s.deviceModel} | OS: ${s.osVersion}")
            appendLine("Page: ${s.currentPage} | Foreground: ${s.isForeground} | Thread: ${s.threadName}")
            appendLine("Message: ${s.message}")
            if (record.customTags.isNotEmpty()) {
                appendLine("--- Custom Tags ---")
                record.customTags.forEach { (k, v) -> appendLine("  $k=$v") }
            }
            appendLine("--- Detail ---")
            appendLine(record.detailText)
            if (record.breadcrumbs.isNotBlank()) {
                appendLine("--- Recent mmap Breadcrumbs (tail 4KB) ---")
                appendLine(record.breadcrumbs.takeLast(4096))
            }
        }
        file.writeText(payload)
        enforceQuota()
        return file
    }

    override fun listPendingFiles(maxCount: Int): List<File> {
        return recordsDir.listFiles { f -> f.isFile && f.name.endsWith(".log") }
            ?.sortedByDescending { it.lastModified() }
            ?.take(maxCount) ?: emptyList()
    }

    override fun deleteUploadedFile(file: File): Boolean = file.delete()

    override fun clearAll() {
        recordsDir.listFiles()?.forEach { it.delete() }
        if (NativeBridge.isLoaded) NativeBridge.nativeClearMmapLog()
    }

    private fun preallocateSlots() {
        val existing = reservedDir.listFiles()?.size ?: 0
        for (i in existing until 3) {
            runCatching {
                File(reservedDir, "slot_$i.tmp").writeBytes(ByteArray(4096))
            }
        }
    }

    private fun enforceQuota() {
        val files = recordsDir.listFiles()?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        val expireBefore = System.currentTimeMillis() - 7L * 24L * 3600L * 1000L
        for (f in files) {
            if (total <= maxQuotaBytes && f.lastModified() >= expireBefore) break
            total -= f.length()
            f.delete()
        }
    }
}
