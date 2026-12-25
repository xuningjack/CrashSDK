cmake_minimum_required(VERSION 3.22.1)
project(crashsdk_native LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(crashsdk SHARED
    mmap_ring_log.cpp
    native_crash_engine.cpp
    sigquit_anr_monitor.cpp
    crashsdk_jni.cpp
)

# 开启 -fexceptions 支持 C++ 未捕获异常演示与 std::set_terminate 捕获
# 保留 -fno-omit-frame-pointer 保障 ARM64/x86_64 原线程 FP 链回溯
# 导出动态符号表 (-Wl,--export-dynamic) 使运行时 dladdr() 可精准命中 C++ 函数名与指令偏移
target_compile_options(crashsdk PRIVATE
    -fexceptions
    -ffunction-sections
    -fdata-sections
    -Oz
    -fno-omit-frame-pointer
    -Wall
    -Wextra
    -Wno-unused-parameter
)

# Android 15/16 强制 16KB Page Size 对齐 + ELF BuildID + 动态符号导出 + 死代码段回收
target_link_options(crashsdk PRIVATE
    -Wl,-z,max-page-size=16384
    -Wl,--gc-sections
    -Wl,--build-id=sha1
    -Wl,--export-dynamic
)

find_library(log-lib log)
target_link_libraries(crashsdk PRIVATE ${log-lib})
