package com.jack.crashsdk.nativecrash

import android.content.Context
import com.jack.crashsdk.internal.NativeBridge
import com.jack.crashsdk.spi.CrashEventSink
import com.jack.crashsdk.spi.INativeCrashEngine
import java.io.File

/**
 * 默认内置 Native 崩溃引擎（NDK r29 16KB 对齐 + 64KB sigaltstack + ucontext 寄存器回溯 + C++ terminate）
 */
class SignalNativeCrashEngine : INativeCrashEngine {
    override val name: String = "SignalNativeCrashEngine(NDK29-16KB)"

    override fun install(context: Context, tombstoneDir: File, sink: CrashEventSink) {
        if (!tombstoneDir.exists()) tombstoneDir.mkdirs()
        if (NativeBridge.isLoaded) {
            NativeBridge.nativeInstallCrashEngine(tombstoneDir.absolutePath)
        }
    }

    override fun updateAppState(isForeground: Boolean, currentPage: String) {
        if (NativeBridge.isLoaded) {
            NativeBridge.nativeUpdateAppState(isForeground, currentPage)
        }
    }

    override fun putCustomHeader(key: String, value: String) {
        // 自定义头通过 CrashSdk.getCustomTagsSnapshot() 与 Tombstone 合并归档
    }

    override fun collectPendingTombstones(tombstoneDir: File): List<File> {
        return tombstoneDir.listFiles { f ->
            f.isFile && f.name.endsWith(".tombstone") && f.length() > 0
        }?.sortedBy { it.lastModified() } ?: emptyList()
    }

    override fun triggerTestSigsegv() {
        snapshotCallerKotlinStack()
        if (NativeBridge.isLoaded) NativeBridge.nativeTriggerSigsegv()
    }

    override fun triggerTestSigabrt() {
        snapshotCallerKotlinStack()
        if (NativeBridge.isLoaded) NativeBridge.nativeTriggerSigabrt()
    }

    override fun triggerTestCppException() {
        snapshotCallerKotlinStack()
        if (NativeBridge.isLoaded) NativeBridge.nativeTriggerCppException()
    }

    private fun snapshotCallerKotlinStack() {
        if (!NativeBridge.isLoaded) return
        val stack = Thread.currentThread().stackTrace
            .dropWhile {
                it.className.startsWith("dalvik.system.") ||
                    it.className.startsWith("java.lang.Thread") ||
                    it.className.startsWith("com.jack.crashsdk.nativecrash.") ||
                    it.className == "com.jack.crashsdk.CrashSdk"
            }
            .take(16)
            .joinToString("\n") { "  at ${it.className}.${it.methodName}(${it.fileName ?: "Unknown"}:${it.lineNumber})" }
        NativeBridge.nativeSetLastKotlinStack(stack)
    }
}
