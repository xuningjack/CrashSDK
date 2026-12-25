#include "sigquit_anr_monitor.h"

#include <atomic>
#include <csignal>
#include <cstdio>
#include <cstdlib>
#include <dirent.h>
#include <fcntl.h>
#include <pthread.h>
#include <sys/syscall.h>
#include <unistd.h>
#include <cstring>

namespace crashsdk {

namespace {
JavaVM* g_vm = nullptr;
jclass g_callback_cls = nullptr;
jmethodID g_callback_mid = nullptr;
int g_pipe_fds[2] = {-1, -1};
std::atomic<bool> g_installed{false};
struct sigaction g_old_sigquit {};

pid_t findSignalCatcherTid() {
    DIR* dir = opendir("/proc/self/task");
    if (!dir) return -1;
    pid_t result = -1;
    struct dirent* entry = nullptr;
    while ((entry = readdir(dir)) != nullptr) {
        if (entry->d_name[0] < '0' || entry->d_name[0] > '9') continue;
        char path[128];
        std::snprintf(path, sizeof(path), "/proc/self/task/%s/comm", entry->d_name);
        int fd = open(path, O_RDONLY);
        if (fd >= 0) {
            char comm[64] = {0};
            ssize_t n = read(fd, comm, sizeof(comm) - 1);
            close(fd);
            if (n > 0 && std::strstr(comm, "Signal Catcher") != nullptr) {
                result = static_cast<pid_t>(std::atoi(entry->d_name));
                break;
            }
        }
    }
    closedir(dir);
    return result;
}

void sigquitHandler(int sig, siginfo_t* info, void* ucontext) {
    // 100% Async-Signal-Safe: 仅向非阻塞 pipe 写 1 字节唤醒监控线程
    if (g_pipe_fds[1] >= 0) {
        char b = 'Q';
        (void)write(g_pipe_fds[1], &b, 1);
    }
    // 转发回 ART Signal Catcher 线程（保留系统原样输出 ANR trace）
    pid_t catcher_tid = findSignalCatcherTid();
    if (catcher_tid > 0) {
        syscall(SYS_tgkill, getpid(), catcher_tid, SIGQUIT);
    }
}

void* monitorLoop(void*) {
    pthread_setname_np(pthread_self(), "CrashSdk-SIGQUIT");
    char buf[16];
    while (true) {
        ssize_t n = read(g_pipe_fds[0], buf, sizeof(buf));
        if (n <= 0) break;
        if (g_vm != nullptr && g_callback_cls != nullptr && g_callback_mid != nullptr) {
            JNIEnv* env = nullptr;
            bool attached = false;
            if (g_vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
                if (g_vm->AttachCurrentThread(&env, nullptr) == JNI_OK) {
                    attached = true;
                }
            }
            if (env != nullptr) {
                env->CallStaticVoidMethod(g_callback_cls, g_callback_mid);
                if (env->ExceptionCheck()) {
                    env->ExceptionClear();
                }
            }
            if (attached) {
                g_vm->DetachCurrentThread();
            }
        }
    }
    return nullptr;
}
} // namespace

bool SigQuitAnrMonitor::install(JavaVM* vm, jclass callback_class) {
    bool expected = false;
    if (!g_installed.compare_exchange_strong(expected, true)) {
        return true;
    }
    if (vm == nullptr || callback_class == nullptr) return false;

    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK || env == nullptr) {
        return false;
    }

    jmethodID mid = env->GetStaticMethodID(callback_class, "onNativeSigQuitReceived", "()V");
    if (mid == nullptr) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return false;
    }

    if (pipe(g_pipe_fds) != 0) {
        return false;
    }
    fcntl(g_pipe_fds[1], F_SETFL, O_NONBLOCK);

    g_vm = vm;
    g_callback_cls = static_cast<jclass>(env->NewGlobalRef(callback_class));
    g_callback_mid = mid;

    pthread_t th;
    pthread_create(&th, nullptr, monitorLoop, nullptr);
    pthread_detach(th);

    // 解除当前线程 SIGQUIT 屏蔽并注册 SIGQUIT(3) 信号处理
    sigset_t set;
    sigemptyset(&set);
    sigaddset(&set, SIGQUIT);
    pthread_sigmask(SIG_UNBLOCK, &set, nullptr);

    struct sigaction sa {};
    sa.sa_sigaction = sigquitHandler;
    sigemptyset(&sa.sa_mask);
    sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
    sigaction(SIGQUIT, &sa, &g_old_sigquit);
    return true;
}

void SigQuitAnrMonitor::triggerDiagnosticSelfSigQuit() {
    if (g_pipe_fds[1] >= 0) {
        char b = 'T';
        (void)write(g_pipe_fds[1], &b, 1);
    }
}

} // namespace crashsdk
