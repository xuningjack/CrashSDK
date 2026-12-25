<!-- Generated: 2026-12-25 | Project: CrashSDK 2.0 | Language: zh-CN | Status: Ready for Architecture Review -->

[← 返回工作区总入口 CODEMAP.md](../CODEMAP.md) ｜ [总架构参考：00 · 现代客户端稳定性与日志总架构](../docs/architecture/00-modern-stability-and-log-architecture.md)

# `CrashSDK 2.0` 现代客户端稳定性监控终极可实施方案

> **方案定位**：本方案面向 Android 11 ~ Android 16+（含 **16KB Page Size 强制标准**）生产级客户端，基于对存量 `CrashSDK`（2017 年 KSCrash 移植版）的全面源码审计，融合 **Google（Crashpad / `ApplicationExitInfo` / `GWP-ASan`）**、**Facebook / Meta（`Profilo` / `Freyr` / 二阶段符号化）** 与 **字节跳动（Slardar NPTH / `ByteHook` / `Raphael` / `ShadowHook`）** 及业界最可靠的开源事实标准（`xCrash`、`KOOM`、`Mars Xlog`），通过 **微内核 + 可插拔 SPI 接口封装**，给出覆盖 **原生 Java/Kotlin Crash、Native/JNI Crash、ANR、全域 OOM（Java/Native/Thread/FD）** 以及 **日志捕获 → 归类 → 本地零丢失存储 → 分级上传 → 工程重构与 AAR 交付** 的完整可落地蓝图。

---

## 1. 现状诊断与工业界最可靠技术选型

### 1.1 存量 `CrashSDK`（2017 版）八大核心病灶诊断

| 编号 | 所在位置 | 存量核心缺陷 | 线上实际危害 |
| :---: | :--- | :--- | :--- |
| **1** | `JCrashInstallationLocal.java` | Java 崩溃回调内启动 `AsyncTask`（`SaveCrashEventTask`）异步写 OrmLite SQLite 且不等待即移交 `oldHandler` 强杀进程 | 事务未提交进程即死，**严重漏报 Java Crash 且易损毁本地数据库** |
| **2** | `StackTraceCollector.java` | 后台线程每 `1000ms` 无条件调用 **`Thread.getAllStackTraces()`** | 百线程 App 每秒触发一次 ART 全局 `SuspendAll`（STW），**监控组件自身制造严重掉帧与 ANR** |
| **3** | `UILooperObserver` / `FPSFrameCallBack` | 依赖消息结束 `<<<<< Finished` 或下一帧 `doFrame` 才结算耗时 | **主线程彻底死锁时永远走不到结束回调而直接漏报**；无触摸场景下长消息又大量误报 |
| **4** | 全工程 | 缺失 **OOM（Java Heap / Native Heap / 线程爆炸 / FD 耗尽）** 专项分类与无卡顿 Hprof 采集 | 线上 OOM 仅剩一句无价值的 `OutOfMemoryError`，无法定位泄漏源 |
| **5** | `Source/KSCrash` & `Android/Source` | 10 个同名文件相互遮蔽 + **36 个未编译的 Apple/ObjC/Swift 死文件** + **16 个零引用 Java 孤岛类**（`filter/*`、`init/*` 等） | 工程臃肿、维护心智负担重、跨两层目录 `../../Source` 难以排查 |
| **6** | `Android/jniLibs/` | 7 个 2017 年预编译静态 `.so`（含早已废弃的 `armeabi`/`mips`/`mips64`，且仅 **4KB 对齐**） | **在 Android 15/16 16KB Page Size 设备上启动直接闪退并被 Google Play 拒审** |
| **7** | `Android/app/build.gradle` & `help.txt` | 库模块误命名为 `:app`，要求手工改脚本打 `.jar`；使用已停服的 `jcenter()` 与 AGP `2.3.3` | 打 `.jar` 会直接丢失 `.so` 与 Manifest；现代 Android Studio 无法编译 |
| **8** | `OrmLite` + `Downloader.java` | 依赖古老的 `ormlite-library.jar` 与 `gson-2.4-onesdk.jar`；无 `mmap` 临终日志、无分级限流、无启动闪退自愈 | 强杀/`SIGKILL` 必丢临终日志；线上爆发高频 Bug 时易打垮日志网关 |

### 1.2 市面上使用最多、最可靠的 Android 工业级选型矩阵

