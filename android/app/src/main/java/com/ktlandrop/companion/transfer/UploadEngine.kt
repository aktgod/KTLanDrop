package com.ktlandrop.companion.transfer

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.SystemClock
import com.ktlandrop.companion.data.SettingsRepository
import com.ktlandrop.companion.data.db.CompanionDatabase
import com.ktlandrop.companion.data.db.MediaCategory
import com.ktlandrop.companion.data.db.SyncedMediaEntity
import com.ktlandrop.companion.data.db.TaskStatus
import com.ktlandrop.companion.data.db.TransferTaskEntity
import com.ktlandrop.companion.network.ChunkResult
import com.ktlandrop.companion.network.CompanionApiClient
import com.ktlandrop.companion.network.CompanionApiException
import com.ktlandrop.companion.network.CompanionInfo
import com.ktlandrop.companion.network.InitUploadResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.security.MessageDigest

data class TransferRuntimeState(
    val isRunning: Boolean = false,
    val activeEndpointLabel: String = "",
    val currentFileName: String = "",
    val currentReceivedBytes: Long = 0L,
    val currentTotalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val statusText: String = "空闲",
    val lastError: String? = null
)

class UploadEngine(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val database: CompanionDatabase,
    private val apiClient: CompanionApiClient
) {
    val downloads = PcDownloadManager(context, apiClient, database.transferTaskDao())
    private val _state = MutableStateFlow(TransferRuntimeState())
    val state: StateFlow<TransferRuntimeState> = _state.asStateFlow()

    @Volatile
    private var cancelRequested = false

    fun isPauseRequested(): Boolean = cancelRequested

    fun requestPause() {
        cancelRequested = true
        downloads.interrupt()
    }

    suspend fun runQueue(onProgressNotification: (title: String, text: String, progress: Int, max: Int) -> Unit) =
        withContext(Dispatchers.IO) {
            cancelRequested = false
            val taskDao = database.transferTaskDao()

            _state.value = TransferRuntimeState(isRunning = true, statusText = "正在连接电脑...")
            onProgressNotification("KTLanDrop 传输", "正在连接电脑...", 0, 0)

            var activeInfo: CompanionInfo
            try {
                val settings = settingsRepository.current()
                if (settings.wifiOnly && !isWifiConnected()) {
                    throw IOException("当前已开启「仅 Wi-Fi 同步」，请连接 Wi-Fi 后继续")
                }
                activeInfo = apiClient.resolveEndpoint(settings)
                settingsRepository.updateLastPcInfo(
                    pcId = activeInfo.pcId,
                    pcName = activeInfo.pcName,
                    libraryId = activeInfo.libraryId,
                    receiveRootName = activeInfo.receiveRootName
                )
            } catch (t: Throwable) {
                _state.value = TransferRuntimeState(
                    isRunning = false,
                    statusText = "连接失败",
                    lastError = t.message ?: "无法连接电脑"
                )
                return@withContext
            }

            var haltedWithError = false
            var failedCount = 0
            try {
                while (!cancelRequested) {
                    currentCoroutineContext().ensureActive()
                    val task = taskDao.nextPending() ?: break
                    val endpointLabel = if (activeInfo.isTailscale) {
                        "Tailscale · ${activeInfo.pcName}"
                    } else {
                        "局域网 · ${activeInfo.pcName}"
                    }

                    val boundPc = task.targetPcId
                    val boundLib = task.targetLibraryId
                    if ((!boundPc.isNullOrBlank() && boundPc != activeInfo.pcId) ||
                        (!boundLib.isNullOrBlank() && boundLib != activeInfo.libraryId)
                    ) {
                        taskDao.pauseAllActive()
                        haltedWithError = true
                        _state.value = TransferRuntimeState(
                            isRunning = false,
                            activeEndpointLabel = endpointLabel,
                            statusText = "目标电脑或接收目录已变更，已暂停队列",
                            lastError = "检测到队列任务绑定的目标与当前电脑/接收目录不一致，请确认后再重新扫描或继续"
                        )
                        return@withContext
                    }

                    try {
                        if (task.downloadKey != null) {
                            fun update(bytes: Long, speed: Long) {
                                val text = if (bytes > 0 && speed == 0L) "校验续传位置：${task.fileName}" else "下载中：${task.fileName}"
                                _state.value = TransferRuntimeState(true, endpointLabel, task.fileName, bytes, task.size, speed, text)
                                onProgressNotification("KTLanDrop 下载", text,
                                    (bytes.toDouble() * 100 / task.size.coerceAtLeast(1)).toInt(), 100)
                            }
                            update(task.receivedBytes, 0)
                            downloads.download(task, activeInfo.endpoint, ::update)
                            continue
                        }
                        if (!activeInfo.receiveConfigured || activeInfo.libraryId.isBlank()) {
                            throw IOException("电脑端未配置接收目录")
                        }
                        activeInfo = processSingleTask(
                            task = task,
                            initialInfo = activeInfo,
                            endpointLabel = endpointLabel,
                            onProgressNotification = onProgressNotification
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: CompanionApiException) {
                        if (e.errorCode == "library_mismatch") {
                            taskDao.pauseAllActive()
                            haltedWithError = true
                            _state.value = TransferRuntimeState(
                                isRunning = false,
                                activeEndpointLabel = endpointLabel,
                                statusText = "电脑接收目录已变更，已暂停同步",
                                lastError = "检测到电脑切换了接收目录，请重新测试连接后再继续"
                            )
                            return@withContext
                        }
                        if (e.errorCode == "sha256_mismatch") {
                            taskDao.resetAfterCorruption(task.id, "校验失败（文件可能已改动），请重试")
                        } else {
                            taskDao.updateStatus(task.id, TaskStatus.FAILED, "${e.errorCode}: ${e.message}")
                        }
                        failedCount++
                    } catch (t: Throwable) {
                        if (cancelRequested) {
                            withContext(NonCancellable) {
                                taskDao.updateStatus(task.id, TaskStatus.PAUSED, null)
                            }
                            break
                        }
                        taskDao.updateStatus(task.id, TaskStatus.FAILED, t.message ?: "传输失败")
                        failedCount++
                    }
                }
            } catch (e: CancellationException) {
                haltedWithError = true
                _state.value = TransferRuntimeState(statusText = if (cancelRequested) "已暂停" else "等待恢复")
                throw e
            } finally {
                if (cancelRequested) {
                    withContext(NonCancellable) {
                        taskDao.pauseAllActive()
                    }
                }
                if (!haltedWithError) {
                    val finalText = when {
                        cancelRequested -> "已暂停"
                        failedCount > 0 -> "本轮结束（$failedCount 项失败，可在队列重试）"
                        else -> "传输队列已完成"
                    }
                    _state.value = _state.value.copy(
                        isRunning = false,
                        currentFileName = "",
                        speedBytesPerSec = 0L,
                        statusText = finalText
                    )
                }
            }
        }

    private suspend fun processSingleTask(
        task: TransferTaskEntity,
        initialInfo: CompanionInfo,
        endpointLabel: String,
        onProgressNotification: (title: String, text: String, progress: Int, max: Int) -> Unit
    ): CompanionInfo {
        val taskDao = database.transferTaskDao()
        val syncedDao = database.syncedMediaDao()
        var info = initialInfo
        val uri = Uri.parse(task.contentUri)

        val sha256 = task.sha256?.takeIf { it.length == 64 } ?: run {
            taskDao.updateStatus(task.id, TaskStatus.HASHING)
            _state.value = TransferRuntimeState(
                isRunning = true,
                activeEndpointLabel = endpointLabel,
                currentFileName = task.fileName,
                currentReceivedBytes = 0L,
                currentTotalBytes = task.size,
                speedBytesPerSec = 0L,
                statusText = "正在校验指纹：${task.fileName}"
            )
            onProgressNotification("校验指纹", task.fileName, 0, 0)
            computeSha256(uri).also { hash ->
                taskDao.updateHash(task.id, hash, TaskStatus.UPLOADING)
            }
        }

        var uploadId: String? = null
        var receivedBytes = 0L
        var chunkSize = info.chunkSizeBytes.coerceIn(256 * 1024, 4 * 1024 * 1024)

        if (!task.uploadId.isNullOrBlank()) {
            try {
                val (updatedInfo, status) = withFailover(info) { curInfo ->
                    apiClient.getUploadStatus(curInfo.endpoint, task.uploadId)
                }
                info = updatedInfo
                verifyLibraryMatch(status.libraryId, info.libraryId)
                uploadId = status.uploadId
                receivedBytes = status.receivedBytes.coerceIn(0L, task.size)
                chunkSize = status.chunkSizeBytes.coerceIn(256 * 1024, 4 * 1024 * 1024)
            } catch (e: CompanionApiException) {
                if (e.errorCode != "upload_not_found") throw e
            }
        }

        if (uploadId == null) {
            val (updatedInfo, initRes) = withFailover(info) { curInfo ->
                apiClient.initUpload(
                    endpoint = curInfo.endpoint,
                    fileName = task.fileName,
                    category = task.category,
                    size = task.size,
                    sha256 = sha256,
                    takenAtMs = task.takenAtMs,
                    clientKey = task.mediaKey
                )
            }
            info = updatedInfo
            when (initRes) {
                is InitUploadResult.Duplicate -> {
                    verifyLibraryMatch(initRes.libraryId, info.libraryId)
                    taskDao.markFinished(task.id, TaskStatus.DUPLICATE, initRes.relativePath)
                    recordSyncedIfMedia(syncedDao, info, task, sha256, initRes.relativePath)
                    cleanupSharedCacheIfNeeded(task)
                    return info
                }
                is InitUploadResult.Uploading -> {
                    verifyLibraryMatch(initRes.libraryId, info.libraryId)
                    uploadId = initRes.uploadId
                    receivedBytes = initRes.receivedBytes.coerceIn(0L, task.size)
                    chunkSize = initRes.chunkSizeBytes.coerceIn(256 * 1024, 4 * 1024 * 1024)
                    taskDao.updateUploadSession(
                        id = task.id,
                        uploadId = uploadId,
                        pcId = info.pcId,
                        libraryId = info.libraryId,
                        receivedBytes = receivedBytes,
                        status = TaskStatus.UPLOADING
                    )
                }
            }
        }

        val buffer = ByteArray(chunkSize)
        var offset = receivedBytes
        var windowBytes = 0L
        var windowStart = SystemClock.elapsedRealtime()
        var lastUiEmit = windowStart
        var currentSpeed = 0L

        while (offset < task.size) {
            if (cancelRequested) {
                taskDao.updateStatus(task.id, TaskStatus.PAUSED)
                return info
            }
            currentCoroutineContext().ensureActive()

            val toRead = minOf(chunkSize.toLong(), task.size - offset).toInt()
            val bytesRead = readChunkAt(uri, offset, buffer, toRead)
            if (bytesRead <= 0) {
                throw IOException("读取本地文件失败（文件可能已被删除）")
            }

            var liveSentInChunk = 0L
            val chunkBaseOffset = offset
            val (updatedInfo, chunkRes) = withFailover(info) { curInfo ->
                liveSentInChunk = 0L
                apiClient.uploadChunk(
                    endpoint = curInfo.endpoint,
                    uploadId = uploadId,
                    offset = chunkBaseOffset,
                    bytes = buffer,
                    length = bytesRead
                ) { delta ->
                    liveSentInChunk += delta
                    windowBytes += delta
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUiEmit >= 300L) {
                        val elapsed = (now - windowStart).coerceAtLeast(1L)
                        currentSpeed = (windowBytes * 1000L) / elapsed
                        if (elapsed >= 2000L) {
                            windowStart = now
                            windowBytes = 0L
                        }
                        lastUiEmit = now
                        val liveTotal = (chunkBaseOffset + liveSentInChunk).coerceAtMost(task.size)
                        val pct = if (task.size > 0L) ((liveTotal * 100) / task.size).toInt().coerceIn(0, 100) else 100
                        _state.value = TransferRuntimeState(
                            isRunning = true,
                            activeEndpointLabel = endpointLabel,
                            currentFileName = task.fileName,
                            currentReceivedBytes = liveTotal,
                            currentTotalBytes = task.size,
                            speedBytesPerSec = currentSpeed,
                            statusText = "上传中 ($pct%)：${task.fileName}"
                        )
                    }
                }
            }
            info = updatedInfo
            when (chunkRes) {
                is ChunkResult.Ok -> {
                    offset = chunkRes.receivedBytes.coerceIn(0L, task.size)
                    taskDao.updateProgress(task.id, offset)
                    val pct = if (task.size > 0L) ((offset * 100) / task.size).toInt().coerceIn(0, 100) else 100
                    _state.value = TransferRuntimeState(
                        isRunning = true,
                        activeEndpointLabel = endpointLabel,
                        currentFileName = task.fileName,
                        currentReceivedBytes = offset,
                        currentTotalBytes = task.size,
                        speedBytesPerSec = currentSpeed,
                        statusText = "上传中 ($pct%)：${task.fileName}"
                    )
                    onProgressNotification("正在传输到 ${info.pcName}", "${task.fileName} ($pct%)", pct, 100)
                }
                is ChunkResult.OffsetMismatch -> {
                    offset = chunkRes.receivedBytes.coerceIn(0L, task.size)
                    taskDao.updateProgress(task.id, offset)
                }
            }
        }

        val (updatedInfo, completeRes) = withFailover(info) { curInfo ->
            apiClient.completeUpload(curInfo.endpoint, uploadId)
        }
        info = updatedInfo
        verifyLibraryMatch(completeRes.libraryId, info.libraryId)
        val finalStatus = if (completeRes.status == "duplicate") TaskStatus.DUPLICATE else TaskStatus.COMPLETED
        taskDao.markFinished(task.id, finalStatus, completeRes.relativePath)
        recordSyncedIfMedia(syncedDao, info, task, sha256, completeRes.relativePath)
        cleanupSharedCacheIfNeeded(task)
        return info
    }

    private suspend fun <T> withFailover(
        initialInfo: CompanionInfo,
        block: suspend (CompanionInfo) -> T
    ): Pair<CompanionInfo, T> {
        var info = initialInfo
        var attempt = 0
        while (true) {
            attempt++
            try {
                return info to block(info)
            } catch (e: CompanionApiException) {
                throw e
            } catch (e: IOException) {
                if (cancelRequested || attempt >= 3) throw e
                delay(1000L * attempt)
                val settings = settingsRepository.current()
                if (settings.wifiOnly && !isWifiConnected()) {
                    throw IOException("Wi-Fi 已断开（已开启仅 Wi-Fi 同步）")
                }
                val reResolved = runCatching { apiClient.resolveEndpoint(settings) }.getOrNull()
                if (reResolved != null && reResolved.pcId == info.pcId && reResolved.libraryId == info.libraryId) {
                    info = reResolved
                }
            }
        }
    }

    private fun isWifiConnected(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val activeCaps = cm.getNetworkCapabilities(cm.activeNetwork)
        if (activeCaps != null && activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            return true
        }
        // When Tailscale VPN is active, activeNetwork has TRANSPORT_VPN; check underlying networks for Wi-Fi
        if (activeCaps != null && activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            @Suppress("DEPRECATION")
            return cm.allNetworks.any { net ->
                val caps = cm.getNetworkCapabilities(net)
                caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            }
        }
        return false
    }

    private fun verifyLibraryMatch(returnedLibraryId: String, expectedLibraryId: String) {
        if (returnedLibraryId.isNotBlank() && returnedLibraryId != expectedLibraryId) {
            throw CompanionApiException(409, "library_mismatch", "电脑接收目录已切换")
        }
    }

    private suspend fun recordSyncedIfMedia(
        syncedDao: com.ktlandrop.companion.data.db.SyncedMediaDao,
        info: CompanionInfo,
        task: TransferTaskEntity,
        sha256: String,
        relativePath: String
    ) {
        if (task.category == MediaCategory.SHARED || task.mediaKey.startsWith("manual:")) return
        syncedDao.upsert(
            SyncedMediaEntity(
                pcId = info.pcId,
                libraryId = info.libraryId,
                mediaKey = task.mediaKey,
                category = task.category,
                fileName = task.fileName,
                size = task.size,
                generationModified = task.generationModified,
                sha256 = sha256,
                remoteRelativePath = relativePath,
                syncedAtMs = System.currentTimeMillis()
            )
        )
    }

    fun cleanupSharedCacheIfNeeded(task: TransferTaskEntity) {
        val uri = Uri.parse(task.contentUri)
        if (uri.scheme == "file") {
            val file = uri.path?.let { File(it) } ?: return
            val cacheDir = File(context.cacheDir, "shared_inbox")
            if (file.parentFile?.canonicalPath == cacheDir.canonicalPath) {
                runCatching { file.delete() }
            }
        }
    }

    private suspend fun computeSha256(uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(256 * 1024)
        openStream(uri).use { input ->
            while (true) {
                if (cancelRequested) throw CancellationException("User paused during hashing")
                currentCoroutineContext().ensureActive()
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun readChunkAt(uri: Uri, offset: Long, buffer: ByteArray, length: Int): Int {
        if (uri.scheme == "file") {
            val file = File(requireNotNull(uri.path))
            FileInputStream(file).use { fis ->
                fis.channel.position(offset)
                return readFully(fis, buffer, length)
            }
        }
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IOException("无法打开文件：$uri")
        pfd.use {
            FileInputStream(it.fileDescriptor).use { fis ->
                fis.channel.position(offset)
                return readFully(fis, buffer, length)
            }
        }
    }

    private fun openStream(uri: Uri) =
        if (uri.scheme == "file") {
            FileInputStream(File(requireNotNull(uri.path)))
        } else {
            context.contentResolver.openInputStream(uri)
                ?: throw IOException("无法读取文件流：$uri")
        }

    private fun readFully(input: FileInputStream, buffer: ByteArray, length: Int): Int {
        var total = 0
        while (total < length) {
            val read = input.read(buffer, total, length - total)
            if (read <= 0) break
            total += read
        }
        return total
    }
}
