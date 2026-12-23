package com.ktlandrop.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ktlandrop.companion.data.CompanionSettings
import com.ktlandrop.companion.scanner.ScanSummary
import com.ktlandrop.companion.transfer.TransferRuntimeState

@Composable
fun BackupScreen(
    settings: CompanionSettings,
    probeState: ConnectionProbeState,
    scanSummary: ScanSummary,
    isScanning: Boolean,
    transferState: TransferRuntimeState,
    hasMediaPermissions: Boolean,
    onRequestPermissions: () -> Unit,
    onProbeConnection: () -> Unit,
    onScanOnly: () -> Unit,
    onStartBackup: () -> Unit,
    onPauseTransfer: () -> Unit,
    onResumeTransfer: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!hasMediaPermissions) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Security,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "需要媒体与通知权限",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "授予照片、视频、音乐与通知权限后，才能扫描相册并在后台断点备份到电脑。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = onRequestPermissions) {
                        Text("一键授权")
                    }
                }
            }
        }

        // Connection status card
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                val connected = probeState.info != null
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (connected) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                            contentDescription = null,
                            tint = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = when {
                                    probeState.probing -> "正在探测电脑连接..."
                                    probeState.info != null -> {
                                        val via = if (probeState.info.isTailscale) "Tailscale" else "局域网"
                                        "${probeState.info.pcName} ($via)"
                                    }
                                    settings.lastPcName.isNotBlank() -> "${settings.lastPcName}（未探测）"
                                    else -> "未连接电脑"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = when {
                                    probeState.info != null ->
                                        "接收目录：${probeState.info.receiveRootName.ifBlank { "未配置" }}"
                                    probeState.error != null -> probeState.error
                                    settings.lanEndpoint.isBlank() && settings.tailscaleEndpoint.isBlank() ->
                                        "请先在设置中填写电脑 IP:端口"
                                    else -> "点击右侧按钮测试连接"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (probeState.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    OutlinedButton(onClick = {
                        if (settings.lanEndpoint.isBlank() && settings.tailscaleEndpoint.isBlank()) {
                            onOpenSettings()
                        } else {
                            onProbeConnection()
                        }
                    }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(if (settings.lanEndpoint.isBlank() && settings.tailscaleEndpoint.isBlank()) "去设置" else "探测")
                    }
                }
            }
        }

        // Active transfer progress card
        if (transferState.isRunning || transferState.lastError != null) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = transferState.statusText,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (transferState.activeEndpointLabel.isNotBlank()) {
                        Text(
                            text = "通道：${transferState.activeEndpointLabel}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    if (transferState.isRunning) {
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
                                style = MaterialTheme.typography.labelSmall
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                    transferState.lastError?.let { err ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        // Media category summary cards
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CategoryStatCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.PhotoLibrary,
                title = "照片",
                pending = scanSummary.pendingPhotos,
                total = scanSummary.totalPhotos,
                enabled = settings.syncPhotos
            )
            CategoryStatCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.VideoLibrary,
                title = "视频",
                pending = scanSummary.pendingVideos,
                total = scanSummary.totalVideos,
                enabled = settings.syncVideos
            )
            CategoryStatCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.MusicNote,
                title = "音乐",
                pending = scanSummary.pendingMusic,
                total = scanSummary.totalMusic,
                enabled = settings.syncMusic
            )
        }

        // Primary actions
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
                Text(if (isScanning) "扫描中..." else "一键增量备份")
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
                    Text("继续队列")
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
            Text("仅扫描待同步数量")
        }

        Text(
            text = "提示：归档路径固定为 Photos/YYYY-MM、Videos/YYYY-MM、Music、Shared；相同 SHA-256 文件在电脑端自动秒传去重。也可以在相册或微信中点「分享 → 发送到电脑 (KTLanDrop)」。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun CategoryStatCard(
    modifier: Modifier,
    icon: ImageVector,
    title: String,
    pending: Int,
    total: Int,
    enabled: Boolean
) {
    Card(modifier = modifier) {
        Column(modifier = Modifier.padding(12.dp)) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
            )
            Spacer(Modifier.height(6.dp))
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
            Text(
                text = if (!enabled) "已关闭" else "待传 $pending",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "共 $total 项",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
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
