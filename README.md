# CrashSDK 2.0

English | [简体中文](./README.zh-CN.md) | [Architecture Specification](./crashsdk.md) | [Workspace CodeMap](../CODEMAP.md)

> **Industrial-grade, zero-dependency, 100% Kotlin + C++17 Android Stability & Crash Monitoring SDK** — engineered with a pluggable SPI microkernel, **16KB ELF page alignment** (Android 15+ ready), `mmap` ring-buffer breadcrumbs, `SIGQUIT` + `ApplicationExitInfo` ANR capture, and 4-dimensional OOM diagnostics.

| Property | Specification |
| :--- | :--- |
| **Artifact Coordinates** | `com.jack.apm:crashsdk:2.0.0` (`:crashsdk` Android Library AAR) |
| **Demo Host Module** | `:app` (`com.jack.crashdemo`) |
| **Language Stack** | **100% Kotlin** (`0` `.java` files) + **C++17** (JNI & Async-Signal-Safe core) |
| **Android SDK** | `minSdk = 24` (Android 7.0) · `targetSdk / compileSdk = 36` |
| **Native Toolchain** | Gradle `9.1.0` · AGP `9.0.1` · NDK `29.0.14206865` · CMake `3.31.6` |
| **ABIs & ELF Alignment** | `arm64-v8a`, `armeabi-v7a`, `x86_64` — **All `LOAD` segments `0x4000` (16KB) aligned** |
| **Third-Party Runtime Deps** | **Zero** (no OrmLite, no Gson, no legacy static `.so` blobs) |

---

## 1. Architectural Highlights

CrashSDK 2.0 replaces the legacy 2017 KSCrash + OrmLite SQLite implementation with modern practices inspired by **Google (Crashpad / `ApplicationExitInfo`)**, **WeChat (Matrix `SIGQUIT` / `Xlog mmap`)**, and **ByteDance / Meta (Async-Signal-Safe Tombstone & KOOM-style resource attribution)**:

1. **Microkernel + 6 Pluggable SPIs**: Top-level [`CrashSdk`](./crashsdk/src/main/kotlin/com/jack/crashsdk/CrashSdk.kt) coordinates decoupled engines (`IJavaCrashEngine`, `INativeCrashEngine`, `IAnrEngine`, `IOomEngine`, `ILogStoreEngine`, `ICrashUploader`), allowing one-line replacement with custom or external engines (e.g., `XCrashNativeEngineAdapter`, `CrashpadNativeEngineAdapter`).
2. **Isolated-Thread Java/Kotlin Crash Capture & SafeMode**:
   - Pre-warms a dedicated `CrashSdk-JavaDumper` thread with clean stack headroom so `StackOverflowError` or `OutOfMemoryError` on the crashing thread never causes secondary dump failure.
   - Synchronous persistence (`CountDownLatch` up to 3000ms) before chaining to the previous `UncaughtExceptionHandler`.
   - **16-byte `mmap` Startup SafeMode** (`startup_safemode.mmap`): atomically tracks consecutive `<5s` cold-start crashes (`LEVEL_1_CLEAR_CACHE` at 2 crashes, `LEVEL_2_SAFE_MODE` at >=3 crashes) and resets automatically once the app stays alive for 5 seconds.
3. **16KB-Aligned Native & C++ Exception Engine**:
   - Dedicated 64KB alternate signal stack (`sigaltstack`) per thread to survive native stack overflow.
   - Intercepts `SIGSEGV`, `SIGBUS`, `SIGABRT`, `SIGFPE`, `SIGILL`, `SIGTRAP` plus `std::set_terminate` for uncaught C++ exceptions, then chains back to previous handlers.
   - Strictly **Async-Signal-Safe** tombstone writer using raw POSIX `open` / `write` + `_Unwind_Backtrace` / `dladdr` (zero heap `malloc` inside signal context).
