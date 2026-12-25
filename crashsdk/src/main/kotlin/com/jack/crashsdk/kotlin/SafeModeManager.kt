package com.jack.crashsdk.kotlin

import com.jack.crashsdk.model.SafeModeLevel
import com.jack.crashsdk.model.SafeModeState
import java.io.File
import java.io.RandomAccessFile
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * 启动连续闪退三级安全自愈控制器（基于 mmap 原子落盘，<5s 未健康存活则累加计数）
 * - 连续 2 次：LEVEL_1_CLEAR_CACHE（建议清理本地动态缓存）
 * - 连续 >=3 次：LEVEL_2_SAFE_MODE（建议熔断高危 AB 实验并拉取热修配置）
 */
internal class SafeModeManager(rootDir: File) {
    private val markerFile = File(rootDir, "startup_safemode.mmap")
    private var buffer: MappedByteBuffer? = null

    init {
        runCatching {
            RandomAccessFile(markerFile, "rw").use { raf ->
                if (raf.length() < 16L) {
                    raf.setLength(16L)
                }
                buffer = raf.channel.map(FileChannel.MapMode.READ_WRITE, 0, 16)
            }
        }
    }

    /**
     * 进程冷启动时调用：若上次启动未标记健康（aliveFlag == 1），说明上次在 5s 内发生启动闪退
     */
    @Synchronized
    fun onProcessStart(): SafeModeState {
        val buf = buffer ?: return SafeModeState(0, SafeModeLevel.NORMAL)
        val lastUnfinished = buf.getInt(0)
        var consecutive = buf.getInt(4).coerceAtLeast(0)

        if (lastUnfinished == 1) {
            consecutive += 1
        } else {
            consecutive = 0
        }

        // 标记本次启动进入“未完成健康期”状态，由内核页缓存保障即使 SIGKILL 也能落盘
        buf.putInt(0, 1)
        buf.putInt(4, consecutive)
        buf.putLong(8, System.currentTimeMillis())

        val level = when {
            consecutive >= 3 -> SafeModeLevel.LEVEL_2_SAFE_MODE
            consecutive == 2 -> SafeModeLevel.LEVEL_1_CLEAR_CACHE
            else -> SafeModeLevel.NORMAL
        }
        return SafeModeState(consecutive, level)
    }

    /**
     * 进程健康存活超过 5 秒后清零连续闪退计数
     */
    @Synchronized
    fun markStartupHealthy() {
        val buf = buffer ?: return
        buf.putInt(0, 0)
        buf.putInt(4, 0)
    }
}
