# CrashSDK 2.0

[English](./README.md) | 简体中文 | [架构优化与落地白皮书](./crashsdk.md)

> **工业级、零三方运行时依赖、100% Kotlin + C++17 Android 客户端稳定性与异常监控 SDK** —— 采用微内核 + 六大可插拔 SPI 架构，原生支持 **Android 15+ 16KB ELF 页对齐**、`128KB mmap` 零丢失环形面包屑日志、`SIGQUIT` + `ApplicationExitInfo` 零 STW 低开销 ANR 捕获与四维 OOM 归因诊断。

| 核心属性 | 技术规格 |
| :--- | :--- |
| **AAR 坐标与核心模块** | `com.jack.apm:crashsdk:2.0.0`（`:crashsdk` Android Library 标准 AAR） |
| **演示压测宿主模块** | `:app`（`com.jack.crashdemo`） |
| **语言栈** | **100% Kotlin**（`0` 个 `.java` 源码）+ **C++17**（JNI 与 Async-Signal-Safe 内核） |
| **Android 版本范围** | `minSdk = 24` (Android 7.0) · `targetSdk / compileSdk = 36` |
| **编译与原生工具链** | Gradle `9.1.0` · AGP `9.0.1` · NDK `29.0.14206865` · CMake `3.31.6` |
| **ABI 与 16KB 页对齐** | `arm64-v8a`、`armeabi-v7a`、`x86_64` —— **全部 `LOAD` 段实测满足 `0x4000` (16KB) 对齐** |
| **第三方运行时依赖** | **0 依赖**（已彻底移除旧 `ormlite-library.jar`、`gson.jar` 与历史 4KB 静态 `.so`） |

---

## 1. 核心架构亮点

CrashSDK 2.0 彻底重构了旧版（2017 年 KSCrash 移植 + OrmLite SQLite 异步写库）工程，融合了 **Google（Crashpad / `ApplicationExitInfo`）、微信（Matrix `SIGQUIT` / `Xlog mmap`）、字节跳动与 Meta（Async-Signal-Safe 墓碑转储与 KOOM 资源归因）** 的生产级最佳实践：

1. **微内核 + 六大可插拔 SPI 契约**：
   - 顶层唯一门面 [`CrashSdk`](./crashsdk/src/main/kotlin/com/jack/crashsdk/CrashSdk.kt) 与配置器 [`CrashSdkConfig`](./crashsdk/src/main/kotlin/com/jack/crashsdk/CrashSdkConfig.kt) 通过 `IJavaCrashEngine`、`INativeCrashEngine`、`IAnrEngine`、`IOomEngine`、`ILogStoreEngine`、`ICrashUploader` 六大 SPI 解耦。
   - 默认开箱即用内置 16KB 引擎，同时支持一行代码无缝切换外部引擎（已内置 [`XCrashNativeEngineAdapter`](./crashsdk/src/main/kotlin/com/jack/crashsdk/nativecrash/PluggableNativeAdapters.kt) 与 [`CrashpadNativeEngineAdapter`](./crashsdk/src/main/kotlin/com/jack/crashsdk/nativecrash/PluggableNativeAdapters.kt)）。
2. **预热独立干净线程 Java/Kotlin 崩溃引擎 + 启动闪退自愈（SafeMode）**：
   - 初始化时预先启动独立的 `CrashSdk-JavaDumper` 守护线程；发生 `StackOverflowError` 或 `OutOfMemoryError` 时直接唤醒预热线程执行轻量转储，杜绝崩溃线程栈耗尽引发二次崩溃。
   - 使用 `CountDownLatch(3000ms)` 同步完成磁盘落盘后再链式移交原有 `UncaughtExceptionHandler`，解决旧版异步写 SQLite 进程退出即丢数据的顽疾。
   - **16B `mmap` 三级启动保护（`startup_safemode.mmap`）**：原子记录 `<5s` 连续启动闪退次数（连续 2 次触发 `LEVEL_1_CLEAR_CACHE` 清理缓存建议；连续 `>=3` 次触发 `LEVEL_2_SAFE_MODE` 熔断高危开关建议；稳定运行满 5 秒自动清零）。
3. **16KB 页对齐 Native / C++ 异常信号引擎**：
   - 独立分配 `64KB` `sigaltstack` 备用信号栈，防止 Native 栈溢出时信号处理器二次崩溃。
   - 完整接管 `SIGSEGV`、`SIGBUS`、`SIGABRT`、`SIGFPE`、`SIGILL`、`SIGTRAP` 六大致命信号及 `std::set_terminate`（C++ 未捕获异常），处理完毕后保留 `oldact` 链式转发。
   - 信号上下文中严格遵守 **Async-Signal-Safe** 规范：仅调用底层 POSIX `open` / `write` 落盘墓碑，并基于 `_Unwind_Backtrace` + `dladdr` 回溯调用栈，零堆内存分配（`malloc`）。
