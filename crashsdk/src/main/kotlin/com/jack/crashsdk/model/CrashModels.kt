package com.jack.crashsdk.model

import java.io.File

/**
 * 全域异常一级/二级分类体系
 */
enum class CrashCategory(val code: String) {
    JAVA_CRASH("JAVA_CRASH"),
    JAVA_OOM_HEAP("JAVA_OOM_HEAP"),
    JAVA_OOM_THREAD("JAVA_OOM_THREAD"),
    JAVA_OOM_FD("JAVA_OOM_FD"),
    NATIVE_OOM("NATIVE_OOM"),
    NATIVE_SIGNAL("NATIVE_SIGNAL"),
    CPP_EXCEPTION("CPP_EXCEPTION"),
    ANR_INPUT_OR_MAIN("ANR_MAIN"),
    ANR_LOCK("ANR_LOCK"),
    ANR_BINDER("ANR_BINDER"),
    ANR_IO_FSYNC("ANR_IO_FSYNC"),
    ANR_CPU_STARVATION("ANR_CPU_STARVATION"),
    EXIT_LMK("EXIT_LMK"),
    OS_SYSTEM_NOISE("OS_SYSTEM_NOISE")
}

/**
 * 上传优先级分级（P0 摘要秒传 / P1 墓碑 Trace / P2 Wi-Fi 令牌 Hprof）
 */
enum class UploadPriority {
    P0_SUMMARY,
    P1_ARCHIVE,
    P2_HPROF_WIFI_ONLY
}

/**
 * 崩溃/ANR/OOM 极速摘要（< 4KB，用于 P0 优先上报与指纹聚类）
 */
data class CrashSummary(
    val recordId: String,
    val category: CrashCategory,
    val fingerprint: String,
    val timestampMs: Long,
    val processName: String,
    val appVersion: String,
    val osVersion: String,
    val deviceModel: String,
    val abi: String,
    val threadName: String,
    val isForeground: Boolean,
    val currentPage: String,
    val uptimeMs: Long,
    val message: String,
    val topFrames: List<String>
)

/**
 * 完整落盘异常记录（摘要 + 诊断正文 + 可选附件文件）
 */
data class CrashRecord(
    val summary: CrashSummary,
    val detailText: String,
    val breadcrumbs: String,
    val customTags: Map<String, String> = emptyMap(),
    val attachmentFile: File? = null,
    val priority: UploadPriority = UploadPriority.P1_ARCHIVE,
    val storageFile: File? = null
)

/**
 * 连续启动闪退安全自愈状态（Safe Mode）
 */
data class SafeModeState(
    val consecutiveStartupCrashCount: Int,
    val level: SafeModeLevel
)

enum class SafeModeLevel {
    NORMAL,            // 正常启动
    LEVEL_1_CLEAR_CACHE, // 连续 2 次 <5s 启动闪退：建议清理本地动态缓存
    LEVEL_2_SAFE_MODE    // 连续 >=3 次 <5s 启动闪退：建议熔断高危 AB 实验并拉取热修
}

/**
 * OOM 实时巡检四维快照（Java Heap / Native PSS / Thread / FD）
 */
data class OomSnapshot(
    val timestampMs: Long,
    val javaHeapUsedMb: Long,
    val javaHeapMaxMb: Long,
    val javaHeapRatio: Float,
    val nativePssMb: Long,
    val threadCount: Int,
    val vmSizeMb: Long,
    val fdCount: Int,
    val fdLimit: Int,
    val topThreadGroups: List<Pair<String, Int>>,
    val topFdGroups: List<Pair<String, Int>>
)