| 监控维度 | 工业界最可靠实现（推荐选型） | 参考标杆 | 官方代码仓库地址 | 16KB 页大小与维护现状说明 |
| :--- | :--- | :--- | :--- | :--- |
| **Native Crash 主力默认引擎** | **`xCrash` 源码内置重编版**（`clone`+`execve` 伪进程外 `ptrace` 转储可读 Tombstone + `abort_msg`） | 字节跳动 NPTH / 爱奇艺 | https://github.com/iqiyi/xCrash | **关键排坑**：Maven 官方旧 `3.1.0` AAR 为 4KB 对齐不可直用；**拉取 C 源码纳入 `:crashsdk/src/main/cpp/` 使用本机 NDK r29 + `-Wl,-z,max-page-size=16384` 编译即可原生完美支持 16KB！**且产出可读 Tombstone 零后端改造 |
| **Native Crash 企业级备选引擎** | **Google `Crashpad`**（独立守护进程 `crashpad_handler` Out-of-Process Minidump） | Google Chromium / Sentry | https://github.com/chromium/crashpad<br/>https://github.com/getsentry/sentry-native | `sentry-native` 已全面适配 NDK r27~r29 与 16KB 页大小；通过 SPI 预留适配器，后端建好 `.dmp` 符号化集群后一行代码切换 |
| **Native 线上踩内存检测** | **Android 11+ Bionic 原生 `GWP-ASan`** | Google Android OS | Android 系统内置（`android:gwpAsanMode`） | 零包体积、零可感知损耗，第一现场抓获 Use-After-Free 与堆越界写双堆栈 |
| **ANR 精准捕获** | **Native `SIGQUIT(3)` 信号劫持 + `NOT_RESPONDING` 校验 + 主线程 5s 消息黑匣子 + `ApplicationExitInfo` 双轨** | 字节跳动 Slardar / 微信 Matrix / Meta `Freyr` & `Profilo` / Google | https://github.com/Tencent/matrix<br/>https://github.com/facebookincubator/profilo | 平时 0 轮询、0 STW，毫秒级捕获真实 ANR 并由 Android 11+ `ApplicationExitInfo` 100% 事后对账 |
| **Java Heap OOM 快照** | **`KOOM` 范式（阈值触发 Linux `fork()` CoW 子进程无卡顿 Dump + 流式裁剪 Hprof）** | 快手 `KOOM` / 微信 Matrix | https://github.com/KwaiAppTeam/KOOM | 主进程仅暂停 `~5ms`，500MB Hprof 剥离图片像素压至 `5~15MB` |
| **Native Heap / Thread / FD OOM** | **字节跳动 `ByteHook`（PLT Hook）+ `Raphael`（Native 内存聚合）+ `/proc/self/{status,fd}`** | 字节跳动西瓜/抖音 | https://github.com/bytedance/bhook<br/>https://github.com/bytedance/memory-leak-detector<br/>https://github.com/bytedance/android-inline-hook | `ByteHook` / `ShadowHook` 持续积极维护，全面支持 ARM64 与现代 Android 版本 |
| **零丢失本地日志存储** | **`mmap` 内存映射环形缓冲 + 流式 Zstd 压缩加密 + 预分配崩溃墓碑槽位** | 微信 `Mars Xlog` | https://github.com/Tencent/mars | 进程被 `SIGKILL` 瞬杀由 OS 内核刷脏页，临终日志 100% 零丢失 |

