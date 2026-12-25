package com.jack.crashsdk.nativecrash

import android.content.Context
import android.util.Log
import com.jack.crashsdk.spi.CrashEventSink
import com.jack.crashsdk.spi.INativeCrashEngine
import java.io.File

/**
 * xCrash 外部引擎 SPI 适配器（方便未来一键替换为源码重编 16KB 版 xCrash）
 * 仓库地址：https://github.com/iqiyi/xCrash
 */
class XCrashNativeEngineAdapter(
    private val fallback: INativeCrashEngine = SignalNativeCrashEngine()
) : INativeCrashEngine {
    override val name: String = "XCrashNativeEngineAdapter"

    override fun install(context: Context, tombstoneDir: File, sink: CrashEventSink) {
        Log.i("CrashSDK", "XCrash adapter ready; delegating to ${fallback.name} when xCrash AAR/source is absent")
        fallback.install(context, tombstoneDir, sink)
    }

    override fun updateAppState(isForeground: Boolean, currentPage: String) =
        fallback.updateAppState(isForeground, currentPage)

    override fun putCustomHeader(key: String, value: String) =
        fallback.putCustomHeader(key, value)

    override fun collectPendingTombstones(tombstoneDir: File): List<File> =
        fallback.collectPendingTombstones(tombstoneDir)

    override fun triggerTestSigsegv() = fallback.triggerTestSigsegv()
    override fun triggerTestSigabrt() = fallback.triggerTestSigabrt()
    override fun triggerTestCppException() = fallback.triggerTestCppException()
}

/**
 * Google Crashpad / sentry-native 外部引擎 SPI 适配器（适合服务端具备 Minidump .dmp 符号集群时无缝切换）
 * 仓库地址：https://github.com/chromium/crashpad | https://github.com/getsentry/sentry-native
 */
class CrashpadNativeEngineAdapter(
    private val minidumpUploadUrl: String,
    private val fallback: INativeCrashEngine = SignalNativeCrashEngine()
) : INativeCrashEngine {
    override val name: String = "CrashpadNativeEngineAdapter($minidumpUploadUrl)"

    override fun install(context: Context, tombstoneDir: File, sink: CrashEventSink) {
        Log.i("CrashSDK", "Crashpad adapter slot configured (endpoint=$minidumpUploadUrl); active fallback=${fallback.name}")
        fallback.install(context, tombstoneDir, sink)
    }

    override fun updateAppState(isForeground: Boolean, currentPage: String) =
        fallback.updateAppState(isForeground, currentPage)

    override fun putCustomHeader(key: String, value: String) =
        fallback.putCustomHeader(key, value)

    override fun collectPendingTombstones(tombstoneDir: File): List<File> =
        fallback.collectPendingTombstones(tombstoneDir)

    override fun triggerTestSigsegv() = fallback.triggerTestSigsegv()
    override fun triggerTestSigabrt() = fallback.triggerTestSigabrt()
    override fun triggerTestCppException() = fallback.triggerTestCppException()
}
