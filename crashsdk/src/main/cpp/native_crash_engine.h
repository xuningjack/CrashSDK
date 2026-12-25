#pragma once

#include <string>

namespace crashsdk {

class NativeCrashEngine {
public:
    static bool install(const char* tombstone_dir);
    static void updateAppState(bool is_foreground, const char* current_page);
    static void setLastKotlinStack(const char* stack_trace);
    static std::string demangleSymbol(const char* mangled);
    static void triggerTestSigsegv();
    static void triggerTestSigabrt();
    static void triggerTestCppException();
};

} // namespace crashsdk
