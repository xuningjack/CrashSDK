package com.jack.crashsdk.spi

import android.content.Context
import com.jack.crashsdk.model.CrashCategory
import com.jack.crashsdk.model.CrashRecord
import com.jack.crashsdk.model.CrashSummary
import com.jack.crashsdk.model.OomSnapshot
import java.io.File

/**
 * 统一异常事件接收汇（由微内核提供，供各 SPI 引擎回调落盘）
 */
fun interface CrashEventSink {
    fun onCrashCaptured(record: CrashRecord)
}

/**
 * 1. Java/Kotlin 崩溃引擎 SPI
 */
interface IJavaCrashEngine {
    val name: String
    fun install(context: Context, sink: CrashEventSink)
}

/**
 * 2. Native / JNI 崩溃引擎 SPI
 * 默认内置 16KB 对齐 SignalNativeCrashEngine，可一行无缝替换为 XCrash / Crashpad 适配器
 */
interface INativeCrashEngine {
    val name: String
    fun install(context: Context, tombstoneDir: File, sink: CrashEventSink)
    fun updateAppState(isForeground: Boolean, currentPage: String)
    fun putCustomHeader(key: String, value: String)
    fun collectPendingTombstones(tombstoneDir: File): List<File>
    fun triggerTestSigsegv()
    fun triggerTestSigabrt()
    fun triggerTestCppException()
}

/**
 * 3. ANR 监控引擎 SPI
 */
interface IAnrEngine {
    val name: String
    fun install(context: Context, sink: CrashEventSink)
    fun dumpRecentMessageHistory(): String
    fun triggerDiagnosticSigQuitTest()
}

/**
 * 4. 全域 OOM 监控引擎 SPI（Java Heap / Native / Thread / FD）
 */
interface IOomEngine {
    val name: String
    fun install(context: Context, sink: CrashEventSink)
    fun captureSnapshotNow(): OomSnapshot
    fun onJavaOomCaught(oom: OutOfMemoryError): String
}

/**
 * 5. 高性能零丢失本地存储引擎 SPI（默认 mmap 环形日志 + 预分配墓碑文件仓）
 */
interface ILogStoreEngine {
    val name: String
    fun install(context: Context, rootDir: File)
    fun appendBreadcrumb(level: String, tag: String, message: String)
    fun readRecentBreadcrumbs(): String
    fun allocateTombstoneSlot(category: CrashCategory): File
    fun commitRecordSync(record: CrashRecord): File
    fun listPendingFiles(maxCount: Int = 50): List<File>
    fun deleteUploadedFile(file: File): Boolean
    fun clearAll()
}

/**
 * 6. 分级上传引擎 SPI（P0 摘要 / P1 压缩归档 / P2 Wi-Fi 令牌 Hprof）
 */
interface ICrashUploader {
    val name: String
    fun uploadP0Summary(summary: CrashSummary): Boolean
    fun uploadP1Archive(file: File): Boolean
    fun uploadP2HprofChunked(hprofFile: File, uploadToken: String): Boolean
}
