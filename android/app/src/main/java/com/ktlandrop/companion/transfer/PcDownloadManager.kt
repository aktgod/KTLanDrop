package com.ktlandrop.companion.transfer

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import com.ktlandrop.companion.network.CompanionApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.IOException

data class PcDownloadState(
    val isDownloading: Boolean = false,
    val fileName: String = "",
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val statusText: String = "",
    val error: String? = null
)

class PcDownloadManager(
    private val context: Context,
    private val apiClient: CompanionApiClient
) {
    private val _state = MutableStateFlow(PcDownloadState())
    val state: StateFlow<PcDownloadState> = _state.asStateFlow()

    suspend fun downloadToDownloads(
        endpoint: String,
        key: String,
        fileName: String,
        expectedSize: Long,
        isQuickShare: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        val safeName = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "download.bin" }
        _state.value = PcDownloadState(
            isDownloading = true,
            fileName = safeName,
            totalBytes = expectedSize,
            statusText = "正在连接电脑下载..."
        )

        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/KTLanDrop")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val targetUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: return@withContext Result.failure<String>(IOException("无法在 Download/KTLanDrop 创建文件"))
                .also { _state.value = PcDownloadState(error = "无法创建下载文件") }

        try {
            apiClient.executeDownload(endpoint, key, isQuickShare).use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("电脑返回 HTTP ${resp.code}")
                }
                val body = resp.body ?: throw IOException("响应体为空")
                val total = body.contentLength().takeIf { it > 0L } ?: expectedSize

                resolver.openOutputStream(targetUri)?.use { output ->
                    val input = body.byteStream()
                    val buf = ByteArray(128 * 1024)
                    var downloaded = 0L
                    var windowBytes = 0L
                    var windowStart = SystemClock.elapsedRealtime()
                    var lastEmit = windowStart

                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        windowBytes += read

                        val now = SystemClock.elapsedRealtime()
                        if (now - lastEmit >= 300L) {
                            val elapsedMs = (now - windowStart).coerceAtLeast(1L)
                            val speed = (windowBytes * 1000L) / elapsedMs
                            if (elapsedMs >= 2000L) {
                                windowStart = now
                                windowBytes = 0L
                            }
                            lastEmit = now
                            _state.value = PcDownloadState(
                                isDownloading = true,
                                fileName = safeName,
                                downloadedBytes = downloaded,
                                totalBytes = total,
                                speedBytesPerSec = speed,
                                statusText = "正在下载：$safeName"
                            )
                        }
                    }
                    output.flush()
                } ?: throw IOException("无法写入下载文件")
            }

            val doneValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(targetUri, doneValues, null, null)
            _state.value = PcDownloadState(
                isDownloading = false,
                fileName = safeName,
                downloadedBytes = expectedSize,
                totalBytes = expectedSize,
                statusText = "已保存到 Download/KTLanDrop/$safeName"
            )
            Result.success("Download/KTLanDrop/$safeName")
        } catch (e: CancellationException) {
            runCatching { resolver.delete(targetUri, null, null) }
            _state.value = PcDownloadState(statusText = "已取消下载")
            throw e
        } catch (t: Throwable) {
            runCatching { resolver.delete(targetUri, null, null) }
            _state.value = PcDownloadState(error = t.message ?: "下载失败")
            Result.failure(t)
        }
    }
}