4. **Zero-STW Low-Overhead ANR Engine**:
   - Eliminates legacy `Thread.getAllStackTraces()` 1-second polling (which triggered global ART `SuspendAll` pauses).
   - Combines **Native `SIGQUIT(3)` interception** (waking an async JNI worker via pre-allocated `pipe` and forwarding via `tgkill` to ART `Signal Catcher`), **`LooperHistoryRing`** (5-second main-thread message wall-time vs. CPU-time ring buffer, sampling main-thread stack only on `>=300ms` slow dispatches), and **Android 11+ `ApplicationExitInfo`** reconciliation (`REASON_ANR`, `REASON_LOW_MEMORY`, `REASON_CRASH_NATIVE`).
5. **4-Dimensional OOM Attribution**:
   - Background 15s lightweight patrol + instant on-OOM attribution across **Java Heap**, **Native PSS / VmSize**, **Thread Count** (grouped by normalized thread-name prefix), and **File Descriptors** (`/proc/self/fd` `Os.readlink` grouped by target type).
6. **Zero-Loss `mmap` Breadcrumbs & Tiered Upload**:
   - `128KB` `MAP_SHARED` ring buffer (`breadcrumbs.mmap`) survives sudden `SIGSEGV` / `SIGKILL` / LMK without `flush()` data loss, paired with 3 pre-allocated `64KB` emergency slots (`reserved/slot_*.tmp`) for disk-full / FD-exhaustion resilience and a `50MB / 7-day` quota.
   - `P0` (`<4KB` instant summary), `P1` (GZip report archive), and `P2` (Wi-Fi chunked Hprof token upload).

---

## 2. System Architecture

```mermaid
flowchart TB
    subgraph HOST["Host App (:app / Production Client)"]
        APP["CrashSdk.init(CrashSdkConfig) · logBreadcrumb · putTag · setUserId"]
    end

    subgraph KERNEL["CrashSDK 2.0 Microkernel (com.jack.crashsdk)"]
        FACADE["CrashSdk Facade + Activity Lifecycle Tracker + SHA-256 Fingerprinting"]
        SAFE["SafeModeManager (16B startup_safemode.mmap · <5s Crash Guard)"]
        SPI["6 Pluggable SPIs: Java | Native | ANR | OOM | LogStore | Uploader"]
    end

    subgraph ENGINES["Default Built-in Engines"]
        JAVA["IsolatedThreadJavaEngine\nPre-warmed Dumper + 3s Sync Latch"]
        NAT["SignalNativeCrashEngine (libcrashsdk.so)\n64KB sigaltstack + Async-Signal-Safe Write\n(Pluggable: XCrash / Crashpad Adapters)"]
        ANR["SigQuitAnrEngine\nSIGQUIT Pipe + LooperHistoryRing + ExitInfoReconciler"]
        OOM["CompositeOomEngine\nJava Heap + Native PSS + Thread Prefix + /proc/self/fd"]
    end

    subgraph STORAGE_UPLOAD["Zero-Loss Local Storage & Tiered Upload"]
        STORE["MmapTombstoneStore\n128KB breadcrumbs.mmap + Pre-allocated Slots + 50MB/7d Quota"]
        UP["TieredCrashUploader\nP0 Summary | P1 GZip Archive | P2 Wi-Fi Chunked Hprof"]
    end

    APP --> FACADE
    FACADE --> SAFE & SPI
    SPI --> JAVA & NAT & ANR & OOM
    JAVA & NAT & ANR & OOM --> STORE --> UP
```

---

## 3. Project Structure