4. **零 STW 低开销现代 ANR 监控引擎**：
   - 彻底废弃旧版每秒 `Thread.getAllStackTraces()` 全线程轮询（每次均触发 ART 虚拟机全局 `SuspendAll` 停顿）。
   - 采用 **Native 劫持 `SIGQUIT(3)` + 预建 `pipe` 异步唤醒 JNI 采集线程**（并经 `tgkill` 无损转发回 ART `Signal Catcher` 线程，不影响系统 `/data/anr` 生成），结合 **`LooperHistoryRing`**（主线程过去 5 秒消息调度的墙钟耗时 vs 线程 CPU 耗时环形记录，快消息自动合并，仅在单条 `>=300ms` 慢消息时定向抓主线程栈）以及 **Android 11+ `ApplicationExitInfo`** 冷启动离线对账（自动补齐 `REASON_ANR`、`REASON_LOW_MEMORY`、`REASON_CRASH_NATIVE`）。
5. **四维全域 OOM 实时巡检与精准归类**：
   - 后台 15 秒轻量巡检 + OOM 发生瞬间四维快照，自动区分 **Java 堆耗尽（`JAVA_OOM_HEAP`）**、**线程爆炸（`JAVA_OOM_THREAD`，按标准化线程名前缀聚合 Top 组）**、**文件句柄泄漏（`JAVA_OOM_FD`，解析 `/proc/self/fd` `Os.readlink` 按目标前缀聚合 Top 组）** 与 **Native 内存水位（`NATIVE_OOM`）**。
6. **`128KB mmap` 零丢失环形日志与 P0/P1/P2 分级上传**：
   - 基于 `mmap(MAP_SHARED)` 的 `breadcrumbs.mmap` 由操作系统页缓存直接刷盘，即使遭遇 `SIGSEGV`、`SIGKILL` 或系统 LMK 强杀也不丢最后一条面包屑；同时预分配 3 个 `64KB` 应急墓碑槽位（`reserved/slot_*.tmp`）抵御极端磁盘满/FD 耗尽场景，内置 `50MB / 7天` 自动滚动配额。
   - 支持 `P0`（`<4KB` 极速摘要）、`P1`（GZip 压缩诊断归档）、`P2`（仅 Wi-Fi 分片令牌上传裁剪后 Hprof）三级上传策略。

---

## 2. 系统分层架构图

```mermaid
flowchart TB
    subgraph HOST["宿主应用 (:app / 业务客户端)"]
        APP["CrashSdk.init(CrashSdkConfig) · logBreadcrumb · putTag · setUserId"]
    end

    subgraph KERNEL["CrashSDK 2.0 微内核门面 (com.jack.crashsdk)"]
        FACADE["CrashSdk 顶层门面 + Activity 生命周期追踪 + SHA-256 堆栈指纹计算"]
        SAFE["SafeModeManager (16B startup_safemode.mmap · <5s 连续启动闪退自愈)"]
        SPI["六大可插拔 SPI: Java | Native | ANR | OOM | LogStore | Uploader"]
    end

    subgraph ENGINES["四大现代默认收集引擎"]
        JAVA["IsolatedThreadJavaEngine\n预热独立转储线程 + 3s 同步落盘"]
        NAT["SignalNativeCrashEngine (libcrashsdk.so)\n64KB sigaltstack + Async-Signal-Safe 写墓碑\n(支持一键替换 XCrash / Crashpad 适配器)"]
        ANR["SigQuitAnrEngine\nSIGQUIT 异步管道 + LooperHistoryRing + ExitInfo 对账"]
        OOM["CompositeOomEngine\nJava Heap + Native PSS + 线程前缀聚合 + /proc/self/fd"]
    end

    subgraph STORAGE_UPLOAD["零丢失本地存储与分级上传"]
        STORE["MmapTombstoneStore\n128KB breadcrumbs.mmap + 预分配墓碑槽位 + 50MB/7天配额"]
        UP["TieredCrashUploader\nP0 极速摘要 | P1 GZip 归档 | P2 Wi-Fi 分片 Hprof"]
    end

    APP --> FACADE
    FACADE --> SAFE & SPI
    SPI --> JAVA & NAT & ANR & OOM
    JAVA & NAT & ANR & OOM --> STORE --> UP
```

---

## 3. 工程目录结构

