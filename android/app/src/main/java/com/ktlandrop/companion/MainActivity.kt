package com.ktlandrop.companion

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Queue
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import com.ktlandrop.companion.ui.BackupScreen
import com.ktlandrop.companion.ui.CompanionViewModel
import com.ktlandrop.companion.ui.KTLanDropTheme
import com.ktlandrop.companion.ui.MessagesScreen
import com.ktlandrop.companion.ui.PcFilesScreen
import com.ktlandrop.companion.ui.QueueScreen
import com.ktlandrop.companion.ui.SettingsScreen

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
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    val phoneShareState by viewModel.phoneShareState.collectAsStateWithLifecycle()
    val pcBrowserState by viewModel.pcBrowserState.collectAsStateWithLifecycle()
    val messagesState by viewModel.messagesState.collectAsStateWithLifecycle()
    val probeState by viewModel.probeState.collectAsStateWithLifecycle()
    val scanSummary by viewModel.scanSummary.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()
    val toastMessage by viewModel.toastMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by remember { mutableIntStateOf(0) }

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
            selectedTab = 3
        }
    }

    val musicPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.enqueueManualUris(uris, MediaCategory.MUSIC)
            selectedTab = 3
        }
    }

    val anyFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.enqueueManualUris(uris, null)
            selectedTab = 3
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
                title = {
                    Text(
                        when (selectedTab) {
                            0 -> "KTLanDrop 传输"
                            1 -> "电脑共享文件"
                            2 -> "文本互传"
                            3 -> "传输队列"
                            else -> "连接与设置"
                        }
                    )
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.Backup, contentDescription = null) },
                    label = { Text("传输") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.Computer, contentDescription = null) },
                    label = { Text("电脑") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.Chat, contentDescription = null) },
                    label = { Text("文本") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Rounded.Queue, contentDescription = null) },
                    label = { Text("队列") }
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
                0 -> BackupScreen(
                    settings = settings,
                    probeState = probeState,
                    scanSummary = scanSummary,
                    isScanning = isScanning,
                    transferState = transferState,
                    phoneShareState = phoneShareState,
                    hasMediaPermissions = hasPermissions,
                    onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
                    onProbeConnection = { viewModel.probeConnection() },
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
                1 -> PcFilesScreen(
                    browserState = pcBrowserState,
                    downloadState = downloadState,
                    onLoadDirectory = { viewModel.loadPcDirectory(it) },
                    onLoadQuickShares = { viewModel.loadPcQuickShares() },
                    onDownloadFile = { viewModel.downloadPcFile(it) },
                    onDownloadQuickShare = { viewModel.downloadPcQuickShare(it) }
                )
                2 -> MessagesScreen(
                    state = messagesState,
                    onPoll = { viewModel.pollMessages(it) },
                    onSend = { viewModel.sendTextMessage(it) }
                )
                3 -> QueueScreen(
                    tasks = tasks,
                    speedBytesPerSec = transferState.speedBytesPerSec,
                    onRetryAll = { viewModel.resumeTransfer() },
                    onRetryTask = { viewModel.retryTask(it) },
                    onDeleteTask = { viewModel.deleteTask(it) },
                    onClearFinished = { viewModel.clearFinishedTasks() }
                )
                else -> SettingsScreen(
                    settings = settings,
                    probeState = probeState,
                    onSaveEndpoints = { lan, ts, mode -> viewModel.saveEndpoints(lan, ts, mode) },
                    onSaveSyncOptions = { p, v, m, w -> viewModel.saveSyncOptions(p, v, m, w) }
                )
            }
        }
    }
}
