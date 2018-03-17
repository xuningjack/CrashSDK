#keep CrashSDK
-dontwarn kscrash.**
-keep class com.wanmei.crash.init.** { *; }
-keep class org.stenerud.kscrash.init.** { *; }
-keep class org.stenerud.kscrash.JCrash { *; }
-keep class org.stenerud.kscrash.MonitorType { *; }
-keep interface org.stenerud.kscrash.IDealWithCrash { *;}
-keep class org.stenerud.kscrash.bean.* { *; }
-keep class com.wanmei.anr.AnrManager{ *; }
-keep class com.wanmei.anr.AnrManager$Builder{ *; }
-keep class com.wanmei.anr.AnrManager$MonitorMode{ *; }
-keep interface com.wanmei.anr.AnrManager$AnrCallback{ *; }
-keep public class * extends android.app.Activity
-keepattributes EnclosingMethod

#keep ormlite
-keep class com.j256.ormlite.**
-keepclassmembers class com.j256.ormlite.** { *; }
-keep enum com.j256.ormlite.**
-keepclassmembers enum com.j256.ormlite.** { *; }
-keep interface com.j256.ormlite.**
-keepclassmembers interface com.j256.ormlite.** { *; }
-keepattributes *Annotation*

#keep gson
-keep class com.pwrd.google.gson.* { *; }
-keep public class com.pwrd.google.gson.** {public private protected *;}
-keepattributes Signature
-keepattributes *Annotation*

#keep sdk-framework-utils
-keep public class com.pwrd.framework.utils.** { *; }
-dontwarn com.pwrd.framework.**



#keep bugly
-dontwarn com.tencent.bugly.**
-keep public class com.tencent.bugly.**{*;}