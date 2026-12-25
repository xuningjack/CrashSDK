# CrashSDK 2.0 随 AAR 自动透传给宿主的混淆保留规则
-keep class com.jack.crashsdk.internal.NativeBridge { *; }
-keep class com.jack.crashsdk.anr.SigQuitAnrEngine {
    public static void onNativeSigQuitReceived();
}
-keep class com.jack.crashsdk.model.** { *; }
-keep interface com.jack.crashsdk.spi.** { *; }
-keepattributes SourceFile,LineNumberTable
