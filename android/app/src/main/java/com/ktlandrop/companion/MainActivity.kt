package com.ktlandrop.companion

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Queue
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ktlandrop.companion.data.db.MediaCategory
import com.ktlandrop.companion.player.VideoPlayerActivity
import com.ktlandrop.companion.player.Episode
import com.ktlandrop.companion.ui.VIDEO_EXTS
import com.ktlandrop.companion.reader.ComicReaderActivity
import com.ktlandrop.companion.reader.ImageViewerActivity
import com.ktlandrop.companion.tools.WebToolActivity
import com.ktlandrop.companion.ui.BackupScreen
import com.ktlandrop.companion.ui.BookshelfScreen
import com.ktlandrop.companion.ui.CompanionViewModel
import com.ktlandrop.companion.ui.KTLanDropTheme
import com.ktlandrop.companion.ui.PcFilesScreen
import com.ktlandrop.companion.ui.PcFilesSection
import com.ktlandrop.companion.ui.QueueScreen
import com.ktlandrop.companion.ui.SettingsScreen
import com.ktlandrop.companion.ui.ToolboxScreen

class MainActivity : ComponentActivity() {

    private val viewModel: CompanionViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            KTLanDropTheme {
                CompanionRoot(viewModel = viewModel)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompanionRoot(viewModel: CompanionViewModel) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val transferState by viewModel.transferState.collectAsStateWithLifecycle()
    val phoneShareState by viewModel.phoneShareState.collectAsStateWithLifecycle()
    val pcBrowserState by viewModel.pcBrowserState.collectAsStateWithLifecycle()
    val messagesState by viewModel.messagesState.collectAsStateWithLifecycle()
    val probeState by viewModel.probeState.collectAsStateWithLifecycle()
    val scanSummary by viewModel.scanSummary.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()
    val toastMessage by viewModel.toastMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showPcFilesSubScreen by remember { mutableStateOf(false) }
    var pcFilesSection by remember { mutableStateOf(PcFilesSection.FILES) }
    var pcFilesSelecting by remember { mutableStateOf(false) }

    BackHandler(enabled = selectedTab == 0 && showPcFilesSubScreen && !pcFilesSelecting) {
        showPcFilesSubScreen = false
    }

    val requiredPermissions = remember {
        arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            Manifest.permission.READ_MEDIA_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS
        )
    }

    fun hasPerm(perm: String): Boolean =
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED

