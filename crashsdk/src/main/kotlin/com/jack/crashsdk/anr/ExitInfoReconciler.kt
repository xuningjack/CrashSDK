package com.jack.crashsdk.anr

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.jack.crashsdk.CrashSdk
import com.jack.crashsdk.model.CrashCategory
import com.jack.crashsdk.model.CrashRecord
import com.jack.crashsdk.model.UploadPriority
import com.jack.crashsdk.spi.CrashEventSink
import java.io.File

/**
 * Android 11+ (API 30+) ApplicationExitInfo 事后全量对账器：
 * 1. 按 PID 自动去重：已被 SDK 原生信号墓碑精准捕获的 Native 崩溃不再重复生成冗余报告；
 * 2. 自动兼容 Android 12+ REASON_CRASH_NATIVE 二进制 Protobuf 流，过滤非打印乱码，仅提取可读关键栈帧。
 */
internal object ExitInfoReconciler {
    private const val LAST_EXIT_TS_FILE = "last_reconciled_exit_ts.txt"

    fun reconcile(
        context: Context,
        rootDir: File,
        sink: CrashEventSink,
        reconciledNativePids: Set<Int> = emptySet()
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return

        val tsFile = File(rootDir, LAST_EXIT_TS_FILE)
        val lastRecordedTs = runCatching { tsFile.readText().trim().toLong() }.getOrDefault(0L)
        var maxSeenTs = lastRecordedTs

        val reasons = runCatching {
            am.getHistoricalProcessExitReasons(context.packageName, 0, 10)
        }.getOrDefault(emptyList())

        for (info in reasons.sortedBy { it.timestamp }) {
            if (info.timestamp <= lastRecordedTs) continue
            if (info.timestamp > maxSeenTs) maxSeenTs = info.timestamp

            val category = when (info.reason) {
                ApplicationExitInfo.REASON_ANR -> CrashCategory.ANR_INPUT_OR_MAIN
                ApplicationExitInfo.REASON_LOW_MEMORY -> CrashCategory.EXIT_LMK
                ApplicationExitInfo.REASON_CRASH_NATIVE -> {
                    // 同一场 Native 崩溃已由本地高保真 Tombstone 归档，跳过重复落盘
                    if (info.pid in reconciledNativePids) continue
                    CrashCategory.NATIVE_SIGNAL
                }
                else -> continue
            }

            val traceSnippet = extractReadableTrace(info)
            val detail = buildString {
                appendLine("=== Android ApplicationExitInfo Reconciliation ===")
                appendLine("Reason: ${info.reason} (${category.code})")
                appendLine("Description: ${info.description.orEmpty()}")
                appendLine("Process: ${info.processName}, PID: ${info.pid}, Importance: ${info.importance}")
                appendLine("PSS: ${info.pss} KB, RSS: ${info.rss} KB")
                if (traceSnippet.isNotBlank()) {
                    appendLine("--- Official System Trace ---")
                    appendLine(traceSnippet)
                }
            }

            val summary = CrashSdk.buildSummary(
                category = category,
                threadName = "system_exit_reconciler",
                message = "ApplicationExitInfo(${category.code}): ${info.description.orEmpty()}",
                topFrames = listOf("exit_reason=${info.reason}", "pss_kb=${info.pss}")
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

        if (maxSeenTs > lastRecordedTs) {
            runCatching { tsFile.writeText(maxSeenTs.toString()) }
        }
    }

    private fun extractReadableTrace(info: ApplicationExitInfo): String {
        val rawBytes = runCatching {
            info.traceInputStream?.use { input ->
                val out = ByteArray(16 * 1024)
                var total = 0
                while (total < out.size) {
                    val n = input.read(out, total, out.size - total)
                    if (n <= 0) break
                    total += n
                }
                out.copyOf(total)
            }
        }.getOrNull() ?: return ""

        if (rawBytes.isEmpty()) return ""

        // 检测是否为二进制 Protobuf（Android 12+ REASON_CRASH_NATIVE 返回 Tombstone Proto）
        val sampleLen = minOf(rawBytes.size, 512)
        var nonPrintable = 0
        for (i in 0 until sampleLen) {
            val b = rawBytes[i].toInt() and 0xFF
            if (b < 0x09 || (b in 0x0E..0x1F) || b == 0x7F) nonPrintable++
        }
        if (nonPrintable * 10 <= sampleLen) {
            return String(rawBytes, Charsets.UTF_8).take(6144)
        }

        // 从二进制 Protobuf 中提取连续可读 ASCII 关键信息（信号名、函数名、SO 路径），避免输出乱码
        val tokens = ArrayList<String>()
        val sb = StringBuilder()
        for (byte in rawBytes) {
            val c = byte.toInt() and 0xFF
            if (c in 0x20..0x7E) {
                sb.append(c.toChar())
            } else {
                if (sb.length >= 6) {
                    val s = sb.toString().trim()
                    if (s.contains(".so") || s.contains("::") || s.contains("SIG") || s.contains("com.")) {
                        tokens.add(s)
                    }
                }
                sb.setLength(0)
            }
        }
        return tokens.distinct().take(40).joinToString("\n")
    }
}
