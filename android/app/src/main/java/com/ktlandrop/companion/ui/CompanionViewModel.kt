package com.ktlandrop.companion.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ktlandrop.companion.KTLanDropApp
import com.ktlandrop.companion.data.CompanionSettings
import com.ktlandrop.companion.data.ConnectionMode
import com.ktlandrop.companion.data.db.MediaCategory
import com.ktlandrop.companion.data.db.TaskStatus
import com.ktlandrop.companion.data.db.TransferTaskEntity
import com.ktlandrop.companion.network.ChatMessageItem
import com.ktlandrop.companion.network.CompanionInfo
import com.ktlandrop.companion.network.PcFileItem
import com.ktlandrop.companion.network.PcQuickShareItem
import com.ktlandrop.companion.phoneshare.PhoneShareController
import com.ktlandrop.companion.phoneshare.PhoneShareState
import com.ktlandrop.companion.scanner.ScanSummary
import com.ktlandrop.companion.transfer.TransferRuntimeState
import com.ktlandrop.companion.transfer.TransferScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class ConnectionProbeState(
    val probing: Boolean = false,
    val info: CompanionInfo? = null,
    val error: String? = null
)

data class PcBrowserState(
    val loading: Boolean = false,
    val showingQuickShares: Boolean = false,
    val currentDir: String = "",
    val files: List<PcFileItem> = emptyList(),
    val recycleAuthorized: Boolean = false,
    val quickShares: List<PcQuickShareItem> = emptyList(),
    val pcId: String = "",
    val activeEndpoint: String = "",
    val error: String? = null
)

data class MessagesUiState(
    val messages: List<ChatMessageItem> = emptyList(),
    val session: String = "",
    val sending: Boolean = false,
    val error: String? = null
)

class CompanionViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as KTLanDropApp
    private val settingsRepo = app.settingsRepository
    private val taskDao = app.database.transferTaskDao()
    private val syncedDao = app.database.syncedMediaDao()

    val settings: StateFlow<CompanionSettings> = settingsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), CompanionSettings())

    val tasks: StateFlow<List<TransferTaskEntity>> = taskDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val transferState: StateFlow<TransferRuntimeState> = app.uploadEngine.state
    val phoneShareState: StateFlow<PhoneShareState> = PhoneShareController.state

    private val _probeState = MutableStateFlow(ConnectionProbeState())
    val probeState: StateFlow<ConnectionProbeState> = _probeState.asStateFlow()

    private val _scanSummary = MutableStateFlow(ScanSummary())
    val scanSummary: StateFlow<ScanSummary> = _scanSummary.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _pcBrowserState = MutableStateFlow(PcBrowserState())
    val pcBrowserState: StateFlow<PcBrowserState> = _pcBrowserState.asStateFlow()

    private val _messagesState = MutableStateFlow(MessagesUiState())
    val messagesState: StateFlow<MessagesUiState> = _messagesState.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    fun consumeToast() {
        _toastMessage.value = null
    }

    fun probeConnection() {
        viewModelScope.launch {
            _probeState.value = ConnectionProbeState(probing = true)
            try {
                val cur = settingsRepo.current()
                val info = app.apiClient.resolveEndpoint(cur)
                if (info.receiveConfigured && info.libraryId.isNotBlank()) {
                    settingsRepo.updateLastPcInfo(
                        pcId = info.pcId,
                        pcName = info.pcName,
                        libraryId = info.libraryId,
                        receiveRootName = info.receiveRootName
                    )
                }
                _probeState.value = ConnectionProbeState(probing = false, info = info)
                _pcBrowserState.value = _pcBrowserState.value.copy(
                    activeEndpoint = info.endpoint,
                    pcId = info.pcId
                )
                pollMessages(silent = true)
            } catch (t: Throwable) {
                _probeState.value = ConnectionProbeState(
                    probing = false,
                    error = t.message ?: "连接失败"
                )
            }
        }
    }

    fun scanLibrary() {
        viewModelScope.launch {
            if (_isScanning.value) return@launch
            _isScanning.value = true
            try {
                val cur = settingsRepo.current()
                val syncedMap = if (cur.lastPcId.isNotBlank() && cur.lastLibraryId.isNotBlank()) {
                    syncedDao.listForLibrary(cur.lastPcId, cur.lastLibraryId).associateBy { it.mediaKey }
                } else {
                    emptyMap()
                }
                val summary = app.mediaScanner.scan(
                    includePhotos = cur.syncPhotos,
                    includeVideos = cur.syncVideos,
                    includeMusic = cur.syncMusic,
                    syncedMap = syncedMap,
                    useAlbumFilter = cur.useAlbumFilter,
                    selectedAlbumKeys = cur.selectedAlbumKeys
                )
                _scanSummary.value = summary
            } catch (t: Throwable) {
                _toastMessage.value = "扫描失败：${t.message}"
            } finally {
                _isScanning.value = false
            }
        }
    }

    fun toggleAlbumFilter(enabled: Boolean) {
        viewModelScope.launch {
            val cur = settingsRepo.current()
            settingsRepo.updateAlbumSelection(enabled, cur.selectedAlbumKeys)
            scanLibrary()
        }
    }

    fun toggleAlbumKey(albumKey: String) {
        viewModelScope.launch {
            val cur = settingsRepo.current()
            val updated = cur.selectedAlbumKeys.toMutableSet()
            if (updated.contains(albumKey)) updated.remove(albumKey) else updated.add(albumKey)
            settingsRepo.updateAlbumSelection(true, updated)
            scanLibrary()
        }
    }

    fun enqueueManualUris(uris: List<Uri>, forcedCategory: String?) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            try {
                val cur = settingsRepo.current()
                val info = app.apiClient.resolveEndpoint(cur)
                if (!info.receiveConfigured || info.libraryId.isBlank()) {
                    _toastMessage.value = "电脑端未配置接收目录"
                    return@launch
                }
                settingsRepo.updateLastPcInfo(info.pcId, info.pcName, info.libraryId, info.receiveRootName)
                _probeState.value = ConnectionProbeState(probing = false, info = info)

                var added = 0
                var totalBytes = 0L
                withContext(Dispatchers.IO) {
                    val inboxDir = File(app.cacheDir, "shared_inbox").apply { mkdirs() }
                    for (uri in uris) {
                        val (displayName, size) = queryNameAndSize(uri)
                        val safeName = sanitizeName(displayName ?: "file_${System.currentTimeMillis()}.bin")
                        val mime = app.contentResolver.getType(uri).orEmpty()
                        val category = forcedCategory ?: when {
                            mime.startsWith("image/") -> MediaCategory.PHOTO
                            mime.startsWith("video/") -> MediaCategory.VIDEO
                            mime.startsWith("audio/") -> MediaCategory.MUSIC
                            else -> MediaCategory.SHARED
                        }

                        // Try persistable permission; if unsupported (e.g. transient picker URI), copy to cache
                        val persisted = runCatching {
                            app.contentResolver.takePersistableUriPermission(
                                uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION
                            )
                            true
                        }.getOrDefault(false)

                        val finalUriStr: String
                        val finalSize: Long
                        if (persisted && size >= 0L) {
                            finalUriStr = uri.toString()
                            finalSize = size
                        } else {
                            val cacheFile = File(inboxDir, "${UUID.randomUUID()}_$safeName")
                            val ok = runCatching {
                                app.contentResolver.openInputStream(uri)?.use { input ->
                                    FileOutputStream(cacheFile).use { output ->
                                        input.copyTo(output, 128 * 1024)
                                    }
                                } ?: return@runCatching false
                                true
                            }.getOrDefault(false)
                            if (!ok || !cacheFile.exists()) {
                                runCatching { cacheFile.delete() }
                                continue
                            }
                            finalUriStr = Uri.fromFile(cacheFile).toString()
                            finalSize = cacheFile.length()
                        }

                        taskDao.upsert(
                            TransferTaskEntity(
                                mediaKey = "manual:${UUID.randomUUID()}",
                                contentUri = finalUriStr,
                                fileName = safeName,
                                category = category,
                                size = finalSize,
                                takenAtMs = System.currentTimeMillis(),
                                generationModified = 0L,
                                targetPcId = info.pcId,
                                targetLibraryId = info.libraryId,
                                status = TaskStatus.QUEUED
                            )
                        )
                        added++
                        totalBytes += finalSize
                    }
                }

                if (added > 0) {
                    val scheduled = TransferScheduler.start(app, cur.wifiOnly, totalBytes)
                    _toastMessage.value = if (scheduled) {
                        "已加入 $added 个精选文件开始上传"
                    } else {
                        "已加入 $added 个文件，请点击「继续队列」开始上传"
                    }
                } else {
                    _toastMessage.value = "未能读取所选文件"
                }
            } catch (t: Throwable) {
                _toastMessage.value = t.message ?: "加入上传失败"
            }
        }
    }

    fun scanAndStartBackup() {
        viewModelScope.launch {
            if (_isScanning.value) return@launch
            _isScanning.value = true
            try {
                val cur = settingsRepo.current()
                if (cur.useAlbumFilter && cur.selectedAlbumKeys.isEmpty()) {
                    _toastMessage.value = "请先勾选至少一个相册，或关闭相册筛选"
                    return@launch
                }
                val info = app.apiClient.resolveEndpoint(cur)
                if (!info.receiveConfigured || info.libraryId.isBlank()) {
                    _toastMessage.value = "电脑端未配置接收目录"
                    return@launch
                }
                settingsRepo.updateLastPcInfo(info.pcId, info.pcName, info.libraryId, info.receiveRootName)
                _probeState.value = ConnectionProbeState(probing = false, info = info)

                val syncedMap = syncedDao.listForLibrary(info.pcId, info.libraryId).associateBy { it.mediaKey }
                val summary = app.mediaScanner.scan(
                    includePhotos = cur.syncPhotos,
                    includeVideos = cur.syncVideos,
                    includeMusic = cur.syncMusic,
                    syncedMap = syncedMap,
                    useAlbumFilter = cur.useAlbumFilter,
                    selectedAlbumKeys = cur.selectedAlbumKeys
                )
                _scanSummary.value = summary

                val existingByKey = taskDao.listAllOnce().associateBy { it.mediaKey }
                val batch = ArrayList<TransferTaskEntity>(summary.pendingItems.size)
                var estimatedBytes = 0L
                for (item in summary.pendingItems) {
                    val existing = existingByKey[item.mediaKey]
                    if (existing != null && existing.status in listOf(
                            TaskStatus.QUEUED,
                            TaskStatus.HASHING,
                            TaskStatus.UPLOADING
                        )
                    ) {
                        continue
                    }
                    val sameContentAndTarget = existing != null &&
                        existing.size == item.size &&
                        existing.generationModified == item.generationModified &&
                        existing.targetPcId == info.pcId &&
                        existing.targetLibraryId == info.libraryId

                    batch.add(
                        TransferTaskEntity(
                            id = existing?.id ?: 0L,
                            mediaKey = item.mediaKey,
                            contentUri = item.contentUri.toString(),
                            fileName = item.fileName,
                            category = item.category,
                            size = item.size,
                            takenAtMs = item.takenAtMs,
                            generationModified = item.generationModified,
                            sha256 = if (existing?.size == item.size && existing.generationModified == item.generationModified) existing.sha256 else null,
                            uploadId = if (sameContentAndTarget) existing.uploadId else null,
                            targetPcId = info.pcId,
                            targetLibraryId = info.libraryId,
                            receivedBytes = if (sameContentAndTarget) existing.receivedBytes else 0L,
                            status = TaskStatus.QUEUED,
                            errorMessage = null
                        )
                    )
                    estimatedBytes += item.size
                }
                if (batch.isNotEmpty()) {
                    taskDao.upsertAll(batch)
                }
                val enqueued = batch.size

                val activeCount = taskDao.countActive()
                if (enqueued == 0 && activeCount == 0) {
                    _toastMessage.value = "所选范围已全部同步，无需重复备份"
                } else {
                    val scheduled = TransferScheduler.start(app, cur.wifiOnly, estimatedBytes)
                    _toastMessage.value = when {
                        !scheduled -> "已入队 $enqueued 个文件，请保持前台点击「继续队列」"
                        enqueued == 0 -> "已有 $activeCount 个任务在队列中，已继续传输"
                        else -> "已将 $enqueued 个待同步文件加入后台传输"
                    }
                }
            } catch (t: Throwable) {
                _probeState.value = ConnectionProbeState(probing = false, error = t.message)
                _toastMessage.value = t.message ?: "启动备份失败"
            } finally {
                _isScanning.value = false
            }
        }
    }

    fun loadPcDirectory(dir: String = "") {
        viewModelScope.launch {
            _pcBrowserState.value = _pcBrowserState.value.copy(
                loading = true,
                showingQuickShares = false,
                error = null
            )
            try {
                val cur = settingsRepo.current()
                val info = app.apiClient.resolveEndpoint(cur)
                _probeState.value = ConnectionProbeState(probing = false, info = info)
                val res = app.apiClient.listPcFiles(info.endpoint, dir)
                _pcBrowserState.value = _pcBrowserState.value.copy(
                    loading = false,
                    showingQuickShares = false,
                    currentDir = res.dir,
                    files = res.items,
                    recycleAuthorized = res.recycleAuthorized,
                    pcId = info.pcId,
                    activeEndpoint = info.endpoint,
                    error = null
                )
            } catch (t: Throwable) {
                _pcBrowserState.value = _pcBrowserState.value.copy(
                    loading = false,
                    error = t.message ?: "读取电脑目录失败"
                )
            }
        }
    }

    fun loadPcQuickShares() {
        viewModelScope.launch {
            _pcBrowserState.value = _pcBrowserState.value.copy(
                loading = true,
                showingQuickShares = true,
                error = null
            )
            try {
                val cur = settingsRepo.current()
                val info = app.apiClient.resolveEndpoint(cur)
                _probeState.value = ConnectionProbeState(probing = false, info = info)
                val items = app.apiClient.listPcQuickShares(info.endpoint)
                _pcBrowserState.value = _pcBrowserState.value.copy(
                    loading = false,
                    showingQuickShares = true,
                    quickShares = items,
                    pcId = info.pcId,
                    activeEndpoint = info.endpoint,
                    error = null
                )
            } catch (t: Throwable) {
                _pcBrowserState.value = _pcBrowserState.value.copy(
                    loading = false,
                    error = t.message ?: "读取快捷分享失败"
                )
            }
        }
    }

    private val _recycling = MutableStateFlow(false)
    val recycling = _recycling.asStateFlow()

    fun recyclePcFile(item: PcFileItem, enteredCode: String) {
        val browser = _pcBrowserState.value
        if (_recycling.value || browser.loading || browser.showingQuickShares ||
            item !in browser.files || item.isDir || item.recycleRevision.isBlank()) return
        val endpoint = browser.activeEndpoint
        if (!browser.recycleAuthorized && enteredCode.length != 8) return
        _recycling.value = true
        viewModelScope.launch {
            try {
                app.apiClient.recyclePcFile(endpoint, item, enteredCode)
                _toastMessage.value = "已移入电脑回收站：${item.name}"
                val now = _pcBrowserState.value
                if (!now.showingQuickShares && now.activeEndpoint == endpoint && now.currentDir == browser.currentDir) {
                    _pcBrowserState.value = now.copy(files = now.files - item, recycleAuthorized = true)
                }
            } catch (e: Exception) {
                val now = _pcBrowserState.value
                if (!now.showingQuickShares && now.activeEndpoint == endpoint && !now.loading) {
                    loadPcDirectory(now.currentDir)
                }
                _toastMessage.value = if (e is IllegalStateException) e.message
                    else "未收到回收确认，请先刷新目录核对结果"
            } finally { _recycling.value = false }
        }
    }

    fun enqueueDownloads(files: List<PcFileItem>, quick: Boolean) {
        val pc = _pcBrowserState.value.pcId
        if (pc.isBlank() || files.isEmpty()) return
        viewModelScope.launch {
            val batch = files.filterNot { it.isDir }.map { item ->
                TransferTaskEntity(
                    mediaKey = "download:$pc:$quick:${item.path}",
                    contentUri = "", fileName = item.name, category = MediaCategory.SHARED,
                    size = item.size, takenAtMs = 0, generationModified = 0,
                    downloadKey = item.path, quickShare = quick, targetPcId = pc
                )
            }
            val added = taskDao.enqueueDownloads(batch)
            if (added == 0) {
                _toastMessage.value = "文件已在队列中，请在队列中继续或重试"
                return@launch
            }
            val scheduled = TransferScheduler.start(app, settingsRepo.current().wifiOnly, 0, batch.sumOf { it.size })
            _toastMessage.value = if (scheduled) "已加入 $added 个下载任务" else "任务已保存，请在队列中继续"
        }
    }

    fun togglePhoneShare() {
        if (phoneShareState.value.isActive) {
            PhoneShareController.stop(app)
        } else {
            PhoneShareController.start(app)
        }
    }

    fun pollMessages(silent: Boolean = true) {
        viewModelScope.launch {
            try {
                val cur = settingsRepo.current()
                val endpoint = _probeState.value.info?.endpoint
                    ?: app.apiClient.resolveEndpoint(cur).endpoint
                val st = _messagesState.value
                val since = st.messages.lastOrNull()?.id ?: 0L
                val res = app.apiClient.getMessages(endpoint, since, st.session)
                val merged = if (res.reset) {
                    res.messages
                } else {
                    val existingIds = st.messages.map { it.id }.toHashSet()
                    st.messages + res.messages.filter { !existingIds.contains(it.id) }
                }
                _messagesState.value = st.copy(
                    messages = merged,
                    session = res.session,
                    error = null
                )
            } catch (t: Throwable) {
                if (!silent) {
                    _messagesState.value = _messagesState.value.copy(
                        error = t.message ?: "获取消息失败"
                    )
                }
            }
        }
    }

    fun sendTextMessage(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            _messagesState.value = _messagesState.value.copy(sending = true, error = null)
            try {
                val cur = settingsRepo.current()
                val info = app.apiClient.resolveEndpoint(cur)
                _probeState.value = ConnectionProbeState(probing = false, info = info)
                app.apiClient.sendMessage(info.endpoint, trimmed)
                _messagesState.value = _messagesState.value.copy(sending = false)
                pollMessages(silent = true)
            } catch (t: Throwable) {
                _messagesState.value = _messagesState.value.copy(
                    sending = false,
                    error = t.message ?: "发送失败"
                )
            }
        }
    }

    fun pauseTransfer() {
        TransferScheduler.stop(app)
        viewModelScope.launch {
            taskDao.pauseAllActive()
        }
    }

    fun resumeTransfer() {
        viewModelScope.launch {
            val cur = settingsRepo.current()
            taskDao.requeueFailedAndPaused()
            val scheduled = TransferScheduler.start(app, cur.wifiOnly)
            if (!scheduled) {
                _toastMessage.value = "后台任务调度失败，请确认网络条件并保持 App 在前台重试"
            }
        }
    }

    fun retryTask(task: TransferTaskEntity) {
        viewModelScope.launch {
            val cur = settingsRepo.current()
            taskDao.updateStatus(task.id, TaskStatus.QUEUED, null)
            val scheduled = if (task.downloadKey != null) TransferScheduler.start(app, cur.wifiOnly, 0, task.size)
                else TransferScheduler.start(app, cur.wifiOnly, task.size)
            if (!scheduled) {
                _toastMessage.value = "后台任务调度失败，请重试"
            }
        }
    }

    fun deleteTask(task: TransferTaskEntity) {
        viewModelScope.launch {
            if (task.downloadKey != null) {
                try {
                    withContext(Dispatchers.IO) { app.uploadEngine.downloads.discard(task) }
                } catch (e: java.io.IOException) {
                    _toastMessage.value = "无法清理未完成的下载"
                    return@launch
                } catch (e: SecurityException) {
                    _toastMessage.value = "无法访问下载文件"
                    return@launch
                }
            } else app.uploadEngine.cleanupSharedCacheIfNeeded(task)
            taskDao.deleteById(task.id)
        }
    }

    fun clearFinishedTasks() {
        viewModelScope.launch {
            taskDao.clearFinished()
        }
    }

    fun saveEndpoints(lan: String, tailscale: String, mode: ConnectionMode) {
        viewModelScope.launch {
            settingsRepo.updateEndpoints(lan, tailscale, mode)
            _toastMessage.value = "连接配置已保存"
            probeConnection()
        }
    }

    fun saveSyncOptions(photos: Boolean, videos: Boolean, music: Boolean, wifiOnly: Boolean) {
        viewModelScope.launch {
            settingsRepo.updateSyncOptions(photos, videos, music, wifiOnly)
        }
    }

    fun saveNezhaConfig(url: String, clientId: String, clientSecret: String) {
        viewModelScope.launch {
            settingsRepo.updateNezhaSettings(url, clientId, clientSecret)
            _toastMessage.value = "哪吒监控与 Access 配置已保存"
        }
    }

    fun addCustomWebTool(title: String, rawUrl: String, useCfAccess: Boolean) {
        viewModelScope.launch {
            val cur = settingsRepo.current()
            val normalized = if (!rawUrl.startsWith("http://", ignoreCase = true) &&
                !rawUrl.startsWith("https://", ignoreCase = true)
            ) "https://$rawUrl" else rawUrl
            val next = cur.customWebTools + com.ktlandrop.companion.data.CustomWebTool(
                id = UUID.randomUUID().toString(),
                title = title,
                url = normalized,
                useCfAccess = useCfAccess
            )
            settingsRepo.saveCustomWebTools(next)
            _toastMessage.value = "已添加自定义服务「$title」"
        }
    }

    fun deleteCustomWebTool(id: String) {
        viewModelScope.launch {
            val cur = settingsRepo.current()
            settingsRepo.saveCustomWebTools(cur.customWebTools.filterNot { it.id == id })
        }
    }

    fun buildMediaUrl(endpoint: String, key: String, isQuickShare: Boolean): String {
        return app.apiClient.buildDownloadUrl(endpoint, key, isQuickShare)
    }

    private fun queryNameAndSize(uri: Uri): Pair<String?, Long> {
        return runCatching {
            app.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { c ->
                if (!c.moveToFirst()) return@use null to -1L
                val name = c.getString(0)
                val size = if (c.isNull(1)) -1L else c.getLong(1)
                name to size
            } ?: (null to -1L)
        }.getOrDefault(null to -1L)
    }

    private fun sanitizeName(raw: String): String {
        val cleaned = raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().trimEnd('.')
        val bounded = if (cleaned.length > 120) cleaned.take(120) else cleaned
        return bounded.ifBlank { "file.bin" }
    }
}