```text
CrashSDK/
├── build.gradle.kts                     # Root build config (AGP 9.0.1)
├── settings.gradle.kts                  # Flat multi-module setup: include(":crashsdk", ":app")
├── gradle.properties                    # JVM & AndroidX build properties
├── crashsdk.md                          # Complete architecture & refactoring specification
├── README.md                            # English documentation (this file)
├── README.zh-CN.md                      # Simplified Chinese documentation
├── crashsdk/                            # Core SDK Library module (outputs crashsdk-release.aar)
│   ├── build.gradle.kts                 # NDK r29, CMake 3.31.6, Maven publication (com.jack.apm:crashsdk:2.0.0)
│   ├── consumer-rules.pro               # Consumer R8/ProGuard keep rules for public API & JNI bridge
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── cpp/                         # C++17 Native Core (16KB page-aligned libcrashsdk.so)
│       │   ├── CMakeLists.txt           # -Wl,-z,max-page-size=16384, --build-id=sha1, -fexceptions
│       │   ├── crashsdk_jni.cpp         # JNI exports (Java_com_jack_crashsdk_internal_NativeBridge_*)
│       │   ├── mmap_ring_log.h/.cpp     # 128KB MAP_SHARED ring buffer breadcrumb engine
│       │   ├── native_crash_engine.h/.cpp # sigaltstack + POSIX signals + std::set_terminate + unwind
│       │   └── sigquit_anr_monitor.h/.cpp # SIGQUIT(3) handler + pipe notification + tgkill forwarding
│       └── kotlin/com/jack/crashsdk/
│           ├── CrashSdk.kt              # Microkernel singleton entry point
│           ├── CrashSdkConfig.kt        # Builder configuration & SPI injection
│           ├── model/CrashModels.kt     # 14 CrashCategories, CrashSummary, CrashRecord, OomSnapshot
│           ├── spi/CrashEngines.kt      # 6 SPI contracts & CrashEventSink
│           ├── internal/NativeBridge.kt # Internal JNI bridge loader
│           ├── kotlin/                  # JVM/Kotlin crash & startup self-healing
│           │   ├── IsolatedThreadJavaEngine.kt
│           │   └── SafeModeManager.kt
│           ├── nativecrash/             # Default signal engine & external SPI adapters
│           │   ├── SignalNativeCrashEngine.kt
│           │   └── PluggableNativeAdapters.kt
│           ├── anr/                     # SIGQUIT + main-thread Looper ring + Android 11+ ExitInfo
│           │   ├── SigQuitAnrEngine.kt
│           │   ├── LooperHistoryRing.kt
│           │   └── ExitInfoReconciler.kt
│           ├── oom/
│           │   └── CompositeOomEngine.kt
│           ├── store/
│           │   └── MmapTombstoneStore.kt
│           └── upload/
│               └── TieredCrashUploader.kt
└── app/                                 # 100% Kotlin Benchmark & Verification Host (com.jack.crashdemo)
    ├── build.gradle.kts
    └── src/main/
        ├── AndroidManifest.xml          # Enables android:gwpAsanMode="always"
        └── kotlin/com/jack/crashdemo/
            ├── CrashDemoApp.kt          # Reference SDK initialization
            └── MainActivity.kt          # Interactive & automated Intent test console
```

---

## 4. Quick Start & API Guide

### 4.1 Dependency Integration

**Option A — Standard Maven AAR (Recommended for Production Apps):**

```kotlin
dependencies {
    implementation("com.jack.apm:crashsdk:2.0.0")
}
```

**Option B — Local Submodule Source Dependency:**

```kotlin
dependencies {
    implementation(project(":crashsdk"))
}
```

### 4.2 Initialize in `Application.onCreate()`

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
            .channel("google_play")
            .uploadEndpoint("https://apm.example.com/api/v2/crash/upload")
            .debuggable(false)
            .enableJavaCrash(true)
            .enableNativeCrash(true)
            .enableAnrMonitor(true)
            .enableOomMonitor(true)
            .onSafeModeTriggered { state ->
                when (state.level) {
                    SafeModeLevel.LEVEL_1_CLEAR_CACHE -> {
                        // 2 consecutive <5s startup crashes: clear dynamic cache
                    }
                    SafeModeLevel.LEVEL_2_SAFE_MODE -> {
                        // >=3 consecutive <5s startup crashes: disable risky feature flags / fetch hotfix
                    }
                    SafeModeLevel.NORMAL -> Unit
                }
            }
            .onCrashCaptured { record ->
                Log.i("APM", "Captured ${record.summary.category} fp=${record.summary.fingerprint}")
            }
            .build()

        CrashSdk.init(config)
        CrashSdk.setUserId("uid_10086")
        CrashSdk.putTag("ab_group", "checkout_v3")
    }
}
```

### 4.3 Runtime Breadcrumbs & On-Demand Diagnostics

```kotlin
// Zero-copy append into 128KB mmap ring buffer (survives process kill)
CrashSdk.logBreadcrumb("I", "Payment", "Order submitted: id=99201")

