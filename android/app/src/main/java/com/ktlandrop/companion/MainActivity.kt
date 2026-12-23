package com.ktlandrop.companion

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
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
import com.ktlandrop.companion.ui.BackupScreen
import com.ktlandrop.companion.ui.CompanionViewModel
import com.ktlandrop.companion.ui.KTLanDropTheme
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
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (selectedTab) {
                            0 -> "KTLanDrop 备份"
                            1 -> "传输队列"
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
                    label = { Text("备份") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.Queue, contentDescription = null) },
                    label = { Text("队列") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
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
                    hasMediaPermissions = hasPermissions,
                    onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
                    onProbeConnection = { viewModel.probeConnection() },
                    onScanOnly = { viewModel.scanLibrary() },
                    onStartBackup = { viewModel.scanAndStartBackup() },
                    onPauseTransfer = { viewModel.pauseTransfer() },
                    onResumeTransfer = { viewModel.resumeTransfer() },
                    onOpenSettings = { selectedTab = 2 }
                )
                1 -> QueueScreen(
                    tasks = tasks,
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