```text
CrashSDK/
├── build.gradle.kts                     # 根构建脚本 (AGP 9.0.1)
├── settings.gradle.kts                  # 扁平双模块声明: include(":crashsdk", ":app")
├── gradle.properties                    # JVM 与构建参数配置
├── crashsdk.md                          # CrashSDK 2.0 架构设计与落地方案白皮书
├── README.md                            # 英文主文档
├── README.zh-CN.md                      # 简体中文文档（本文档）
├── crashsdk/                            # 核心 SDK 库模块（产出 crashsdk-release.aar）
│   ├── build.gradle.kts                 # NDK r29、CMake 3.31.6、Maven 发布配置 (com.jack.apm:crashsdk:2.0.0)
│   ├── consumer-rules.pro               # 随 AAR 自动下发的混淆保护规则（宿主零手工配置）
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── cpp/                         # C++17 原生内核（16KB 页对齐 libcrashsdk.so）
│       │   ├── CMakeLists.txt           # -Wl,-z,max-page-size=16384、--build-id=sha1、-fexceptions
│       │   ├── crashsdk_jni.cpp         # JNI 导出符号 (Java_com_jack_crashsdk_internal_NativeBridge_*)
│       │   ├── mmap_ring_log.h/.cpp     # 128KB MAP_SHARED 环形面包屑日志引擎
│       │   ├── native_crash_engine.h/.cpp # sigaltstack + 6 大信号 + std::set_terminate + 栈回溯
│       │   └── sigquit_anr_monitor.h/.cpp # SIGQUIT(3) 拦截 + pipe 异步通知 + tgkill 转发
│       └── kotlin/com/jack/crashsdk/
│           ├── CrashSdk.kt              # 微内核唯一单例门面
│           ├── CrashSdkConfig.kt        # Builder 链式配置与 SPI 注入入口
│           ├── model/CrashModels.kt     # 14 类 CrashCategory、CrashSummary、CrashRecord、OomSnapshot
│           ├── spi/CrashEngines.kt      # 6 大 SPI 接口契约与 CrashEventSink
│           ├── internal/NativeBridge.kt # 内部 JNI 桥接加载器
│           ├── kotlin/                  # Java/Kotlin 崩溃捕获与启动闪退保护
│           │   ├── IsolatedThreadJavaEngine.kt
│           │   └── SafeModeManager.kt
│           ├── nativecrash/             # 默认 16KB 信号引擎与可插拔外部适配器
│           │   ├── SignalNativeCrashEngine.kt
│           │   └── PluggableNativeAdapters.kt
│           ├── anr/                     # SIGQUIT + 主线程 5s 消息环 + Android 11+ ExitInfo 对账
│           │   ├── SigQuitAnrEngine.kt
│           │   ├── LooperHistoryRing.kt
│           │   └── ExitInfoReconciler.kt
│           ├── oom/
│           │   └── CompositeOomEngine.kt
│           ├── store/
│           │   └── MmapTombstoneStore.kt
│           └── upload/
│               └── TieredCrashUploader.kt
└── app/                                 # 全 Kotlin 演示与全链路压测宿主 (com.jack.crashdemo)
    ├── build.gradle.kts
    └── src/main/
        ├── AndroidManifest.xml          # 开启 android:gwpAsanMode="always" 辅助线上踩内存检测
        └── kotlin/com/jack/crashdemo/
            ├── CrashDemoApp.kt          # Application 标准初始化范例
            └── MainActivity.kt          # 交互式压测面板 + Intent 自动化测试入口
```

---

## 4. 快速接入与 API 指南

### 4.1 引入依赖

**方式一：生产业务接入（推荐标准 Maven AAR 依赖）**

```kotlin
dependencies {
    implementation("com.jack.apm:crashsdk:2.0.0")
}
```

**方式二：同仓源码子模块依赖**

```kotlin
dependencies {
    implementation(project(":crashsdk"))
}
```

### 4.2 在 `Application.onCreate()` 中一行初始化

