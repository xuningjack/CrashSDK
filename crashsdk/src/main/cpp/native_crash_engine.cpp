#include "native_crash_engine.h"

#include <atomic>
#include <csignal>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <cxxabi.h>
#include <dlfcn.h>
#include <exception>
#include <fcntl.h>
#include <stdexcept>
#include <sys/syscall.h>
#include <sys/time.h>
#include <ucontext.h>
#include <unistd.h>
#include <unwind.h>

namespace crashsdk {

namespace {

constexpr int kSignals[] = {SIGSEGV, SIGABRT, SIGBUS, SIGILL, SIGFPE, SIGTRAP};
constexpr size_t kSignalCount = sizeof(kSignals) / sizeof(kSignals[0]);
constexpr size_t kAltStackSize = 64 * 1024;
constexpr size_t kMaxFrames = 48;

struct sigaction g_old_actions[kSignalCount];
void* g_alt_stack_mem = nullptr;
std::atomic<bool> g_installed{false};
std::atomic<bool> g_handling{false};

char g_tombstone_dir[512] = {0};
char g_current_page[128] = "unknown";
char g_last_kotlin_stack[4096] = {0};
std::atomic<bool> g_is_foreground{true};

// ---- 100% POSIX Async-Signal-Safe 低级写入工具（零 malloc、零锁、零 snprintf） ----
void safeWrite(int fd, const char* str) {
    if (fd < 0 || str == nullptr) return;
    size_t len = 0;
    while (str[len] != '\0') len++;
    if (len > 0) {
        (void)write(fd, str, len);
    }
}

void safeWriteUInt(int fd, uint64_t val) {
    char buf[32];
    int i = 0;
    if (val == 0) {
        buf[i++] = '0';
    } else {
        while (val > 0 && i < 31) {
            buf[i++] = static_cast<char>('0' + (val % 10));
            val /= 10;
        }
    }
    for (int l = 0, r = i - 1; l < r; ++l, --r) {
        char tmp = buf[l];
        buf[l] = buf[r];
        buf[r] = tmp;
    }
    (void)write(fd, buf, static_cast<size_t>(i));
}

void safeWriteHex(int fd, uintptr_t val) {
    static const char kHex[] = "0123456789abcdef";
    char buf[2 + sizeof(uintptr_t) * 2];
    buf[0] = '0';
    buf[1] = 'x';
    int digits = static_cast<int>(sizeof(uintptr_t) * 2);
    for (int i = digits - 1; i >= 0; --i) {
        buf[2 + i] = kHex[val & 0xF];
        val >>= 4;
    }
    (void)write(fd, buf, sizeof(buf));
}

const char* signalName(int sig) {
    switch (sig) {
        case SIGSEGV: return "SIGSEGV";
        case SIGABRT: return "SIGABRT";
        case SIGBUS:  return "SIGBUS";
        case SIGILL:  return "SIGILL";
        case SIGFPE:  return "SIGFPE";
        case SIGTRAP: return "SIGTRAP";
        default:      return "UNKNOWN";
    }
}

void writeResolvedAddrSafe(int fd, uintptr_t addr) {
    if (addr == 0) {
        safeWrite(fd, "0x0 <null>");
        return;
    }
    Dl_info info {};
    if (dladdr(reinterpret_cast<void*>(addr), &info) != 0 && info.dli_fbase != nullptr) {
        uintptr_t offset = addr - reinterpret_cast<uintptr_t>(info.dli_fbase);
        safeWriteHex(fd, offset);
        safeWrite(fd, " ");
        safeWrite(fd, info.dli_fname ? info.dli_fname : "<unknown>");
        if (info.dli_sname != nullptr) {
            safeWrite(fd, " (");
            safeWrite(fd, info.dli_sname);
            safeWrite(fd, "+");
            uintptr_t sym_off = addr - reinterpret_cast<uintptr_t>(info.dli_saddr);
            safeWriteUInt(fd, sym_off);
            safeWrite(fd, ")");
        }
    } else {
        safeWriteHex(fd, addr);
        safeWrite(fd, " <unmapped>");
    }
}

void writeFrameLineSafe(int fd, size_t idx, uintptr_t addr) {
    safeWrite(fd, "  #");
    if (idx < 10) safeWrite(fd, "0");
    safeWriteUInt(fd, idx);
    safeWrite(fd, " pc ");
    writeResolvedAddrSafe(fd, addr);
    safeWrite(fd, "\n");
}

struct ContextRegs {
    uintptr_t pc = 0;
    uintptr_t lr = 0;
    uintptr_t fp = 0;
    uintptr_t sp = 0;
};

ContextRegs extractContextRegs(void* ucontext) {
    ContextRegs regs {};
    if (ucontext == nullptr) return regs;
    auto* uc = static_cast<ucontext_t*>(ucontext);
#if defined(__aarch64__)
    regs.pc = static_cast<uintptr_t>(uc->uc_mcontext.pc);
    regs.lr = static_cast<uintptr_t>(uc->uc_mcontext.regs[30]);
    regs.fp = static_cast<uintptr_t>(uc->uc_mcontext.regs[29]);
    regs.sp = static_cast<uintptr_t>(uc->uc_mcontext.sp);
#elif defined(__x86_64__)
    regs.pc = static_cast<uintptr_t>(uc->uc_mcontext.gregs[REG_RIP]);
    regs.fp = static_cast<uintptr_t>(uc->uc_mcontext.gregs[REG_RBP]);
    regs.sp = static_cast<uintptr_t>(uc->uc_mcontext.gregs[REG_RSP]);
    regs.lr = 0;
#elif defined(__arm__)
    regs.pc = static_cast<uintptr_t>(uc->uc_mcontext.arm_pc);
    regs.lr = static_cast<uintptr_t>(uc->uc_mcontext.arm_lr);
    regs.fp = static_cast<uintptr_t>(uc->uc_mcontext.arm_fp);
    regs.sp = static_cast<uintptr_t>(uc->uc_mcontext.arm_sp);
#endif
    return regs;
}

struct UnwindState {
    uintptr_t* frames;
    size_t count;
    size_t max_count;
};

void pushFrameUnique(UnwindState& state, uintptr_t addr) {
    if (addr == 0 || state.count >= state.max_count) return;
    if (state.count > 0 && state.frames[state.count - 1] == addr) return;
    state.frames[state.count++] = addr;
}

_Unwind_Reason_Code unwindCallback(struct _Unwind_Context* ctx, void* arg) {
    auto* state = static_cast<UnwindState*>(arg);
    uintptr_t pc = _Unwind_GetIP(ctx);
    if (pc != 0) {
        if (state->count < state->max_count) {
            pushFrameUnique(*state, pc);
        } else {
            return _URC_END_OF_STACK;
        }
    }
    return _URC_NO_REASON;
}

// 基于原线程 Frame Pointer (x29 / rbp) 安全跨 sigaltstack 回溯，避免信号栈截断原线程栈
void unwindFromFramePointerSafe(uintptr_t fp, uintptr_t sp, UnwindState& state) {
    if (fp == 0 || (fp & (sizeof(uintptr_t) - 1)) != 0) return;
    if (sp != 0 && fp < sp) return;

    uintptr_t cur_fp = fp;
    for (size_t depth = 0; depth < 24 && state.count < state.max_count; ++depth) {
        if (cur_fp < 0x10000 || (cur_fp & (sizeof(uintptr_t) - 1)) != 0) break;
        auto* frame_record = reinterpret_cast<const uintptr_t*>(cur_fp);
        uintptr_t next_fp = frame_record[0];
        uintptr_t ret_addr = frame_record[1];
        if (ret_addr < 0x10000) break;
        // 返回地址指向调用指令的下一条，减 4/1 后更贴近调用点
        uintptr_t call_site = ret_addr > 4 ? (ret_addr - 4) : ret_addr;
        pushFrameUnique(state, call_site);

        // 严格单调递增且跨度合理（< 256KB），防止损坏栈帧引发二次访存异常
        if (next_fp <= cur_fp || (next_fp - cur_fp) > (256 * 1024)) break;
        cur_fp = next_fp;
    }
}

void dumpBacktraceSafe(int fd, void* ucontext) {
    uintptr_t frames[kMaxFrames];
    UnwindState state{frames, 0, kMaxFrames};

    ContextRegs regs = extractContextRegs(ucontext);
    if (regs.pc != 0) {
        safeWrite(fd, "Fault PC: ");
        writeResolvedAddrSafe(fd, regs.pc);
        safeWrite(fd, "\n");
        if (regs.lr != 0) {
            safeWrite(fd, "Caller LR: ");
            writeResolvedAddrSafe(fd, regs.lr > 4 ? (regs.lr - 4) : regs.lr);
            safeWrite(fd, "\n");
        }
        pushFrameUnique(state, regs.pc);
        if (regs.lr != 0) {
            pushFrameUnique(state, regs.lr > 4 ? (regs.lr - 4) : regs.lr);
        }
        unwindFromFramePointerSafe(regs.fp, regs.sp, state);
    }

    // 补充 _Unwind_Backtrace（对 CPP_EXCEPTION 与非 FP 帧极其有效）
    if (state.count < 8) {
        _Unwind_Backtrace(unwindCallback, &state);
    }

    safeWrite(fd, "\nBacktrace:\n");
    for (size_t i = 0; i < state.count; ++i) {
        writeFrameLineSafe(fd, i, state.frames[i]);
    }

    if (g_last_kotlin_stack[0] != '\0') {
        safeWrite(fd, "\nKotlin/Java Caller Stack:\n");
        safeWrite(fd, g_last_kotlin_stack);
        safeWrite(fd, "\n");
    }
}

void appendProcFileSafe(int out_fd, const char* proc_path, const char* title, size_t max_bytes) {
    int in_fd = open(proc_path, O_RDONLY);
    if (in_fd < 0) return;
    safeWrite(out_fd, "\n");
    safeWrite(out_fd, title);
    safeWrite(out_fd, "\n");
    char buf[512];
    size_t total = 0;
    while (total < max_bytes) {
        ssize_t n = read(in_fd, buf, sizeof(buf));
        if (n <= 0) break;
        size_t to_write = static_cast<size_t>(n);
        if (total + to_write > max_bytes) {
            to_write = max_bytes - total;
        }
        (void)write(out_fd, buf, to_write);
        total += to_write;
    }
    close(in_fd);
}

int openTombstoneFileSafe(const char* prefix) {
    char path[640];
    size_t pos = 0;
    auto push = [&](const char* s) {
        while (*s != '\0' && pos < sizeof(path) - 1) {
            path[pos++] = *s++;
        }
    };
    push(g_tombstone_dir);
    push("/");
    push(prefix);
    push("_");

    struct timeval tv {};
    gettimeofday(&tv, nullptr);
    uint64_t ts = static_cast<uint64_t>(tv.tv_sec) * 1000ULL + static_cast<uint64_t>(tv.tv_usec / 1000);
    char num[32];
    int ni = 0;
    while (ts > 0 && ni < 31) {
        num[ni++] = static_cast<char>('0' + (ts % 10));
        ts /= 10;
    }
    for (int l = 0, r = ni - 1; l < r; ++l, --r) {
        char tmp = num[l];
        num[l] = num[r];
        num[r] = tmp;
    }
    num[ni] = '\0';
    push(num);
    push(".tombstone");
    path[pos] = '\0';

    return open(path, O_WRONLY | O_CREAT | O_TRUNC, 0600);
}

void signalHandler(int sig, siginfo_t* info, void* ucontext) {
    bool expected = false;
    if (g_handling.compare_exchange_strong(expected, true)) {
        int fd = openTombstoneFileSafe("native");
        if (fd >= 0) {
            safeWrite(fd, "*** CrashSDK 2.0 Native Tombstone (16KB Aligned) ***\n");
            safeWrite(fd, "Signal: ");
            safeWrite(fd, signalName(sig));
            safeWrite(fd, " (");
            safeWriteUInt(fd, static_cast<uint64_t>(sig));
            safeWrite(fd, "), si_code: ");
            safeWriteUInt(fd, info ? static_cast<uint64_t>(info->si_code) : 0);
            safeWrite(fd, ", fault_addr: ");
            safeWriteHex(fd, info ? reinterpret_cast<uintptr_t>(info->si_addr) : 0);
            safeWrite(fd, "\nPID: ");
            safeWriteUInt(fd, static_cast<uint64_t>(getpid()));
            safeWrite(fd, ", TID: ");
            safeWriteUInt(fd, static_cast<uint64_t>(syscall(SYS_gettid)));
            safeWrite(fd, ", Foreground: ");
            safeWrite(fd, g_is_foreground.load() ? "true" : "false");
            safeWrite(fd, ", Page: ");
            safeWrite(fd, g_current_page);
            safeWrite(fd, "\n");

            dumpBacktraceSafe(fd, ucontext);
            appendProcFileSafe(fd, "/proc/self/status", "Process Status (/proc/self/status):", 2048);
            appendProcFileSafe(fd, "/proc/self/maps", "Memory Maps (partial /proc/self/maps):", 4096);
            close(fd);
        }
    }

    // 恢复旧信号处理器并链式转交（兼容 ART libsigchain.so 与系统 debuggerd）
    for (size_t i = 0; i < kSignalCount; ++i) {
        if (kSignals[i] == sig) {
            sigaction(sig, &g_old_actions[i], nullptr);
            break;
        }
    }
    syscall(SYS_tgkill, getpid(), syscall(SYS_gettid), sig);
}

void cppTerminateHandler() {
    bool expected = false;
    if (g_handling.compare_exchange_strong(expected, true)) {
        int fd = openTombstoneFileSafe("cpp");
        if (fd >= 0) {
            safeWrite(fd, "*** CrashSDK 2.0 CPP_EXCEPTION Tombstone ***\n");
            safeWrite(fd, "Exception: Uncaught C++ Exception\n");
            try {
                auto eptr = std::current_exception();
                if (eptr) {
                    std::rethrow_exception(eptr);
                }
            } catch (const std::exception& e) {
                safeWrite(fd, "What: ");
                safeWrite(fd, e.what());
                safeWrite(fd, "\n");
            } catch (...) {
                safeWrite(fd, "What: <non-std::exception>\n");
            }
            safeWrite(fd, "PID: ");
            safeWriteUInt(fd, static_cast<uint64_t>(getpid()));
            safeWrite(fd, ", TID: ");
            safeWriteUInt(fd, static_cast<uint64_t>(syscall(SYS_gettid)));
            safeWrite(fd, ", Page: ");
            safeWrite(fd, g_current_page);
            safeWrite(fd, "\n");
            dumpBacktraceSafe(fd, nullptr);
            close(fd);
        }
    }
    abort();
}

} // namespace

bool NativeCrashEngine::install(const char* tombstone_dir) {
    bool expected = false;
    if (!g_installed.compare_exchange_strong(expected, true)) {
        return true;
    }
    if (tombstone_dir == nullptr) return false;

    std::strncpy(g_tombstone_dir, tombstone_dir, sizeof(g_tombstone_dir) - 1);
    g_tombstone_dir[sizeof(g_tombstone_dir) - 1] = '\0';

    // 1. 分配并安装 64KB 独立备选信号栈 sigaltstack（防 StackOverflow 二次崩溃）
    g_alt_stack_mem = std::malloc(kAltStackSize);
    if (g_alt_stack_mem != nullptr) {
        stack_t ss {};
        ss.ss_sp = g_alt_stack_mem;
        ss.ss_size = kAltStackSize;
        ss.ss_flags = 0;
        sigaltstack(&ss, nullptr);
    }

    // 2. 注册 6 大 POSIX 致命信号处理器（SA_ONSTACK | SA_SIGINFO）
    struct sigaction sa {};
    sa.sa_sigaction = signalHandler;
    sigemptyset(&sa.sa_mask);
    sa.sa_flags = SA_SIGINFO | SA_ONSTACK;

    for (size_t i = 0; i < kSignalCount; ++i) {
        sigaction(kSignals[i], &sa, &g_old_actions[i]);
    }

    // 3. 注册 C++ std::set_terminate 捕获未捕获 C++ 异常
    std::set_terminate(cppTerminateHandler);
    return true;
}

void NativeCrashEngine::updateAppState(bool is_foreground, const char* current_page) {
    g_is_foreground.store(is_foreground);
    if (current_page != nullptr) {
        std::strncpy(g_current_page, current_page, sizeof(g_current_page) - 1);
        g_current_page[sizeof(g_current_page) - 1] = '\0';
    }
}

void NativeCrashEngine::setLastKotlinStack(const char* stack_trace) {
    if (stack_trace == nullptr) {
        g_last_kotlin_stack[0] = '\0';
        return;
    }
    std::strncpy(g_last_kotlin_stack, stack_trace, sizeof(g_last_kotlin_stack) - 1);
    g_last_kotlin_stack[sizeof(g_last_kotlin_stack) - 1] = '\0';
}

// 仅在冷启动正常进程归档期调用（非信号上下文，允许安全使用 abi::__cxa_demangle）
std::string NativeCrashEngine::demangleSymbol(const char* mangled) {
    if (mangled == nullptr || mangled[0] == '\0') return "";
    int status = 0;
    char* demangled = abi::__cxa_demangle(mangled, nullptr, nullptr, &status);
    if (status == 0 && demangled != nullptr) {
        std::string res(demangled);
        std::free(demangled);
        return res;
    }
    if (demangled != nullptr) {
        std::free(demangled);
    }
    return std::string(mangled);
}

__attribute__((noinline))
void NativeCrashEngine::triggerTestSigsegv() {
    volatile int* ptr = nullptr;
    *ptr = 0xDEADBEEF;
}

__attribute__((noinline))
void NativeCrashEngine::triggerTestSigabrt() {
    abort();
}

__attribute__((noinline))
void NativeCrashEngine::triggerTestCppException() {
    throw std::runtime_error("CrashSDK 2.0 simulated uncaught C++ runtime_error");
}

} // namespace crashsdk