// Read latest persisted breadcrumbs
val recentLogs: String = CrashSdk.readRecentBreadcrumbs()

// Capture real-time 4D OOM resource snapshot (Java Heap / Native PSS / Threads / FDs)
val oomSnapshot = CrashSdk.captureOomSnapshot()

// Dump main-thread 5s Looper scheduling & slow-dispatch history
val looperHistory: String = CrashSdk.dumpRecentAnrHistory()

// Manually flush pending reports via configured ICrashUploader
CrashSdk.triggerUploadNow { uploadedCount ->
    Log.i("APM", "Uploaded $uploadedCount archived reports")
}
```

### 4.4 Swapping Underlying Engines via SPI

Every subsystem is replaceable without touching business call sites:

```kotlin
import com.jack.crashsdk.nativecrash.CrashpadNativeEngineAdapter
import com.jack.crashsdk.nativecrash.XCrashNativeEngineAdapter

val config = CrashSdkConfig.Builder(this)
    // Switch Native engine to xCrash or Google Crashpad adapter in one line:
    .nativeEngine(XCrashNativeEngineAdapter())
    // Or: .nativeEngine(CrashpadNativeEngineAdapter("https://minidump.example.com/upload"))
    // Custom uploader / log store / ANR / OOM engine can also be injected:
    // .uploader(MyProtobufCrashUploader())
    .build()
```

---

## 5. Local Storage Layout & Taxonomy

All files are isolated under `<Context.filesDir>/crashsdk_v2/`:

```text
files/crashsdk_v2/
├── breadcrumbs.mmap             # 131,096 bytes (24B magic/header + 128KB circular UTF-8 log ring)
├── startup_safemode.mmap        # 16 bytes (magic + consecutive <5s startup crash counter + last ts)
├── last_reconciled_exit_ts.txt  # Watermark timestamp avoiding duplicate ApplicationExitInfo reports
├── reserved/
│   └── slot_0..2.tmp            # 3 x 64KB pre-allocated fallback slots for disk-full emergencies
├── tombstones/                  # Raw Async-Signal-Safe native tombstones (auto-archived on next idle)
└── records/                     # Structured reports (<timestamp>_<CATEGORY>.log, 50MB / 7-day quota)
```

**Unified `CrashCategory` Taxonomy (14 Categories):**
- **JVM / Kotlin**: `JAVA_CRASH`, `OS_SYSTEM_NOISE` (auto-downgrades system server death noise such as `DeadSystemException`)
- **OOM & Resource Exhaustion**: `JAVA_OOM_HEAP`, `JAVA_OOM_THREAD`, `JAVA_OOM_FD`, `NATIVE_OOM`, `EXIT_LMK`
- **Native / C++**: `NATIVE_SIGNAL`, `CPP_EXCEPTION`
- **ANR Root-Cause Buckets**: `ANR_INPUT_OR_MAIN` (`ANR_MAIN`), `ANR_LOCK`, `ANR_BINDER`, `ANR_IO_FSYNC`, `ANR_CPU_STARVATION`

---

## 6. Build, 16KB Verification & End-to-End Testing

### 6.1 Build Release AAR & Debug Demo APK

```bash
./gradlew :crashsdk:assembleRelease :app:assembleDebug
```

- Release AAR output: `crashsdk/build/outputs/aar/crashsdk-release.aar` (~451 KB)
- Demo APK output: `app/build/outputs/apk/debug/app-debug.apk`

### 6.2 Verify 16KB ELF Page Alignment (Android 15+ Compliance)

```bash
unzip -qo crashsdk/build/outputs/aar/crashsdk-release.aar -d /tmp/aar_check
$ANDROID_HOME/ndk/29.0.14206865/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-readelf -l \
  /tmp/aar_check/jni/arm64-v8a/libcrashsdk.so | grep LOAD
