package com.ktlandrop.companion.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PermMedia
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ktlandrop.companion.data.CompanionSettings
import com.ktlandrop.companion.phoneshare.PhoneShareState
import com.ktlandrop.companion.scanner.ScanSummary
import com.ktlandrop.companion.transfer.TransferRuntimeState

@Composable
fun BackupScreen(
    settings: CompanionSettings,
    probeState: ConnectionProbeState,
    messagesState: MessagesUiState,
    scanSummary: ScanSummary,
    isScanning: Boolean,
    transferState: TransferRuntimeState,
    phoneShareState: PhoneShareState,
    hasMediaPermissions: Boolean,
    onRequestPermissions: () -> Unit,
    onProbeConnection: () -> Unit,
    onOpenPcFiles: () -> Unit,
    onOpenMessages: () -> Unit,
    onPickPhotosVideos: () -> Unit,
    onPickMusic: () -> Unit,
    onPickAnyFiles: () -> Unit,
    onTogglePhoneShare: () -> Unit,
    onToggleAlbumFilter: (Boolean) -> Unit,
    onToggleAlbumKey: (String) -> Unit,
    onScanOnly: () -> Unit,
    onStartBackup: () -> Unit,
    onPauseTransfer: () -> Unit,
    onResumeTransfer: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    var showAlbums by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!hasMediaPermissions) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Security,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                "授予媒体与通知权限",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                "授权后可使用相册备份与电脑浏览手机文件",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = onRequestPermissions) {
                        Text("授权")
                    }
                }
            }
        }

        // 1. Hero connection card (clickable to open PC files & messages)
        ElevatedCard(
            onClick = {
                if (settings.lanEndpoint.isBlank() && settings.tailscaleEndpoint.isBlank()) {
                    onOpenSettings()
                } else {
                    onOpenPcFiles()
                }
            },
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                val connected = probeState.info != null
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (connected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(
                                imageVector = if (connected) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                                contentDescription = null,
                                tint = if (connected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = when {
                                        probeState.probing -> "正在连接电脑..."
                                        probeState.info != null -> probeState.info.pcName
                                        settings.lastPcName.isNotBlank() -> settings.lastPcName
                                        else -> "未配置电脑"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (probeState.info != null) {
                                    Spacer(Modifier.width(6.dp))
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer
                                    ) {
                                        Text(
                                            text = if (probeState.info.isTailscale) "Tailscale" else "局域网",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = when {
                                    probeState.info != null -> "点击进入电脑文件与消息 · 接收：${probeState.info.receiveRootName.ifBlank { "未配置" }}"
                                    probeState.error != null -> probeState.error
                                    settings.lanEndpoint.isBlank() && settings.tailscaleEndpoint.isBlank() -> "点击去填写电脑 IP:端口"
                                    else -> "点击进入电脑，或点右侧刷新连接"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (probeState.error != null) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                if (settings.lanEndpoint.isBlank() && settings.tailscaleEndpoint.isBlank()) {
                                    onOpenSettings()
                                } else {
                                    onProbeConnection()
                                }
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "探测连接")
                        }
                        Icon(
                            Icons.Rounded.ChevronRight,
                            contentDescription = "进入电脑文件",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Active transfer live bar inside hero card
                if (transferState.isRunning || transferState.lastError != null) {
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = transferState.statusText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (transferState.isRunning && transferState.speedBytesPerSec > 0L) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "${formatBytes(transferState.speedBytesPerSec)}/s",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            if (transferState.isRunning) {
                                Spacer(Modifier.height(6.dp))
                                if (transferState.currentTotalBytes > 0L) {
                                    val progress = (transferState.currentReceivedBytes.toFloat() /
                                        transferState.currentTotalBytes.toFloat()).coerceIn(0f, 1f)
                                    LinearProgressIndicator(
                                        progress = { progress },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "${formatBytes(transferState.currentReceivedBytes)} / ${formatBytes(transferState.currentTotalBytes)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                            }
                            transferState.lastError?.let { err ->
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }

        // 1.5 Latest text transfer preview card (quick copy & direct jump to PC Messages tab)
        val latestMsg = messagesState.messages.lastOrNull()
        OutlinedCard(
            onClick = onOpenMessages,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Chat,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(8.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "文本互传",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (latestMsg != null) {
                            Spacer(Modifier.width(8.dp))
                            val senderLabel = if (latestMsg.sender.equals("PC", ignoreCase = true)) "来自电脑" else "手机发送"
                            Text(
                                text = "$senderLabel · ${latestMsg.time}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = latestMsg?.text ?: "暂无新消息，点此与电脑收发文字或链接",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (latestMsg != null) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (latestMsg != null) {
                    IconButton(onClick = {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("KTLanDrop", latestMsg.text))
                        Toast.makeText(context, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(
                            Icons.Rounded.ContentCopy,
                            contentDescription = "复制最新消息"
                        )
                    }
                } else {
                    Icon(
                        Icons.Rounded.ChevronRight,
                        contentDescription = "打开文本互传",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 2. Quick Manual Upload Section
        Text(
            "选择文件发送到电脑",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            QuickPickCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.PermMedia,
                title = "照片 / 视频",
                subtitle = "相册多选",
                tint = Color(0xFF2563EB),
                onClick = onPickPhotosVideos
            )
            QuickPickCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.AudioFile,
                title = "音乐",
                subtitle = "归档 Music",
                tint = Color(0xFF059669),
                onClick = onPickMusic
            )
            QuickPickCard(
                modifier = Modifier.weight(1f),
                icon = Icons.AutoMirrored.Rounded.InsertDriveFile,
                title = "任意文件",
                subtitle = "文档/压缩包",
                tint = Color(0xFFD97706),
                onClick = onPickAnyFiles
            )
        }

        // 3. Phone Reverse Share Card (PC -> Phone browsing)
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (phoneShareState.isActive)
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            Icons.Rounded.Computer,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                "允许电脑浏览手机文件",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (phoneShareState.isActive) {
                                    val min = phoneShareState.idleRemainingSec / 60
                                    val sec = phoneShareState.idleRemainingSec % 60
                                    "只读共享中 · 空闲 %02d:%02d 后自动关闭".format(min, sec)
                                } else {
                                    "按需开启，电脑主界面一键在浏览器浏览下载"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = phoneShareState.isActive,
                        onCheckedChange = { onTogglePhoneShare() }
                    )
                }
                if (phoneShareState.isActive || phoneShareState.error != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = phoneShareState.error ?: phoneShareState.statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (phoneShareState.error != null) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        // 4. Incremental Album Backup Section
        Card(
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            "相册增量备份",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "待同步：照片 ${scanSummary.pendingPhotos} · 视频 ${scanSummary.pendingVideos} · 音乐 ${scanSummary.pendingMusic}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = { showAlbums = !showAlbums }) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (showAlbums) "收起相册" else "按相册筛选")
                    }
                }

                if (showAlbums) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "仅备份勾选的相册（已选 ${settings.selectedAlbumKeys.size} 个）",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Switch(
                            checked = settings.useAlbumFilter,
                            onCheckedChange = onToggleAlbumFilter
                        )
                    }
                    if (scanSummary.albums.isEmpty()) {
                        Text(
                            "暂无相册，请先点击「重新扫描」",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            scanSummary.albums.take(16).forEach { album ->
                                val checked = !settings.useAlbumFilter || settings.selectedAlbumKeys.contains(album.albumKey)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onToggleAlbumKey(album.albumKey) }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { onToggleAlbumKey(album.albumKey) }
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            album.displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (album.relativePath.isNotBlank()) {
                                            Text(
                                                album.relativePath,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Text(
                                        "待传 ${album.pendingCount}/${album.totalCount}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onStartBackup,
                        enabled = !isScanning,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.CloudUpload, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (isScanning) "扫描中..."
                            else if (settings.useAlbumFilter) "备份所选相册"
                            else "开始增量备份"
                        )
                    }

                    if (transferState.isRunning) {
                        FilledTonalButton(onClick = onPauseTransfer) {
                            Icon(Icons.Rounded.Pause, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("暂停")
                        }
                    } else {
                        FilledTonalButton(onClick = onResumeTransfer) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("继续")
                        }
                    }
                }

                OutlinedButton(
                    onClick = onScanOnly,
                    enabled = !isScanning,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("重新扫描相册待同步数量")
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun QuickPickCard(
    modifier: Modifier,
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: Color,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = tint.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.25f))
    ) {
        Column(
            modifier = Modifier.padding(vertical = 14.dp, horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(28.dp)
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return "%.1f MB".format(mb)
    val gb = mb / 1024.0
    return "%.2f GB".format(gb)
}