```kotlin
package com.jack.crashdemo

import android.app.Application
import android.util.Log
import com.jack.crashsdk.CrashSdk
import com.jack.crashsdk.CrashSdkConfig
import com.jack.crashsdk.model.SafeModeLevel

class MyApp : Application() {
    override fun onCreate() {
        super.onCreate()

        val config = CrashSdkConfig.Builder(this)
            .appId("your_app_id")
            .appVersion("2.0.0")
            .channel("official")
            .uploadEndpoint("https://apm.example.com/api/v2/crash/upload")
            .debuggable(false)
            .enableJavaCrash(true)
            .enableNativeCrash(true)
            .enableAnrMonitor(true)
            .enableOomMonitor(true)
            .onSafeModeTriggered { state ->
                when (state.level) {
                    SafeModeLevel.LEVEL_1_CLEAR_CACHE -> {
                        // 连续 2 次 <5s 启动闪退：建议清理本地动态缓存
                    }
                    SafeModeLevel.LEVEL_2_SAFE_MODE -> {
                        // 连续 >=3 次 <5s 启动闪退：建议熔断高危 AB 实验开关并拉取热修配置
                    }
                    SafeModeLevel.NORMAL -> Unit
                }
            }
            .onCrashCaptured { record ->
                Log.i("APM", "捕获异常: category=${record.summary.category}, fp=${record.summary.fingerprint}")
            }
            .build()

        CrashSdk.init(config)
        CrashSdk.setUserId("uid_10086")
        CrashSdk.putTag("ab_group", "checkout_v3")
    }
}
```

### 4.3 运行时面包屑、标签与按需诊断 API

```kotlin
// 写入 128KB mmap 环形面包屑日志（无锁/微秒级，进程被强杀亦不丢失）
CrashSdk.logBreadcrumb("I", "Payment", "提交订单: id=99201")

// 读取近期持久化的面包屑轨迹
val recentLogs: String = CrashSdk.readRecentBreadcrumbs()

// 主动采集当前四维 OOM 资源快照（Java Heap / Native PSS / 线程分组 / FD 分组）
val oomSnapshot = CrashSdk.captureOomSnapshot()

// 导出主线程最近 5 秒消息调度与慢消息历史环
val looperHistory: String = CrashSdk.dumpRecentAnrHistory()

// 手动触发待上传报告队列补传
CrashSdk.triggerUploadNow { uploadedCount ->
    Log.i("APM", "本次成功上传并清理 $uploadedCount 份报告")
}
```

### 4.4 通过 SPI 无缝替换底层引擎

上层业务代码零改动，即可在构建 `CrashSdkConfig` 时按需替换任意子引擎：

```kotlin
import com.jack.crashsdk.nativecrash.CrashpadNativeEngineAdapter
import com.jack.crashsdk.nativecrash.XCrashNativeEngineAdapter

val config = CrashSdkConfig.Builder(this)
    // 一行切换为 xCrash 或 Google Crashpad 进程外转储适配器：
    .nativeEngine(XCrashNativeEngineAdapter())
    // 或：.nativeEngine(CrashpadNativeEngineAdapter("https://minidump.example.com/upload"))
    // 亦可注入自定义 Protobuf 上传器、自定义存储或自定义 OOM/ANR 引擎：
    // .uploader(MyProtobufCrashUploader())
    .build()
```

---

## 5. 本地磁盘目录布局与全域异常分类

所有本地文件均收敛隔离在应用私有目录 `<Context.filesDir>/crashsdk_v2/` 下，无需任何额外存储权限：

```text
files/crashsdk_v2/
├── breadcrumbs.mmap             # 131,096 字节（24B 魔数头 + 128KB UTF-8 环形日志区）
├── startup_safemode.mmap        # 16 字节（魔数 + <5s 连续启动闪退计数 + 上次启动时间戳）
├── last_reconciled_exit_ts.txt  # Android 11+ ApplicationExitInfo 对账水位线（防重复上报）
├── reserved/
│   └── slot_0..2.tmp            # 3 个 64KB 预分配应急槽位（极端磁盘满时降级覆盖写入）
├── tombstones/                  # Native 信号处理器落盘的原始墓碑（下次冷启 IdleHandler 自动归档清空）
└── records/                     # 统一结构化报告 (<timestamp>_<CATEGORY>.log，50MB / 7天自动配额淘汰)
```

**14 类标准 `CrashCategory` 分类体系**：
- **Java / Kotlin 与系统降噪**：`JAVA_CRASH`、`OS_SYSTEM_NOISE`（自动识别 `DeadSystemException` 等系统服务死亡噪音并降级隔离）
- **OOM 与资源枯竭**：`JAVA_OOM_HEAP`、`JAVA_OOM_THREAD`、`JAVA_OOM_FD`、`NATIVE_OOM`、`EXIT_LMK`
- **Native 信号与 C++ 异常**：`NATIVE_SIGNAL`、`CPP_EXCEPTION`
- **ANR 根因分桶**：`ANR_INPUT_OR_MAIN`（`ANR_MAIN`）、`ANR_LOCK`（死锁/锁竞争）、`ANR_BINDER`（跨进程阻塞）、`ANR_IO_FSYNC`（主线程同步 IO）、`ANR_CPU_STARVATION`（系统/进程 CPU 饥饿）

