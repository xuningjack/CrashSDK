#pragma once

#include <cstddef>
#include <string>

namespace crashsdk {

// 128KB 环形 mmap 日志缓冲（进程 SIGKILL 强杀由 Linux 内核自动刷盘，临终日志零丢失）
class MmapRingLog {
public:
    static bool init(const char* file_path, size_t capacity_bytes = 128 * 1024);
    static void append(const char* line, size_t len);
    static std::string readAll();
    static void clear();
};

} // namespace crashsdk
