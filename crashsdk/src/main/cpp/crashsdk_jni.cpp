#include <jni.h>
#include <string>

#include "mmap_ring_log.h"
#include "native_crash_engine.h"
#include "sigquit_anr_monitor.h"

namespace {
JavaVM* g_java_vm = nullptr;
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    g_java_vm = vm;
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_jack_crashsdk_internal_NativeBridge_nativeInitMmapLog(
    JNIEnv* env, jobject, jstring path, jint capacityBytes) {
    if (path == nullptr) return JNI_FALSE;
    const char* c_path = env->GetStringUTFChars(path, nullptr);
    bool ok = crashsdk::MmapRingLog::init(c_path, static_cast<size_t>(capacityBytes));
    env->ReleaseStringUTFChars(path, c_path);
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_jack_crashsdk_internal_NativeBridge_nativeAppendMmapLog(
    JNIEnv* env, jobject, jstring line) {
    if (line == nullptr) return;
    const char* c_line = env->GetStringUTFChars(line, nullptr);
    jsize len = env->GetStringUTFLength(line);
    crashsdk::MmapRingLog::append(c_line, static_cast<size_t>(len));
    env->ReleaseStringUTFChars(line, c_line);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_jack_crashsdk_internal_NativeBridge_nativeReadMmapLog(JNIEnv* env, jobject) {
    std::string content = crashsdk::MmapRingLog::readAll();
    return env->NewStringUTF(content.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_jack_crashsdk_internal_NativeBridge_nativeClearMmapLog(JNIEnv*, jobject) {
    crashsdk::MmapRingLog::clear();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_jack_crashsdk_internal_NativeBridge_nativeInstallCrashEngine(
    JNIEnv* env, jobject, jstring tombstoneDir) {
    if (tombstoneDir == nullptr) return JNI_FALSE;
    const char* c_dir = env->GetStringUTFChars(tombstoneDir, nullptr);
    bool ok = crashsdk::NativeCrashEngine::install(c_dir);
    env->ReleaseStringUTFChars(tombstoneDir, c_dir);
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_jack_crashsdk_internal_NativeBridge_nativeUpdateAppState(
    JNIEnv* env, jobject, jboolean isForeground, jstring currentPage) {
    const char* c_page = currentPage ? env->GetStringUTFChars(currentPage, nullptr) : "unknown";
    crashsdk::NativeCrashEngine::updateAppState(isForeground == JNI_TRUE, c_page);
    if (currentPage) env->ReleaseStringUTFChars(currentPage, c_page);
}

extern "C" JNIEXPORT void JNICALL
Java_com_jack_crashsdk_internal_NativeBridge_nativeSetLastKotlinStack(
    JNIEnv* env, jobject, jstring stackTrace) {
    if (stackTrace == nullptr) {
        crashsdk::NativeCrashEngine::setLastKotlinStack(nullptr);
        return;
    }
    const char* c_stack = env->GetStringUTFChars(stackTrace, nullptr);
    crashsdk::NativeCrashEngine::setLastKotlinStack(c_stack);
    env->ReleaseStringUTFChars(stackTrace, c_stack);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_jack_crashsdk_internal_NativeBridge_nativeDemangleSymbol(
    JNIEnv* env, jobject, jstring mangled) {
    if (mangled == nullptr) return env->NewStringUTF("");
    const char* c_mangled = env->GetStringUTFChars(mangled, nullptr);
    std::string decoded = crashsdk::NativeCrashEngine::demangleSymbol(c_mangled);
    env->ReleaseStringUTFChars(mangled, c_mangled);
    return env->NewStringUTF(decoded.c_str());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_jack_crashsdk_internal_NativeBridge_nativeInstallSigQuitMonitor(
    JNIEnv*, jobject, jclass callbackClass) {
    return crashsdk::SigQuitAnrMonitor::install(g_java_vm, callbackClass) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_jack_crashsdk_internal_NativeBridge_nativeTriggerSigQuitTest(JNIEnv*, jobject) {
    crashsdk::SigQuitAnrMonitor::triggerDiagnosticSelfSigQuit();
}

extern "C" JNIEXPORT void JNICALL
Java_com_jack_crashsdk_internal_NativeBridge_nativeTriggerSigsegv(JNIEnv*, jobject) {
    crashsdk::NativeCrashEngine::triggerTestSigsegv();
}

extern "C" JNIEXPORT void JNICALL
Java_com_jack_crashsdk_internal_NativeBridge_nativeTriggerSigabrt(JNIEnv*, jobject) {
    crashsdk::NativeCrashEngine::triggerTestSigabrt();
}

extern "C" JNIEXPORT void JNICALL
Java_com_jack_crashsdk_internal_NativeBridge_nativeTriggerCppException(JNIEnv*, jobject) {
    crashsdk::NativeCrashEngine::triggerTestCppException();
}
