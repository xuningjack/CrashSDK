#include "KSJNI.h"

static JNIEnv *g_jniEnv;



/**
 * 初始化jni
 */
extern "C" void ksjni_init(JNIEnv *jniEnv) {
    g_jniEnv = jniEnv;
}

/**
 * 获取初始化的JNIEnv对象
 */
extern "C" JNIEnv *ksjni_getEnv() {
    return g_jniEnv;
}
