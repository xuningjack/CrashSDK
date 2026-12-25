package com.jack.crashdemo

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.jack.crashsdk.CrashSdk
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * CrashSDK 2.0 全链路压测控制台（全 Kotlin，无重型 UI 依赖）
 */
class MainActivity : Activity() {

    companion object {
        private const val TAG = "CrashDemoUI"
    }

    private lateinit var statusText: TextView
    private lateinit var outputText: TextView
    private val mainHandler = Handler(Looper.getMainLooper())
    private var breadcrumbSeq = 0
    private var selectedReportIndex = 0
    private val crashObserver: (com.jack.crashsdk.model.CrashRecord) -> Unit = {
        mainHandler.post {
            selectedReportIndex = 0
            refreshStatus()
            showLocalReports()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "CrashSDK 2.0 全链路压测台"
        setContentView(buildContentView())
        CrashSdk.addCrashCapturedObserver(crashObserver)
        refreshStatus()
        showLocalReports()
        handleAutoTestIntent()
    }

    override fun onDestroy() {
        CrashSdk.removeCrashCapturedObserver(crashObserver)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun buildContentView(): ScrollView {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#F4F6F9"))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(14)
            setPadding(pad, pad, pad, pad)
        }

        statusText = TextView(this).apply {
            setBackgroundColor(Color.WHITE)
            setTextColor(Color.parseColor("#1E293B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.MONOSPACE
            val p = dp(12)
            setPadding(p, p, p, p)
        }
        root.addView(statusText, matchWrapParams(bottomMargin = dp(12)))

        // 1. 面包屑与 mmap 环形日志区
        root.addView(sectionHeader("1. mmap 环形日志 & 自定义标签"))
        root.addView(actionButton("写入 mmap 面包屑并查看") {
            breadcrumbSeq++
            CrashSdk.logBreadcrumb("I", "UserAction", "点击压测按钮 #$breadcrumbSeq")
            CrashSdk.putTag("last_action", "breadcrumb_$breadcrumbSeq")
            val logs = CrashSdk.readRecentBreadcrumbs()
            setOutput("=== mmap 128KB 环形面包屑日志 ===\n${logs.ifBlank { "(空)" }}")
            refreshStatus()
        })

        // 2. Java / Native / C++ 崩溃区
        root.addView(sectionHeader("2. Java / Native / C++ 崩溃压测（进程将退出并落盘）"))
        root.addView(actionButton("触发 Java/Kotlin 未捕获崩溃", danger = true) {
            CrashSdk.logBreadcrumb("E", "DemoTrigger", "准备触发 Java IllegalStateException")
            throw IllegalStateException("CrashSDK 2.0 Demo Java/Kotlin Crash")
        })
        root.addView(actionButton("触发 Native SIGSEGV (空指针写)", danger = true) {
            CrashSdk.logBreadcrumb("E", "DemoTrigger", "准备触发 Native SIGSEGV")
            CrashSdk.testTriggerNativeSigsegv()
        })
        root.addView(actionButton("触发 Native SIGABRT (abort)", danger = true) {
            CrashSdk.logBreadcrumb("E", "DemoTrigger", "准备触发 Native SIGABRT")
            CrashSdk.testTriggerNativeSigabrt()
        })
        root.addView(actionButton("触发 C++ 未捕获异常 (std::terminate)", danger = true) {
            CrashSdk.logBreadcrumb("E", "DemoTrigger", "准备触发 C++ 未捕获异常")
            CrashSdk.testTriggerCppException()
        })

        // 3. ANR 与主线程消息历史环区
        root.addView(sectionHeader("3. ANR SIGQUIT & 主线程消息历史环"))
        root.addView(actionButton("触发 SIGQUIT 异步诊断抓取（不杀进程）") {
            CrashSdk.logBreadcrumb("W", "DemoTrigger", "主动触发 SIGQUIT 诊断")
            CrashSdk.testTriggerSigQuitAnr()
            mainHandler.postDelayed({
                refreshStatus()
                val history = CrashSdk.dumpRecentAnrHistory()
                setOutput("=== 已触发 SIGQUIT，主线程消息历史环 ===\n$history")
            }, 600L)
        })
        root.addView(actionButton("模拟主线程阻塞 600ms 并查看消息环") {
            Thread.sleep(600L)
            mainHandler.post {
                val history = CrashSdk.dumpRecentAnrHistory()
                setOutput("=== 模拟主线程慢消息后的 LooperHistoryRing ===\n$history")
            }
        })

        // 4. OOM 四维实时巡检区
        root.addView(sectionHeader("4. OOM 四维实时巡检（Java / Native / Thread / FD）"))
        root.addView(actionButton("采集当前 OOM 四维快照") {
            showOomSnapshot("实时快照")
        })
        root.addView(actionButton("模拟临时线程组(24条)后采集 OOM 快照") {
            val latch = CountDownLatch(24)
            val hold = CountDownLatch(1)
            val threads = (1..24).map { idx ->
                Thread({
                    latch.countDown()
                    hold.await(2, TimeUnit.SECONDS)
                }, "DemoWorkerPool-$idx").apply { start() }
            }
            latch.await(1, TimeUnit.SECONDS)
            showOomSnapshot("模拟 24 条 DemoWorkerPool 线程后")
            hold.countDown()
            threads.forEach { runCatching { it.join(100) } }
        })

        // 5. 本地墓碑/报告核查与上传区
        root.addView(sectionHeader("5. 本地落盘墓碑 / 报告管理"))
        root.addView(actionButton("刷新并查看最新本地落盘报告") {
            selectedReportIndex = 0
            refreshStatus()
            showLocalReports()
        })
        root.addView(actionButton("切换查看下一份历史报告") {
            val files = CrashSdk.listPendingReportFiles()
            if (files.isNotEmpty()) {
                selectedReportIndex = (selectedReportIndex + 1) % files.size
            }
            refreshStatus()
            showLocalReports()
        })
        root.addView(actionButton("触发分级上传器测试（空 Endpoint 时本地保留）") {
            CrashSdk.triggerUploadNow { count ->
                mainHandler.post {
                    refreshStatus()
                    setOutput("分级上传完成：成功上传并清理 $count 份报告（未配置真实 Endpoint 时保持本地落盘）。")
                }
            }
        })
        root.addView(actionButton("清空全部本地测试报告") {
            CrashSdk.clearAllLocalReports()
            refreshStatus()
            setOutput("已清空全部本地墓碑与报告文件。")
        })

        // 输出展示面板
        root.addView(sectionHeader("输出与落盘内容预览"))
        outputText = TextView(this).apply {
            setBackgroundColor(Color.parseColor("#0F172A"))
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.MONOSPACE
            val p = dp(12)
            setPadding(p, p, p, p)
            setTextIsSelectable(true)
        }
        root.addView(outputText, matchWrapParams(bottomMargin = dp(24)))

        scroll.addView(root)
        return scroll
    }

    private fun sectionHeader(title: String): TextView = TextView(this).apply {
        text = title
        setTextColor(Color.parseColor("#334155"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        setTypeface(null, Typeface.BOLD)
        setPadding(0, dp(10), 0, dp(4))
    }

    private fun actionButton(label: String, danger: Boolean = false, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundColor(if (danger) Color.parseColor("#DC2626") else Color.parseColor("#2563EB"))
            setOnClickListener { onClick() }
            layoutParams = matchWrapParams(bottomMargin = dp(6))
        }
    }

    private fun refreshStatus() {
        val safe = CrashSdk.getSafeModeState()
        val files = CrashSdk.listPendingReportFiles()
        statusText.text = buildString {
            appendLine("SDK 初始化: ${CrashSdk.isInitialized()} | Native 引擎: ${CrashSdk.getNativeEngineName()}")
            appendLine("SafeMode: count=${safe.consecutiveStartupCrashCount}, level=${safe.level}")
            append("本地待上传/已落盘报告数: ${files.size}")
        }
    }

    private fun showOomSnapshot(titlePrefix: String) {
        val snap = CrashSdk.captureOomSnapshot()
        if (snap == null) {
            setOutput("OOM 引擎未启用")
            return
        }
        val text = buildString {
            appendLine("=== $titlePrefix ===")
            appendLine("Java Heap : ${snap.javaHeapUsedMb}MB / ${snap.javaHeapMaxMb}MB (${"%.1f".format(snap.javaHeapRatio * 100)}%)")
            appendLine("Native PSS: ${snap.nativePssMb}MB | VmSize: ${snap.vmSizeMb}MB")
            appendLine("Threads   : ${snap.threadCount}")
            appendLine("Top Thread Groups: ${snap.topThreadGroups.take(6).joinToString { "${it.first}=${it.second}" }}")
            appendLine("FDs       : ${snap.fdCount} / ${snap.fdLimit}")
            appendLine("Top FD Groups: ${snap.topFdGroups.take(6).joinToString { "${it.first}=${it.second}" }}")
        }
        setOutput(text)
    }

    private fun showLocalReports() {
        val files: List<File> = CrashSdk.listPendingReportFiles()
        if (files.isEmpty()) {
            setOutput("当前本地无落盘异常报告。\n可点击上方按钮触发 SIGQUIT ANR、Java Crash 或 Native Crash 进行验证。")
            return
        }
        val idx = selectedReportIndex.coerceIn(0, files.lastIndex)
        val preview = buildString {
            appendLine("共发现 ${files.size} 份本地落盘报告（当前查看第 [${idx + 1}/${files.size}] 份）：")
            files.forEachIndexed { i, f ->
                val marker = if (i == idx) "👉" else "  "
                appendLine("$marker [$i] ${f.name} (${f.length()} bytes)")
            }
            appendLine()
            val current = files[idx]
            appendLine("----- ${current.name} -----")
            append(current.readText().take(3600))
        }
        setOutput(preview)
    }

    private fun setOutput(text: String) {
        outputText.text = text
        Log.i(TAG, text.take(400))
    }

    /**
     * 供自动化验证使用的 Intent Extra 入口：
     * adb shell am start -n com.jack.crashdemo/.MainActivity --es auto_test <case>
     */
    private fun handleAutoTestIntent() {
        val mode = intent?.getStringExtra("auto_test") ?: return
        Log.i(TAG, "AutoTest triggered: $mode")
        when (mode) {
            "breadcrumb" -> {
                CrashSdk.logBreadcrumb("I", "AutoTest", "auto_test_breadcrumb_ok")
                setOutput(CrashSdk.readRecentBreadcrumbs())
            }
            "oom" -> {
                showOomSnapshot("AutoTest OOM")
            }
            "sigquit" -> {
                CrashSdk.logBreadcrumb("W", "AutoTest", "auto_test_sigquit")
                CrashSdk.testTriggerSigQuitAnr()
                mainHandler.postDelayed({
                    refreshStatus()
                    showLocalReports()
                }, 800L)
            }
            "java_crash" -> {
                mainHandler.postDelayed({
                    CrashSdk.logBreadcrumb("E", "AutoTest", "auto_test_java_crash")
                    throw IllegalStateException("AutoTest Java/Kotlin Crash Verification")
                }, 400L)
            }
            "native_sigsegv" -> {
                mainHandler.postDelayed({
                    CrashSdk.logBreadcrumb("E", "AutoTest", "auto_test_native_sigsegv")
                    CrashSdk.testTriggerNativeSigsegv()
                }, 400L)
            }
            "native_sigabrt" -> {
                mainHandler.postDelayed({
                    CrashSdk.logBreadcrumb("E", "AutoTest", "auto_test_native_sigabrt")
                    CrashSdk.testTriggerNativeSigabrt()
                }, 400L)
            }
            "cpp_exception" -> {
                mainHandler.postDelayed({
                    CrashSdk.logBreadcrumb("E", "AutoTest", "auto_test_cpp_exception")
                    CrashSdk.testTriggerCppException()
                }, 400L)
            }
            "list_reports" -> {
                mainHandler.postDelayed({
                    refreshStatus()
                    showLocalReports()
                }, 600L)
            }
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    private fun matchWrapParams(bottomMargin: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            this.bottomMargin = bottomMargin
        }
}