> **关于原版 `KSCrash` 的明确说明**：上游 [kstenerud/KSCrash](https://github.com/kstenerud/KSCrash)（最新 `v2.6.x`）官方仅维护 **Apple 平台（iOS/macOS/tvOS/watchOS/visionOS）**，不支持 Android，因此**不可直接拉取上游替换**。本项目现有的 78 个有效纯 C 文件可清理去重后封装为 `KSCrashLegacyEngine` 作为备选 SPI 实现，不再作为长期演进主力。

### 1.3 `CrashSDK 2.0` 微内核 + SPI 可插拔总体架构图

```mermaid
flowchart TB
    subgraph HOST["宿主业务应用 (仅一行依赖 implementation com.jack.apm:crashsdk:2.0.0)"]
        APP["Application.attachBaseContext() -> CrashSdk.init(config)<br/>业务面包屑 CrashSdk.logBreadcrumb() / putTag()"]
    end

    subgraph CORE["CrashSDK 2.0 微内核门面层 (:crashsdk)"]
        FACADE["CrashSdk 唯一顶层门面 & 生命周期协调器"]
        SAFE["SafeMode 启动连续闪退三级自愈控制器 (mmap 原子计数 <5s)"]
        EXIT["ApplicationExitInfo 对账器 (Android 11+ 补齐 LMK/ANR/Native 墓碑)"]
        FINGER["端侧轻量归类器 (异常四级打标 + 帧清洗 + 特征指纹)"]
    end

    subgraph SPI["五大可插拔核心 SPI 契约层 (彻底解耦具体底层实现)"]
        S_JAVA["IJavaCrashEngine<br/>默认: IsolatedThreadJavaEngine (预热干净线程)"]
        S_NAT["INativeCrashEngine<br/>默认: XCrashSourceEngine (NDK r29 16KB)<br/>可切换: CrashpadNativeEngine / KSCrashLegacyEngine"]
        S_ANR["IAnrEngine<br/>默认: SigQuitAnrEngine (SIGQUIT + 5s消息环 + ExitInfo)"]
        S_OOM["IOomEngine<br/>默认: CompositeOomEngine (CoW Hprof + bhook/Raphael + Thread/FD)"]
        S_STORE["ILogStoreEngine & ICrashUploader<br/>默认: MmapTombstoneStore + TieredWorkUploader (P0/P1/P2)"]
    end

    APP --> FACADE
    FACADE --> SAFE & EXIT & FINGER
    FACADE --> S_JAVA & S_NAT & S_ANR & S_OOM
    S_JAVA & S_NAT & S_ANR & S_OOM & EXIT --> FINGER --> S_STORE
```

---

## 2. 可插拔 SPI 接口封装设计（随时无缝替换底层引擎）

为满足“**选择具体实现前先设计接口封装，方便未来零成本替换 Native/ANR/OOM/存储引擎**”的要求，`:crashsdk` 对内严格面向以下五大 SPI 契约编程：

```java
// 1. Native 崩溃引擎 SPI（可在 XCrash / Crashpad / KSCrashLegacy 间一行切换）
public interface INativeCrashEngine {
    String name();
    void install(Context context, NativeEngineConfig config, CrashEventSink sink);
    void updateAppState(boolean isForeground, String currentPage);
    void putCustomHeader(String key, String value);
    List<File> collectPendingTombstones(); // 扫描上次崩溃遗留的墓碑/Minidump
}

// 2. ANR 捕获引擎 SPI（默认 SigQuitAnrEngine，彻底淘汰旧版每秒 getAllStackTraces）
public interface IAnrEngine {
    void install(Context context, AnrEngineConfig config, CrashEventSink sink);
    String dumpRecentMessageHistory(); // 导出过去 5~10s 主线程消息耗时黑匣子
}

// 3. 全域 OOM 监控引擎 SPI（四合一：Java Heap / Native Heap / Thread / FD）
public interface IOomEngine {
    void install(Context context, OomEngineConfig config, CrashEventSink sink);
    void onJavaOomCaught(OutOfMemoryError oom); // 崩溃瞬态触发 Thread/FD 聚合与分类
}

// 4. 高性能零丢失本地存储 SPI（默认 MmapTombstoneStore，彻底替代 OrmLite SQLite）
public interface ILogStoreEngine {
    void appendBreadcrumb(String level, String tag, String msg); // 写入 mmap 环形区
    File allocateTombstoneSlot(CrashCategory category);          // 复用预分配槽位防 ENOSPC
    void commitRecordSync(CrashRecord record);                   // <50ms 原子落盘
    List<CrashRecord> listPendingRecords(int maxCount);
    void markUploadedAndDelete(String recordId);
}

// 5. 分级上传通道 SPI（默认 TieredCrashUploader，支持宿主注入自研网络/OSS）
public interface ICrashUploader {
    boolean uploadP0Summary(CrashSummary summary);                     // <4KB 秒级摘要
    boolean uploadP1Archive(File zstdArchive, CrashSummary summary);   // 墓碑/Trace/Xlog
    boolean uploadP2HprofChunked(File croppedHprof, String uploadToken); // Wi-Fi 令牌分片
}
```

**宿主装配示例（替换底层实现只需改 1 行配置）**：
```java
CrashSdkConfig config = new CrashSdkConfig.Builder(application)
        .appId("1000").appVersion("2.0.0").channel("official")
        .nativeEngine(new XCrashNativeEngine())      // 未来随时可换 new CrashpadNativeEngine()
        .anrEngine(new SigQuitAnrEngine())           // SIGQUIT + 5s 消息黑匣子 + ApplicationExitInfo
        .oomEngine(new CompositeOomEngine())         // KOOM CoW + ByteHook Native + Thread/FD
        .logStoreEngine(new MmapTombstoneStore())    // mmap 零丢失 + 预分配墓碑
        .build();
CrashSdk.init(config);
```

---

## 3. 四大核心异常（Java Crash · Native Crash · ANR · OOM）最可靠收集实现

### 3.1 原生 Java / Kotlin Crash 收集方案
1. **预热独立干净转储线程防二次崩溃**：初始化时即预创建 `CrashJavaDumper` 等待线程。发生 `StackOverflowError` 或 OOM 时，崩溃线程仅将 `Thread`/`Throwable` 引用交付预热线程并 `wait(3000ms)`，在拥有完整独立栈空间的干净线程中完成上下文拼接与原子落盘，杜绝二次崩溃。
2. **并发熔断与责任链无损传递**：`AtomicBoolean isHandling` 保证多线程并发崩塌时仅首位完整写盘；写盘完毕（耗时 `<50ms`）后**无条件调用 `oldUncaughtExceptionHandler.uncaughtException(t, e)`**，兼容系统默认清理与第三方 SDK。
3. **系统噪音隔离与协程治理**：自动为 `DeadSystemException` / `DeadObjectException` 打标 `OS_NOISE` 与业务崩溃率隔离；提供 `CrashSdk.coroutineExceptionHandler()` 统一收口未捕获协程异常。

### 3.2 Native / JNI Crash 收集方案（Google Crashpad × 字节/xCrash 进程外范式）

```mermaid
sequenceDiagram
    participant Fault as "崩溃线程 (堆/arena锁可能已损坏)"
    participant Sig as "信号处理函数 (64KB sigaltstack, 100% Async-Signal-Safe)"
    participant Dumper as "独立干净转储进程 (xCrash clone+execve / Crashpad Handler)"
    participant Store as "预分配 Tombstone / Minidump 槽位"

    Fault->>Sig: "内核投递 SIGSEGV/SIGABRT/SIGBUS/SIGILL/SIGFPE/SIGTRAP"
    Note over Sig: "铁律: 零 malloc / 零锁 / 零 C++ STL / 零 JNI 回调!"
    Sig->>Dumper: "clone+execve (或 socketpair) 唤醒独立干净进程并传递 pid/tid/ucontext"
    Dumper->>Fault: "ptrace(PTRACE_ATTACH) 冻结目标进程所有线程"
    Dumper->>Dumper: "采集: CPU寄存器 + /proc/pid/maps + ELF BuildID + ARM64 FP/CFI 回溯 + libc abort_msg_t + FD/Meminfo"
    Dumper->>Store: "写入标准可读 Tombstone (仅记录 so名 + BuildID + pc_offset)"
    Dumper->>Fault: "ptrace(PTRACE_DETACH) 释放"
    Sig->>Fault: "恢复 ART libsigchain / oldact 移交系统 debuggerd 退出"
```

- **双安全防线**：强制注册 `64KB` `sigaltstack`（`SA_ONSTACK | SA_SIGINFO`）防 C++ 递归栈溢出失捕；严格兼容 ART `libsigchain.so` 不截胡 JVM 隐式空指针信号。
- **线上踩内存（UAF / 堆越界）灰盒捕手**：在 `:crashsdk` 的 `AndroidManifest.xml` / 宿主中按灰度开启 Android 11+ 原生 **`android:gwpAsanMode="always"`**，以近乎 0 的性能开销在踩内存第一指令瞬间捕获**“分配栈 + 释放栈 + 非法访问栈”**三联堆栈。

### 3.3 ANR 精准收集方案（字节 Slardar / Meta Freyr / 微信 Matrix × Google 双轨闭环）

彻底废除旧 `CrashSDK` 每秒 `Thread.getAllStackTraces()` 的 STW 毒瘤，采用 **“实时 `SIGQUIT(3)` 信号劫持 + 5s 主线程消息黑匣子 + `ApplicationExitInfo` 事后对账”** 双轨闭环：

```mermaid
sequenceDiagram
    participant AMS as "system_server (Input 5s / Broadcast 10s / Service 20s)"
    participant Native as "SigQuitAnrEngine (Native SIGQUIT 监听, 平时 0 轮询)"
    participant Ring as "主线程 5s 消息历史黑匣子 (WallTime vs CpuTime)"
    participant Catcher as "ART SignalCatcher"
    participant Verify as "异步校验器 (20s 内查 NOT_RESPONDING)"
    participant Exit as "下次冷启动 ApplicationExitInfo (Android 11+)"

    AMS->>Native: "系统判定 ANR -> 投递 SIGQUIT(3)"
    Native->>Ring: "1. 毫秒级冻结过去 5~10s 主线程消息耗时环 + 仅抓主线程当前栈"
    Native->>Catcher: "2. tgkill 原样转发 SIGQUIT 给 ART SignalCatcher (不破坏官方 trace)"
    Native->>Verify: "3. 异步校验 ActivityManager.getProcessesInErrorState() == NOT_RESPONDING 或队头消息延迟 >=4.5s"
    Verify->>Verify: "确认真 ANR -> 合并 [主栈 + 5s 消息时间轴 + Wall/CPU比 + 内存/Binder态] 写 mmap 墓碑"
    Exit->>Exit: "4. 兜底轨: 冷启查 REASON_ANR 读取官方 getTraceInputStream() 完整锁持有链 (held by thread N) 补齐"
```

- **主线程 5s 消息黑匣子（破解“抓到无辜第 5 秒堆栈”难题）**：
  - 轻量拦截 `Looper` 消息起止，记录每条消息的 **`wallTime`（墙钟）与 `cpuTime`（主线程真实 CPU 耗时）**；
  - `<50ms` 快消息自动合并计数零对象分配；`>=300ms` 慢消息才触发**仅针对主线程单次抓栈（`mainThread.getStackTrace()`，严禁抓全进程！）**，确保前 4.8 秒真正拖垮主线程的慢任务无所遁形。
- **四大 ANR 根因自动归类**：① **锁死锁/锁竞争**（`Wall >> CPU` + `BLOCKED` + 提取持锁线程 `held by thread N` 栈为主因）；② **同步 Binder 阻塞**（栈顶 `BinderProxy.transactNative`）；③ **磁盘 `fsync` 阻塞**（`QueuedWork.waitToFinish` → 强制业务迁移 MMKV 替代 `SharedPreferences`）；④ **整机 CPU 饥饿 / `kswapd0` 内存抖动**（`Wall=5000ms, CPU<50ms, RUNNABLE` 且 `MemAvailable` 极低）。

### 3.4 全域 OOM 收集方案（快手 KOOM × 字节跳动 `ByteHook` & `Raphael` 四维覆盖）

```mermaid
flowchart LR
    MON["低频轻量巡检器 (每 15s 读 /proc 与 Runtime, CPU <0.05%)"] --> C1{"Java Heap 连续3次 >85%?"}
    MON --> C2{"Native PSS > 600MB? (灰度抽样)"}
    MON --> C3{"Threads > 450 或 VmSize > 3.2G?"}
    MON --> C4{"FD 数 > 80% RLIMIT_NOFILE?"}

    C1 -->|"是 (KOOM 范式)"| O1["Native SuspendVM (~5ms) -> Linux fork() CoW -> 父进程秒恢复 ResumeVM<br/>子进程后台流式裁剪 Hprof (剥离 Bitmap/byte[] 原始像素: 500MB -> 8MB)"]
    C2 -->|"是 (字节 bhook+Raphael)"| O2["ByteHook PLT Hook 目标 .so 的 malloc/free/mmap/munmap<br/>按调用栈聚合输出 Top-20 未释放 Native 内存块"]
    C3 -->|"是 (线程爆炸)"| O3["按线程名前缀聚合计数 Top-10 泄漏线程池 + 可选 ByteHook pthread_create 抓建栈"]
    C4 -->|"是 (FD 耗尽)"| O4["遍历 /proc/self/fd readlink 按 Socket/Pipe/Epoll/File 分组聚合 Top-10 泄漏源"]
```

- **频控保护铁律**：单设备每日最多触发 1 次 `fork()` CoW Hprof 裁剪（本地标记冷却期 24h），且仅在设备剩余存储 `>500MB`、电量 `>20%` 时执行，严防影响线上正常用户体验。

---

## 4. 日志捕获、归类、本地零丢失存储、分级上传与性能优化

### 4.1 日志捕获与四维归类聚类
- **无锁环形面包屑**：记录最近 100 条页面路由、关键点击、网络制式变化、前后台切换与 `onTrimMemory` 水位。
- **端云协同归类与符号化**：
  - 端侧按 `JAVA_CRASH` / `OOM_{HEAP,NATIVE,THREAD,FD}` / `NATIVE_SIGNAL` / `ANR_{LOCK,BINDER,IO,CPU}` / `EXIT_LMK` 精确打标；
  - 服务端剥离动态内存地址与系统框架包装帧（`ZygoteInit`、`Handler.dispatchMessage`、`libc abort`），抽取 **Top-3 业务主因帧（In-App Frame）生成 SHA-256 `Issue Fingerprint`** 自动合并百万级重复上报；
  - CI 发版自动归档 R8 `mapping.txt` 与 Native `unstripped .so`（按 `ELF BuildID` 索引），端侧零符号表仅上报 `pc_offset` 彻底瘦身。

### 4.2 本地零丢失存储（彻底移除 `ormlite-library.jar`）
- **运行与面包屑日志**：采用 `128KB~256KB` **`mmap` 内存映射缓冲** + 单条流式增量 Zstd 压缩 + ChaCha20 加密（对标微信 Mars `Xlog`）。写日志纯内存拷贝（主线程耗时 `<0.05ms`），进程遭遇 `SIGKILL` / LMK 强杀由 Linux 内核自动回写脏页，**临终前最后 1ms 日志 100% 不丢**。
- **崩溃报告仓库**：初始化预分配 3 个空白墓碑文件槽位（防磁盘满 `ENOSPC` 或 FD 耗尽 `EMFILE` 导致 `open()` 失败），单端总配额上限 `50MB`、超 `7` 天 FIFO 自动淘汰。

### 4.3 分级异步上传与主流业务容灾优化
- **废弃濒死进程同步 HTTP 上传**：崩溃现场仅执行 `<50ms` 原子落盘即体面退出，彻底消灭弱网假死二次 ANR。
- **三级优先级上传管线**：
  - **P0 致命摘要（`<4KB`）**：下次冷启动首屏渲染完成（`IdleHandler`）立即上报，100% 保障大盘崩溃率分子精准；
  - **P1 完整诊断包（Tombstone / ANR Trace / 裁剪 Xlog，`30~200KB` Zstd）**：交由 `WorkManager` 异步退避上传；服务端对已爆发的高频已知 Bug 下发 `SKIP_ATTACHMENT` 降采样指令，省去 95% 重复带宽；
  - **P2 裁剪 Hprof 快照（`5~15MB`）**：严格限定 **Wi-Fi + 向服务端申请每日限量 `Upload Token`** 通过后分片直传 OSS。
- **启动连续闪退三级 Safe Mode 自愈**：在 `attachBaseContext()` 最早期通过 `mmap` 原子记录启动存活时长（`<5s` 记为启动闪退）——连续 **2 次** 自动清理动态缓存/WebView 缓存；连续 **3 次** 熔断高危 AB 实验开关并拉起极简应急页同步拉取云端热修配置自救。

### 4.4 全链路客户端性能优化量化验收红线

| 性能指标 | 旧版 `CrashSDK` (2017) | `CrashSDK 2.0` 验收红线 |
| :--- | :--- | :--- |
| **日常运行 CPU 增量** | 高（每秒 `getAllStackTraces()` 引发 STW） | **`< 0.3%`**（事件驱动，0 全线程轮询） |
| **主线程单次写日志耗时** | 同步加锁写文件 / SQLite 风险 | **`< 0.05ms`**（`mmap` 纯内存写，0 磁盘 `fsync`） |
| **常驻内存占用** | 含 OrmLite + 大对象队列偏高 | **`< 1.5 MB`**（定长环形槽位 + 128KB mmap） |
| **崩溃现场落盘退出耗时** | `AsyncTask` 丢单或阻塞卡死 | **`< 50 ms`**（预热线程 / 进程外转储） |
| **Java OOM Hprof 主进程暂停** | 未支持（直接 `dumpHprofData` 卡 20s+） | **`< 10 ms`**（Linux `fork` CoW 冻结页表） |
| **单 ABI `.so` 体积增量** | 7 个老旧 ABI，4KB 对齐 | **`< 120 KB`**（仅 3 主流 ABI，**16KB 页对齐**） |

---

## 5. `CrashSDK` 工程重构、去重清理与现代 AAR 交付实施蓝图

### 5.1 精确待删除的冗余文件清单（共 60+ 文件）

1. **Native 层 36 个零引用/Apple 专属/被遮蔽重复文件（全部清理）**：
   - 10 个已被 `Android/Source` 覆盖废弃的 `Source/KSCrash` 同名文件（`KSCrashCachedData.c`、`KSCrashMonitor_System.h`、`KSCPU.c`、`KSDebug.c`、`KSDynamicLinker.c`、`KSMachineContext.c`、`KSMemory.c`、`KSStackCursor_SelfThread.c`、`KSSymbolicator.c`、`KSThread.c`）；
   - 26 个纯 iOS/macOS Objective-C/Swift 死代码（`KSCrash.h/.m`、`KSCrashDoctor.h/.m`、`KSCrashMonitor_Deadlock.m`、`KSCrashMonitor_MachException.c`、`KSCrashMonitor_NSException.m`、`KSCrashMonitor_System.m`、`KSCrashMonitor_Zombie.c`、`KSCPU_Apple.h`、`KSCPU_{arm,arm64,x86_32,x86_64}.c`、`KSDemangle_Swift.cpp`、`KSID.c`、`KSJSONCodecObjC.h/.m`、`KSMach.c`、`KSMachineContext_Apple.h`、`KSObjC.c`、`KSObjCApple.h`、`KSSysCtl.c/.h`、`NSError+SimpleConstructor.h/.m`）。
2. **Java 层 16 个零引用孤岛死代码类（全部清理）**：
   - `org/stenerud/kscrash/init/`（3 个类：`KSCrashInstallation`、`KSCrashInstallationEmail`、`KSCrashInstallationUrl`）；
   - `org/stenerud/kscrash/filter/`（9 个 `KSCrashReportFilter*` 类）+ `MultipartPostBody.java` + 外层重复 `org/stenerud/kscrash/MonitorType.java`；
   - `com/wanmei/crash/db/DatabaseUtils.java` 与 `Demo` 中已注释废弃的 `jack/com/demo/CrashUtils.java`。
3. **陈旧二进制与手工构建垃圾（全部清理）**：
   - `Android/jniLibs/` 下 7 个 2017 年静态 `.so`（`armeabi`/`mips`/`mips64`/`x86`/`x86_64`/`armeabi-v7a`/`arm64-v8a`）；
   - `Android/app/libs/ormlite-library.jar`、`sdk-framework-utils.jar`、`gson-2.4-onesdk.jar`（改用标准 Maven/零反射极简 JSON）；
   - `Android/app/buildJar.bat`、`Android/app/help.txt`、`Android/app/docs/help.doc`、`Android/Demo/build.gradle` 中 Windows 反斜杠 `copyDemo`/`copyLib` 脚本。

### 5.2 目标标准扁平化双模块目录结构（整合 `app`、`Demo`、`Source` 与 `Android/Source`）

彻底移除多余的 `Android/` 嵌套层与外层割裂的 `Source/` 目录，规范整合为标准双模块工程：

```text
CrashSDK/
├── settings.gradle                  # include ':crashsdk', ':sample'
├── build.gradle                     # AGP 8.x + Maven Central + Google 仓库 (淘汰 jcenter)
├── gradle.properties                # AndroidX + 现代 JVM 参数
├── crashsdk.md                      # 本文档（架构与重构实施总蓝图）
├── crashsdk/                        # [原 Android/app 正名] 标准 Android Library (产标准 AAR)
│   ├── build.gradle                 # NDK 29.0.14206865 + CMake 3.31.6 + maven-publish
│   ├── consumer-rules.pro           # 自动随 AAR 透传给宿主的 ProGuard 规则
│   └── src/main/
│       ├── AndroidManifest.xml      # 最小权限声明 + GWP-ASan 可选配置说明
│       ├── cpp/                     # 统一内聚全部 Native 源码 (无跨目录 ../../ 引用)
│       │   ├── CMakeLists.txt       # 强制 -Wl,-z,max-page-size=16384 (16KB 页对齐)
│       │   ├── xcrash_engine/       # 主力默认 Native + SIGQUIT ANR 引擎源码
│       │   ├── mmap_log/            # 轻量 mmap 环形日志与预分配墓碑 C++ 实现
│       │   ├── oom_native/          # fork CoW 辅助 + ByteHook Native/FD 采样桥接
│       │   └── kscrash_legacy/      # [可选保留] 提纯后的 78 个纯 C 文件 (KSCrashLegacyEngine)
│       └── kotlin/com/jack/crashsdk/
│           ├── CrashSdk.java / CrashSdkConfig.java    # 统一门面与配置
│           ├── spi/                 # 五大核心 SPI 接口 (INativeCrashEngine / IAnrEngine / IOomEngine / ILogStoreEngine / ICrashUploader)
│           ├── java/                # 预热干净线程 JavaCrashEngine + SafeMode 闪退自愈
│           ├── nativecrash/         # XCrashNativeEngine / CrashpadNativeEngine(预留) / KSCrashLegacyEngine
│           ├── anr/                 # SigQuitAnrEngine + LooperHistoryRing + ExitInfoReconciler
│           ├── oom/                 # CompositeOomEngine (Java CoW / Native / Thread / FD)
│           ├── store/               # MmapTombstoneStore (零 OrmLite 依赖)
│           └── upload/              # TieredCrashUploader (P0/P1/P2 分级上传)
└── sample/                          # [原 Android/Demo 正名] 演示与全异常压测宿主 App
    ├── build.gradle                 # implementation project(':crashsdk')
    └── src/main/kotlin/...            # 一键触发 Java / Native / C++ / ANR / OOM / SafeMode 验证页
```

### 5.3 现代 NDK r29 + CMake 3.31 + 16KB Page Size 构建配置标准（适配本机实测环境）

**1. 现代 `crashsdk/src/main/cpp/CMakeLists.txt` 核心模板**：
```cmake
cmake_minimum_required(VERSION 3.22.1)
project(crashsdk_native LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)

add_library(crashsdk SHARED
    # 引擎源码列表（按选定 SPI 实现编入）
    ...)

# Android 15/16 强制 16KB Page Size 对齐 + 极致包体积优化
target_compile_options(crashsdk PRIVATE
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
    -Oz
    -fno-omit-frame-pointer) # 保留 FP 帧指针保障 ARM64 自身异常可回溯

target_link_options(crashsdk PRIVATE
    -Wl,-z,max-page-size=16384
    -Wl,--gc-sections
    -Wl,--build-id=sha1)     # 强制写入 ELF BuildID 供云端精准匹配符号表

find_library(log-lib log)
target_link_libraries(crashsdk PRIVATE ${log-lib} z)
```

**2. 现代 `crashsdk/build.gradle`（AAR 自动打包 `.so` + 符号分离 + Maven 发布）**：
```groovy
plugins {
    id 'com.android.library'
    id 'maven-publish'
}

android {
    namespace 'com.jack.crashsdk'
    compileSdk 36
    ndkVersion '29.0.14206865'

    defaultConfig {
        minSdk 21
        consumerProguardFiles 'consumer-rules.pro'
        ndk {
            // 彻底淘汰已废弃的 armeabi / mips / mips64 / x86
            abiFilters 'arm64-v8a', 'armeabi-v7a', 'x86_64'
        }
        externalNativeBuild {
            cmake {
                arguments '-DANDROID_STL=c++_static', '-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON'
            }
        }
    }

    externalNativeBuild {
        cmake {
            path 'src/main/cpp/CMakeLists.txt'
            version '3.31.6'
        }
    }

    // 彻底废除手工 jniLibs 与 buildJar，AGP 自动编译 strip 进 AAR 并保留 unstripped 符号表
    buildTypes {
        release {
            minifyEnabled false
            ndk { debugSymbolLevel 'FULL' }
        }
    }
}
```

### 5.4 交付形态最终规范：**私有 Maven AAR 依赖为主 + `includeBuild` 源码联调为辅**
- **生产业务接入（AAR 强规范）**：由 CI 使用锁定版本的 NDK r29 编译发布 `com.jack.apm:crashsdk:2.0.0` AAR，并同步自动归档该版本的 `unstripped .so`（含 `BuildID`）与 `mapping.txt`。宿主只需一行 `implementation`，免装 NDK、零手工混淆配置、线上符号表 100% 精准匹配。
- **SDK 开发联调（Composite Build）**：本地联调 C++/Java 时，在宿主 `settings.gradle` 临时添加一行 `includeBuild("../CrashSDK")` 即可无缝切换为源码级单步断点调试，发版前删掉该行即回归 AAR。

---

## 6. 阶段三代码重构实施路线图（待您审阅本文档确认后执行）

1. **Step 1 — 目录重构与死代码大扫除**：移除上述 60+ 冗余文件、静态旧 `jniLibs` 与 `ormlite-library.jar`，将工程扁平化重组为 `:crashsdk` + `:sample`，清理多余 `Android/` 与外部 `Source/` 目录。
2. **Step 2 — 落地五大 SPI 接口契约与微内核门面**：创建 `CrashSdk`、`CrashSdkConfig` 与 `INativeCrashEngine` / `IAnrEngine` / `IOomEngine` / `ILogStoreEngine` / `ICrashUploader`。
3. **Step 3 — 落地四大现代收集引擎与 `mmap` 存储**：
   - Java：预热独立干净转储线程 + 同步落盘 + SafeMode 启动闪退计数；
   - Native：完成 16KB 对齐的 CMake/NDK r29 现代构建与默认 Native 引擎插件实现（支持无缝切换）；
   - ANR：替换每秒 `getAllStackTraces()` 的旧 `StackTraceCollector`，落地 `SIGQUIT` + 主线程 5s 轻量消息历史环 + `ApplicationExitInfo` 对账；
   - OOM：落地 Java/Native/Thread/FD 四类巡检与分组聚合诊断框架；
   - Storage & Upload：落地 `mmap` 环形日志 + 预分配墓碑仓 + P0/P1/P2 分级上传器。
4. **Step 4 — 升级 `:sample` 演示压测页**：提供一键验证 Java Crash、Native Crash、C++ 异常、ANR、OOM 与查看本地落盘墓碑的完整测试界面。
5. **Step 5 — 本机真实 Gradle + NDK r29 编译与 16KB 对齐核查**：运行 `./gradlew :crashsdk:assembleRelease :sample:assembleDebug`，并使用 `llvm-readelf -l` 实测校验产出 `.so` 的 `LOAD` 段满足 `Align = 0x4000 (16KB)`！