    fun checkPermissions(): Boolean {
        val visualOk = hasPerm(Manifest.permission.READ_MEDIA_IMAGES) ||
            hasPerm(Manifest.permission.READ_MEDIA_VIDEO) ||
            hasPerm(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        val audioOk = hasPerm(Manifest.permission.READ_MEDIA_AUDIO)
        return visualOk || audioOk
    }

    var hasPermissions by remember { mutableStateOf(checkPermissions()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasPermissions = checkPermissions()
                viewModel.pollMessages(silent = true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasPermissions = checkPermissions()
        if (hasPermissions) {
            viewModel.scanLibrary()
        }
    }

    val photoVideoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.enqueueManualUris(uris, null)
            selectedTab = 2
        }
    }

    val musicPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.enqueueManualUris(uris, MediaCategory.MUSIC)
            selectedTab = 2
        }
    }

    val anyFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.enqueueManualUris(uris, null)
            selectedTab = 2
        }
    }

    LaunchedEffect(toastMessage) {
        toastMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeToast()
        }
    }

    LaunchedEffect(Unit) {
        if (hasPermissions) {
            viewModel.scanLibrary()
        }
        viewModel.probeConnection()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (selectedTab == 0 && showPcFilesSubScreen) {
                        IconButton(onClick = {
                            pcFilesSelecting = false
                            showPcFilesSubScreen = false
                        }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回传输")
                        }
                    }
                },
                title = {
                    Text(
                        when {
                            selectedTab == 0 && showPcFilesSubScreen -> "电脑文件与消息"
                            selectedTab == 0 -> "KTLanDrop 传输"
                            selectedTab == 1 -> "我的书架"
                            selectedTab == 2 -> "传输队列"
                            selectedTab == 3 -> "百宝箱"
                            else -> "连接与设置"
                        }
                    )
                },
                actions = {
                    if (selectedTab == 0 && showPcFilesSubScreen && !pcFilesSelecting && !pcBrowserState.loading && pcBrowserState.error == null) {
                        val hasDownloadableFiles = when (pcFilesSection) {
                            PcFilesSection.FILES -> pcBrowserState.files.any { !it.isDir }
                            PcFilesSection.QUICK_SHARES -> pcBrowserState.quickShares.isNotEmpty()
                            PcFilesSection.MESSAGES -> false
                        }
                        if (hasDownloadableFiles) {
                            TextButton(onClick = { pcFilesSelecting = true }) {
                                Text("批量下载")
                            }
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = {
                        if (selectedTab == 0) {
                            pcFilesSelecting = false
                            showPcFilesSubScreen = false
                        }
                        selectedTab = 0
                    },
                    icon = { Icon(Icons.Rounded.Backup, contentDescription = null) },
                    label = { Text("传输") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = null) },
                    label = { Text("书架") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.Queue, contentDescription = null) },
                    label = { Text("队列") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Rounded.Apps, contentDescription = null) },
                    label = { Text("百宝箱") }
                )
                NavigationBarItem(
                    selected = selectedTab == 4,
                    onClick = { selectedTab = 4 },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                    label = { Text("设置") }
                )
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (selectedTab) {
                0 -> if (showPcFilesSubScreen) {
                    PcFilesScreen(
                        browserState = pcBrowserState,
                        messagesState = messagesState,
                        section = pcFilesSection,
                        onSectionChange = {
                            pcFilesSelecting = false
                            pcFilesSection = it
                        },
                        selecting = pcFilesSelecting,
                        onSelectingChange = { pcFilesSelecting = it },
                        onLoadDirectory = { viewModel.loadPcDirectory(it) },
                        onLoadQuickShares = { viewModel.loadPcQuickShares() },
                        onPollMessages = { viewModel.pollMessages(it) },
                        onSendMessage = { viewModel.sendTextMessage(it) },
                        onOpenVideo = { endpoint, key, title, isQuick ->
                            fun episode(path: String, name: String, size: Long) = Episode(
                                viewModel.buildMediaUrl(endpoint, path, isQuick), name,
                                "${pcBrowserState.pcId}:$isQuick:$size:$path"
                            )
                            val candidates = if (isQuick) pcBrowserState.quickShares.map { episode(it.id, it.name, it.size) }
                            else pcBrowserState.files.filterNot { it.isDir }.map { episode(it.path, it.name, it.size) }
                            val url = viewModel.buildMediaUrl(endpoint, key, isQuick)
                            val selected = candidates.firstOrNull { it.url == url } ?: episode(key, title, 0)
                            val playlist = if (title.substringAfterLast('.').lowercase() in VIDEO_EXTS)
                                candidates.filter { it.title.substringAfterLast('.').lowercase() in VIDEO_EXTS }
                            else listOf(selected)
                            VideoPlayerActivity.launch(context, selected, playlist)
                        },
                        onOpenComic = { endpoint, relPath ->
                            ComicReaderActivity.launch(context, endpoint, relPath, pcBrowserState.pcId)
                        },
                        onOpenImage = { endpoint, key, title, isQuick ->
                            val url = viewModel.buildMediaUrl(endpoint, key, isQuick)
                            ImageViewerActivity.launch(context, url, title)
                        },
                        recycling = viewModel.recycling.collectAsStateWithLifecycle().value,
                        authorized = pcBrowserState.recycleAuthorized,
                        onRecycle = viewModel::recyclePcFile,
                        onDownload = viewModel::enqueueDownloads
                    )
                } else {
                    BackupScreen(
                        settings = settings,
                        probeState = probeState,
                        scanSummary = scanSummary,
                        isScanning = isScanning,
                        transferState = transferState,
                        phoneShareState = phoneShareState,
                        hasMediaPermissions = hasPermissions,
                        onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
                        onProbeConnection = { viewModel.probeConnection() },
                        onOpenPcFiles = {
                            pcFilesSelecting = false
                            pcFilesSection = PcFilesSection.FILES
                            showPcFilesSubScreen = true
                        },
                        onPickPhotosVideos = {
                            photoVideoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                            )
                        },
                        onPickMusic = { musicPicker.launch(arrayOf("audio/*")) },
                        onPickAnyFiles = { anyFilePicker.launch(arrayOf("*/*")) },
                        onTogglePhoneShare = { viewModel.togglePhoneShare() },
                        onToggleAlbumFilter = { viewModel.toggleAlbumFilter(it) },
                        onToggleAlbumKey = { viewModel.toggleAlbumKey(it) },
                        onScanOnly = { viewModel.scanLibrary() },
                        onStartBackup = { viewModel.scanAndStartBackup() },
                        onPauseTransfer = { viewModel.pauseTransfer() },
                        onResumeTransfer = { viewModel.resumeTransfer() },
                        onOpenSettings = { selectedTab = 4 }
                    )
                }
                1 -> BookshelfScreen(
                    browser = pcBrowserState,
                    onBack = null,
                    open = { endpoint, relPath ->
                        ComicReaderActivity.launch(context, endpoint, relPath, pcBrowserState.pcId)
                    }
                )
                2 -> QueueScreen(
                    allTasks = tasks,
                    running = transferState.isRunning,
                    onPause = viewModel::pauseTransfer,
                    speedBytesPerSec = transferState.speedBytesPerSec,
                    onRetryAll = { viewModel.resumeTransfer() },
                    onRetryTask = { viewModel.retryTask(it) },
                    onDeleteTask = { viewModel.deleteTask(it) },
                    onClearFinished = { viewModel.clearFinishedTasks() }
                )
                3 -> ToolboxScreen(
                    settings = settings,
                    onOpenMessages = {
                        pcFilesSelecting = false
                        pcFilesSection = PcFilesSection.MESSAGES
                        showPcFilesSubScreen = true
                        selectedTab = 0
                    },
                    onOpenNezha = {
                        WebToolActivity.launch(
                            context = context,
                            url = settings.nezhaUrl,
                            title = "哪吒 v1 监控",
                            cfClientId = settings.cfAccessClientId,
                            cfClientSecret = settings.cfAccessClientSecret
                        )
                    },
                    onOpenNezhaConfig = { selectedTab = 4 },
                    onOpenCustomTool = { tool ->
                        WebToolActivity.launch(
                            context = context,
                            url = tool.url,
                            title = tool.title,
                            cfClientId = if (tool.useCfAccess) settings.cfAccessClientId else "",
                            cfClientSecret = if (tool.useCfAccess) settings.cfAccessClientSecret else ""
                        )
                    },
                    onAddCustomTool = { title, url, useCf ->
                        viewModel.addCustomWebTool(title, url, useCf)
                    },
                    onDeleteCustomTool = { viewModel.deleteCustomWebTool(it) }
                )
                else -> SettingsScreen(
                    settings = settings,
                    probeState = probeState,
                    onSaveEndpoints = { lan, ts, mode -> viewModel.saveEndpoints(lan, ts, mode) },
                    onSaveSyncOptions = { p, v, m, w -> viewModel.saveSyncOptions(p, v, m, w) },
                    onSaveNezhaConfig = { url, id, secret -> viewModel.saveNezhaConfig(url, id, secret) }
                )
            }
        }
    }
}
