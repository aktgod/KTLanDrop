package com.ktlandrop.companion.transfer

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import com.ktlandrop.companion.data.db.TaskStatus
import com.ktlandrop.companion.data.db.TransferTaskDao
import com.ktlandrop.companion.data.db.TransferTaskEntity
import com.ktlandrop.companion.network.CompanionApiClient
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.security.MessageDigest

class PcDownloadManager(context: Context, private val api: CompanionApiClient, private val dao: TransferTaskDao) {
    private val resolver = context.contentResolver
    @Volatile private var activeCall: okhttp3.Call? = null

    fun interrupt() {
        activeCall?.cancel()
    }

    private fun pending(uri: Uri): Boolean? =
        resolver.query(uri, arrayOf(MediaStore.Downloads.IS_PENDING), null, null, null)?.use {
            if (it.moveToFirst()) it.getInt(0) != 0 else null
        }

    fun discard(task: TransferTaskEntity) {
        if (task.contentUri.isBlank() || task.status == TaskStatus.COMPLETED) return
        val uri = Uri.parse(task.contentUri)
        if (pending(uri) == true) resolver.delete(uri, null, null)
    }

    private suspend fun createTarget(task: TransferTaskEntity): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, task.fileName)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/KTLanDrop")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("无法创建下载文件")
        try {
            dao.attachDownload(task.id, uri.toString())
        } catch (e: Throwable) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    private suspend fun prefix(uri: Uri, length: Long): String {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(128 * 1024)
        val input = resolver.openInputStream(uri) ?: throw IOException("无法读取已下载部分")
        input.use {
            var left = length
            while (left > 0) {
                currentCoroutineContext().ensureActive()
                val n = it.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                if (n <= 0) throw IOException("本地文件不完整")
                hash.update(buffer, 0, n)
                left -= n
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun download(task: TransferTaskEntity, endpoint: String, progress: (Long, Long) -> Unit) {
        try {
            transfer(task, endpoint, progress)
        } finally {
            activeCall = null
        }
    }

    private suspend fun transfer(task: TransferTaskEntity, endpoint: String, progress: (Long, Long) -> Unit) {
        val key = requireNotNull(task.downloadKey)
        dao.updateStatus(task.id, TaskStatus.DOWNLOADING)
        val old = task.contentUri.takeIf { it.isNotBlank() }?.let(Uri::parse)
        val existing = old?.let { pending(it) }
        // Publication can precede the Room completion transaction by a process restart.
        val uri = if (existing != null) requireNotNull(old) else createTarget(task)
        if (existing != false) {
            val descriptor = resolver.openFileDescriptor(uri, "rw") ?: throw IOException("无法打开下载文件")
            descriptor.use {
                val fd = it.fileDescriptor
                var offset = if (existing == true) minOf(task.receivedBytes, Os.fstat(fd).st_size) else 0L
                // Revalidate even the last block if interrupted just before publishing.
                if (offset >= task.size) offset = (task.size - 1).coerceAtLeast(0)
                if (offset > 0) progress(offset, 0)
                val digest = if (offset > 0) prefix(uri, offset) else null
                suspend fun fetch(start: Long, hash: String?): okhttp3.Response {
                    val call = api.downloadCall(endpoint, key, task.quickShare, start, hash)
                    activeCall = call
                    currentCoroutineContext().ensureActive()
                    return call.execute()
                }
                var response = fetch(offset, digest)
                if (response.code == 206 && response.header("X-KT-Prefix-SHA256") != digest) {
                    // Older PCs support ranges but cannot verify the partial file.
                    response.close()
                    offset = 0
                    response = fetch(0, null)
                }
                response.use { resp ->
                    currentCoroutineContext().ensureActive()
                    when (resp.code) {
                        200 -> offset = 0
                        206 -> if (offset <= 0 || resp.header("Content-Range") !=
                            "bytes $offset-${task.size - 1}/${task.size}") throw IOException("续传范围不匹配")
                        else -> throw IOException("下载失败 HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IOException("下载响应为空")
                    if (body.contentLength() != task.size - offset) throw IOException("文件大小已变，请刷新后重新加入")
                    Os.ftruncate(fd, offset)
                    Os.lseek(fd, offset, OsConstants.SEEK_SET)
                    dao.updateProgress(task.id, offset)
                    val input = body.byteStream()
                    val buf = ByteArray(128 * 1024)
                    var last = SystemClock.elapsedRealtime()
                    var saved = offset
                    while (offset < task.size) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n <= 0 || n > task.size - offset) throw IOException("下载长度异常")
                        var written = 0
                        while (written < n) {
                            val count = Os.write(fd, buf, written, n - written)
                            if (count <= 0) throw IOException("无法写入下载文件")
                            written += count
                        }
                        offset += n
                        val now = SystemClock.elapsedRealtime()
                        if (now - last >= 750 || offset == task.size) {
                            Os.fsync(fd)
                            dao.updateProgress(task.id, offset)
                            progress(offset, (offset - saved) * 1000 / (now - last).coerceAtLeast(1))
                            saved = offset
                            last = now
                        }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            val publish = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            if (resolver.update(uri, publish, null, null) != 1) throw IOException("无法发布下载文件")
        }
        val name = resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: task.fileName
        dao.markFinished(task.id, TaskStatus.COMPLETED, "Download/KTLanDrop/$name")
    }
}