---

## 6. 编译构建、16KB 对齐核查与真机/模拟器压测

### 6.1 编译 Release AAR 与压测宿主 APK

```bash
./gradlew :crashsdk:assembleRelease :app:assembleDebug
```

- 标准 AAR 产物：`crashsdk/build/outputs/aar/crashsdk-release.aar`（约 `451 KB`）
- 压测宿主 APK：`app/build/outputs/apk/debug/app-debug.apk`

### 6.2 校验 `.so` 16KB ELF 页对齐（Android 15+ Google Play 准入标准）

```bash
unzip -qo crashsdk/build/outputs/aar/crashsdk-release.aar -d /tmp/aar_check
$ANDROID_HOME/ndk/29.0.14206865/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-readelf -l \
  /tmp/aar_check/jni/arm64-v8a/libcrashsdk.so | grep LOAD
```

实测输出（`arm64-v8a`、`x86_64`、`armeabi-v7a` 三大 ABI 所有 `LOAD` 段对齐均为 `0x4000` = 16KB）：

```text
  LOAD  0x000000 0x0000000000000000 0x0000000000000000 0x05a4e0 0x05a4e0 R E 0x4000
  LOAD  0x05a4e0 0x000000000005e4e0 0x000000000005e4e0 0x004b00 0x004b20 RW  0x4000
  LOAD  0x05efe0 0x0000000000066fe0 0x0000000000066fe0 0x000208 0x0015b0 RW  0x4000
```

### 6.3 演示压测台（`:app`）交互验证与 ADB 自动化回归

安装并打开压测控制台：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.jack.crashdemo/.MainActivity
```

除界面一键按钮外，`MainActivity` 内置 `--es auto_test <mode>` 自动化压测钩子，便于 CI 与命令行快速回归：

| 验证场景 | ADB 一键执行命令 |
| :--- | :--- |
| **`mmap` 面包屑写入与回读** | `adb shell am start -S -n com.jack.crashdemo/.MainActivity --es auto_test breadcrumb` |
| **OOM 四维实时快照采集** | `adb shell am start -S -n com.jack.crashdemo/.MainActivity --es auto_test oom` |
| **`SIGQUIT` 异步 ANR 诊断落盘** | `adb shell am start -S -n com.jack.crashdemo/.MainActivity --es auto_test sigquit` |
| **Java / Kotlin 未捕获异常落盘** | `adb shell am start -S -n com.jack.crashdemo/.MainActivity --es auto_test java_crash` |
| **Native `SIGSEGV` 墓碑与冷启归档** | `adb shell am start -S -n com.jack.crashdemo/.MainActivity --es auto_test native_sigsegv` |
| **C++ 未捕获异常 (`std::terminate`)** | `adb shell am start -S -n com.jack.crashdemo/.MainActivity --es auto_test cpp_exception` |
| **核查设备真实落盘报告目录** | `adb shell "run-as com.jack.crashdemo ls -la files/crashsdk_v2/records"` |

---

## 7. 从旧版 1.x 到 2.0 的演进对比

| 架构维度 | 旧版 1.x（2017 KSCrash 移植工程） | CrashSDK 2.0（当前现代架构） |
| :--- | :--- | :--- |
| **代码语言与包名** | Java + 36 个 Apple/ObjC 死文件（`com.wanmei.*`） | **100% Kotlin + C++17**（`com.jack.crashsdk`，0 Java 文件） |
| **Native 构建与产物** | 静态旧 4KB `jniLibs/*.so` + 手工 `makeJar` | **NDK r29 + CMake 3.31.6** 源码直编，**`0x4000` (16KB) 对齐标准 AAR** |
| **Java 崩溃落盘** | 崩溃回调内 `new Thread().start()` 异步写 OrmLite SQLite（极易丢失） | 预热独立干净线程 `CrashSdk-JavaDumper` + **3s 同步文件落盘** |
| **ANR 监控机制** | 每秒 `Thread.getAllStackTraces()` 轮询（触发全局 STW 卡顿） | **`SIGQUIT(3)` 异步管道 + 5s `LooperHistoryRing` + `ApplicationExitInfo`** |
| **OOM 诊断能力** | 仅记录笼统的 `OutOfMemoryError` 堆栈 | **四维归因**（Java Heap / Native PSS / 线程前缀聚合 / `/proc/self/fd` 聚合） |
| **运行日志与存储** | 堆内存缓存 + `ormlite-library.jar` SQLite | **128KB `mmap(MAP_SHARED)` 零丢失环形日志** + 预分配应急槽位 |
