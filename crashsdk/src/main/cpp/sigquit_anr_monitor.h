#pragma once

#include <jni.h>

namespace crashsdk {

class SigQuitAnrMonitor {
public:
    static bool install(JavaVM* vm, jclass callback_class);
    static void triggerDiagnosticSelfSigQuit();
};

} // namespace crashsdk