```

Verified output (`Align = 0x4000` across all `LOAD` segments on `arm64-v8a`, `x86_64`, and `armeabi-v7a`):

```text
  LOAD  0x000000 0x0000000000000000 0x0000000000000000 0x05a4e0 0x05a4e0 R E 0x4000
  LOAD  0x05a4e0 0x000000000005e4e0 0x000000000005e4e0 0x004b00 0x004b20 RW  0x4000
  LOAD  0x05efe0 0x0000000000066fe0 0x0000000000066fe0 0x000208 0x0015b0 RW  0x4000
```

### 6.3 Interactive & Automated Emulator Verification (`:app`)

Install the benchmark host app on a connected device or emulator:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.jack.crashdemo/.MainActivity
```

Besides interactive UI buttons, `MainActivity` supports headless automated testing via `--es auto_test <mode>`:

| Test Scenario | ADB Command |
| :--- | :--- |
| **Write & read `mmap` breadcrumbs** | `adb shell am start -S -n com.jack.crashdemo/.MainActivity --es auto_test breadcrumb` |
| **Capture 4D OOM snapshot** | `adb shell am start -S -n com.jack.crashdemo/.MainActivity --es auto_test oom` |
| **Trigger `SIGQUIT` ANR capture** | `adb shell am start -S -n com.jack.crashdemo/.MainActivity --es auto_test sigquit` |
| **Trigger Java/Kotlin crash** | `adb shell am start -S -n com.jack.crashdemo/.MainActivity --es auto_test java_crash` |
| **Trigger Native `SIGSEGV` tombstone** | `adb shell am start -S -n com.jack.crashdemo/.MainActivity --es auto_test native_sigsegv` |
| **Trigger C++ `std::terminate`** | `adb shell am start -S -n com.jack.crashdemo/.MainActivity --es auto_test cpp_exception` |
| **Inspect persisted reports** | `adb shell "run-as com.jack.crashdemo ls -la files/crashsdk_v2/records"` |

---

## 7. Evolution from Legacy 1.x to 2.0

| Dimension | Legacy 1.x (`2017 KSCrash Port`) | CrashSDK 2.0 (Current) |
| :--- | :--- | :--- |
| **Codebase & Package** | Java + Apple/ObjC dead files (`com.wanmei.*`) | **100% Kotlin + C++17** (`com.jack.crashsdk`) |
| **Native Packaging** | Prebuilt 4KB static `jniLibs/*.so` + `makeJar` | **NDK r29 + CMake 3.31.6** source build, **`0x4000` (16KB) aligned AAR** |
| **Java Crash Persistence** | Async `OrmLite` SQLite `new Thread().start()` (high loss risk) | Pre-warmed `CrashSdk-JavaDumper` + **3s synchronous file commit** |
| **ANR Detection** | 1s `Thread.getAllStackTraces()` polling (global STW pauses) | **`SIGQUIT(3)` pipe + 5s `LooperHistoryRing` + `ApplicationExitInfo`** |
| **OOM Diagnostics** | Generic `OutOfMemoryError` stack only | **4D Attribution** (Java Heap / Native PSS / Thread Groups / FD Targets) |
| **Breadcrumb Storage** | Heap memory / SQLite (`ormlite-library.jar`) | **128KB `mmap(MAP_SHARED)` zero-loss ring buffer** + pre-allocated slots |
