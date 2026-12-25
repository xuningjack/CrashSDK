package com.jack.crashsdk.internal

import android.util.Log

/**
 * CrashSDK 2.0 JNI 桥接层（加载 16KB 对齐的 libcrashsdk.so）
 */
internal object NativeBridge {
    private const val TAG = "CrashSDK-Native"

    @Volatile
    var isLoaded: Boolean = false
        private set

    init {
        isLoaded = runCatching {
            System.loadLibrary("crashsdk")
            true
        }.onFailure {
            Log.e(TAG, "Failed to load libcrashsdk.so", it)
        }.getOrDefault(false)
    }

    external fun nativeInitMmapLog(path: String, capacityBytes: Int): Boolean
    external fun nativeAppendMmapLog(line: String)
    external fun nativeReadMmapLog(): String
    external fun nativeClearMmapLog()

    external fun nativeInstallCrashEngine(tombstoneDir: String): Boolean
    external fun nativeUpdateAppState(isForeground: Boolean, currentPage: String)
    external fun nativeSetLastKotlinStack(stackTrace: String)
    external fun nativeDemangleSymbol(mangled: String): String

    external fun nativeInstallSigQuitMonitor(callbackClass: Class<*>): Boolean
    external fun nativeTriggerSigQuitTest()

    external fun nativeTriggerSigsegv()
    external fun nativeTriggerSigabrt()
    external fun nativeTriggerCppException()
}
