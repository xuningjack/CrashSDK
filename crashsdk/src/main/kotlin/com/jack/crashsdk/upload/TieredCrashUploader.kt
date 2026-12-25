package com.jack.crashsdk.upload

import android.util.Log
import com.jack.crashsdk.model.CrashSummary
import com.jack.crashsdk.spi.ICrashUploader
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPOutputStream

/**
 * P0 / P1 / P2 分级异步上传器（摒弃濒死进程阻塞网络请求，统一在冷启动闲时 GZip 压缩上报）
 */
class TieredCrashUploader(
    private val endpointUrl: String,
    private val debuggable: Boolean
) : ICrashUploader {

    override val name: String = "TieredCrashUploader(P0/P1/P2-GZip)"

    override fun uploadP0Summary(summary: CrashSummary): Boolean {
        if (endpointUrl.isBlank()) {
            if (debuggable) Log.i("CrashSDK-Upload", "[DryRun P0] ${summary.category} fp=${summary.fingerprint}")
            return false // 本地演示模式保留磁盘文件以便在 Demo 页面查看
        }
        val json = """{"id":"${summary.recordId}","cat":"${summary.category.code}","fp":"${summary.fingerprint}","msg":"${summary.message.replace("\"", "'")}"}"""
        return postGzip("$endpointUrl/summary", json.toByteArray())
    }

    override fun uploadP1Archive(file: File): Boolean {
        if (endpointUrl.isBlank()) {
            if (debuggable) Log.i("CrashSDK-Upload", "[LocalMode P1] kept on disk for inspection: ${file.name} (${file.length()}B)")
            return false
        }
        return runCatching {
            postGzip("$endpointUrl/archive", file.readBytes())
        }.getOrDefault(false)
    }

    override fun uploadP2HprofChunked(hprofFile: File, uploadToken: String): Boolean {
        if (endpointUrl.isBlank() || uploadToken.isBlank()) return false
        return runCatching {
            postGzip("$endpointUrl/hprof?token=$uploadToken", hprofFile.readBytes())
        }.getOrDefault(false)
    }

    private fun postGzip(urlStr: String, raw: ByteArray): Boolean {
        val compressed = ByteArrayOutputStream().use { bos ->
            GZIPOutputStream(bos).use { it.write(raw) }
            bos.toByteArray()
        }
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5000
            readTimeout = 8000
            doOutput = true
            setRequestProperty("Content-Encoding", "gzip")
            setRequestProperty("Content-Type", "application/octet-stream")
        }
        return try {
            conn.outputStream.use { it.write(compressed) }
            conn.responseCode in 200..299
        } catch (_: Throwable) {
            false
        } finally {
            conn.disconnect()
        }
    }
}
