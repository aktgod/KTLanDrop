package com.ktlandrop.companion.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ktlandrop.companion.KTLanDropApp
import com.ktlandrop.companion.data.CompanionSettings
import com.ktlandrop.companion.data.ConnectionMode
import com.ktlandrop.companion.data.db.TaskStatus
import com.ktlandrop.companion.data.db.TransferTaskEntity
import com.ktlandrop.companion.network.CompanionInfo
import com.ktlandrop.companion.scanner.ScanSummary
import com.ktlandrop.companion.transfer.TransferRuntimeState
import com.ktlandrop.companion.transfer.TransferScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ConnectionProbeState(
    val probing: Boolean = false,
    val info: CompanionInfo? = null,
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

    private val _probeState = MutableStateFlow(ConnectionProbeState())
    val probeState: StateFlow<ConnectionProbeState> = _probeState.asStateFlow()

    private val _scanSummary = MutableStateFlow(ScanSummary())
    val scanSummary: StateFlow<ScanSummary> = _scanSummary.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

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
                    syncedMap = syncedMap
                )
                _scanSummary.value = summary
            } catch (t: Throwable) {
                _toastMessage.value = "扫描失败：${t.message}"
            } finally {
                _isScanning.value = false
            }
        }
    }

    fun scanAndStartBackup() {
        viewModelScope.launch {
            if (_isScanning.value) return@launch
            _isScanning.value = true
            try {
                val cur = settingsRepo.current()
                val info = app.apiClient.resolveEndpoint(cur)
                if (!info.receiveConfigured || info.libraryId.isBlank()) {
                    _toastMessage.value = "电脑端未配置接收目录"
                    return@launch
                }
                settingsRepo.updateLastPcInfo(
                    pcId = info.pcId,
                    pcName = info.pcName,
                    libraryId = info.libraryId,
                    receiveRootName = info.receiveRootName
                )
                _probeState.value = ConnectionProbeState(probing = false, info = info)

                val syncedMap = syncedDao.listForLibrary(info.pcId, info.libraryId).associateBy { it.mediaKey }
                val summary = app.mediaScanner.scan(
                    includePhotos = cur.syncPhotos,
                    includeVideos = cur.syncVideos,
                    includeMusic = cur.syncMusic,
                    syncedMap = syncedMap
                )
                _scanSummary.value = summary

                var enqueued = 0
                var estimatedBytes = 0L
                for (item in summary.pendingItems) {
                    val existing = taskDao.findByMediaKey(item.mediaKey)
                    if (existing != null && existing.status in listOf(
                            TaskStatus.QUEUED,
                            TaskStatus.HASHING,
                            TaskStatus.UPLOADING
                        )
                    ) {
                        continue
                    }
                    taskDao.upsert(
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
                            uploadId = if (existing?.size == item.size && existing.generationModified == item.generationModified && existing.targetPcId == info.pcId && existing.targetLibraryId == info.libraryId) existing.uploadId else null,
                            targetPcId = info.pcId,
                            targetLibraryId = info.libraryId,
                            receivedBytes = if (existing?.size == item.size && existing.generationModified == item.generationModified && existing.targetPcId == info.pcId && existing.targetLibraryId == info.libraryId) existing.receivedBytes else 0L,
                            status = TaskStatus.QUEUED,
                            errorMessage = null
                        )
                    )
                    enqueued++
                    estimatedBytes += item.size
                }

                val activeCount = taskDao.countActive()
                if (enqueued == 0 && activeCount == 0) {
                    _toastMessage.value = "所有选中媒体已同步，无需重复备份"
                } else {
                    val scheduled = TransferScheduler.start(app, cur.wifiOnly, estimatedBytes)
                    _toastMessage.value = when {
                        !scheduled -> "已入队 $enqueued 个文件，但后台任务调度失败，请保持在前台点击「继续队列」"
                        enqueued == 0 -> "已有 $activeCount 个任务在传输队列中，已触发继续传输"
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
            val scheduled = TransferScheduler.start(app, cur.wifiOnly, task.size)
            if (!scheduled) {
                _toastMessage.value = "后台任务调度失败，请重试"
            }
        }
    }

    fun deleteTask(task: TransferTaskEntity) {
        viewModelScope.launch {
            app.uploadEngine.cleanupSharedCacheIfNeeded(task)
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
}
