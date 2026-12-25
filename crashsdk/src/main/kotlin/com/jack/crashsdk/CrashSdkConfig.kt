package com.jack.crashsdk

import android.app.Application
import com.jack.crashsdk.model.CrashRecord
import com.jack.crashsdk.model.SafeModeState
import com.jack.crashsdk.spi.IAnrEngine
import com.jack.crashsdk.spi.ICrashUploader
import com.jack.crashsdk.spi.IJavaCrashEngine
import com.jack.crashsdk.spi.ILogStoreEngine
import com.jack.crashsdk.spi.INativeCrashEngine
import com.jack.crashsdk.spi.IOomEngine

/**
 * CrashSDK 2.0 统一构建配置（支持任意替换五大 SPI 底层实现）
 */
class CrashSdkConfig private constructor(
    val application: Application,
    val appId: String,
    val appVersion: String,
    val channel: String,
    val uploadEndpoint: String,
    val debuggable: Boolean,
    val enableJavaCrash: Boolean,
    val enableNativeCrash: Boolean,
    val enableAnrMonitor: Boolean,
    val enableOomMonitor: Boolean,
    val javaEngine: IJavaCrashEngine?,
    val nativeEngine: INativeCrashEngine?,
    val anrEngine: IAnrEngine?,
    val oomEngine: IOomEngine?,
    val logStoreEngine: ILogStoreEngine?,
    val uploader: ICrashUploader?,
    val onSafeModeTriggered: ((SafeModeState) -> Unit)?,
    val onCrashCapturedListener: ((CrashRecord) -> Unit)?
) {
    class Builder(private val application: Application) {
        private var appId: String = "default"
        private var appVersion: String = "2.0.0"
        private var channel: String = "official"
        private var uploadEndpoint: String = ""
        private var debuggable: Boolean = false
        private var enableJavaCrash: Boolean = true
        private var enableNativeCrash: Boolean = true
        private var enableAnrMonitor: Boolean = true
        private var enableOomMonitor: Boolean = true
        private var javaEngine: IJavaCrashEngine? = null
        private var nativeEngine: INativeCrashEngine? = null
        private var anrEngine: IAnrEngine? = null
        private var oomEngine: IOomEngine? = null
        private var logStoreEngine: ILogStoreEngine? = null
        private var uploader: ICrashUploader? = null
        private var onSafeModeTriggered: ((SafeModeState) -> Unit)? = null
        private var onCrashCapturedListener: ((CrashRecord) -> Unit)? = null

        fun appId(id: String) = apply { this.appId = id }
        fun appVersion(version: String) = apply { this.appVersion = version }
        fun channel(channel: String) = apply { this.channel = channel }
        fun uploadEndpoint(url: String) = apply { this.uploadEndpoint = url }
        fun debuggable(debug: Boolean) = apply { this.debuggable = debug }
        fun enableJavaCrash(enable: Boolean) = apply { this.enableJavaCrash = enable }
        fun enableNativeCrash(enable: Boolean) = apply { this.enableNativeCrash = enable }
        fun enableAnrMonitor(enable: Boolean) = apply { this.enableAnrMonitor = enable }
        fun enableOomMonitor(enable: Boolean) = apply { this.enableOomMonitor = enable }

        // SPI 可插拔替换入口
        fun javaEngine(engine: IJavaCrashEngine) = apply { this.javaEngine = engine }
        fun nativeEngine(engine: INativeCrashEngine) = apply { this.nativeEngine = engine }
        fun anrEngine(engine: IAnrEngine) = apply { this.anrEngine = engine }
        fun oomEngine(engine: IOomEngine) = apply { this.oomEngine = engine }
        fun logStoreEngine(engine: ILogStoreEngine) = apply { this.logStoreEngine = engine }
        fun uploader(uploader: ICrashUploader) = apply { this.uploader = uploader }

        fun onSafeModeTriggered(callback: (SafeModeState) -> Unit) = apply {
            this.onSafeModeTriggered = callback
        }

        fun onCrashCaptured(callback: (CrashRecord) -> Unit) = apply {
            this.onCrashCapturedListener = callback
        }

        fun build(): CrashSdkConfig = CrashSdkConfig(
            application = application,
            appId = appId,
            appVersion = appVersion,
            channel = channel,
            uploadEndpoint = uploadEndpoint,
            debuggable = debuggable,
            enableJavaCrash = enableJavaCrash,
            enableNativeCrash = enableNativeCrash,
            enableAnrMonitor = enableAnrMonitor,
            enableOomMonitor = enableOomMonitor,
            javaEngine = javaEngine,
            nativeEngine = nativeEngine,
            anrEngine = anrEngine,
            oomEngine = oomEngine,
            logStoreEngine = logStoreEngine,
            uploader = uploader,
            onSafeModeTriggered = onSafeModeTriggered,
            onCrashCapturedListener = onCrashCapturedListener
        )
    }
}
