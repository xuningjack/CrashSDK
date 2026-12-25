package com.jack.crashdemo

import android.app.Application
import android.util.Log
import com.jack.crashsdk.CrashSdk
import com.jack.crashsdk.CrashSdkConfig

/**
 * CrashSDK 2.0 演示宿主 Application（全 Kotlin）
 */
class CrashDemoApp : Application() {

    override fun onCreate() {
        super.onCreate()
        val config = CrashSdkConfig.Builder(this)
            .appId("jack_crash_demo")
            .appVersion("2.0.0-kt")
            .channel("local_dev")
            .debuggable(true)
            .enableJavaCrash(true)
            .enableNativeCrash(true)
            .enableAnrMonitor(true)
            .enableOomMonitor(true)
            // 默认为空：演示模式下本地落盘文件将保留在 files/crashsdk_v2/records 便于核查
            .uploadEndpoint("")
            .onSafeModeTriggered { state ->
                Log.w(
                    "CrashDemoApp",
                    "SafeMode 触发: consecutive=${state.consecutiveStartupCrashCount}, level=${state.level}"
                )
            }
            .onCrashCaptured { record ->
                Log.i(
                    "CrashDemoApp",
                    "捕获异常: category=${record.summary.category}, fp=${record.summary.fingerprint}, file=${record.storageFile?.name}"
                )
            }
            .build()

        CrashSdk.init(config)
        CrashSdk.setUserId("demo_architect_001")
        CrashSdk.putTag("build_arch", "kotlin_spi_16kb")
        CrashSdk.logBreadcrumb("I", "CrashDemoApp", "Application.onCreate 完成")
    }
}
