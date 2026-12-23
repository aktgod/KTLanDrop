package com.ktlandrop.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ktlandrop.companion.data.CompanionSettings
import com.ktlandrop.companion.data.ConnectionMode

@Composable
fun SettingsScreen(
    settings: CompanionSettings,
    probeState: ConnectionProbeState,
    onSaveEndpoints: (lan: String, tailscale: String, mode: ConnectionMode) -> Unit,
    onSaveSyncOptions: (photos: Boolean, videos: Boolean, music: Boolean, wifiOnly: Boolean) -> Unit
) {
    var lan by remember { mutableStateOf(settings.lanEndpoint) }
    var tailscale by remember { mutableStateOf(settings.tailscaleEndpoint) }
    var mode by remember { mutableStateOf(settings.connectionMode) }

    LaunchedEffect(settings.lanEndpoint, settings.tailscaleEndpoint, settings.connectionMode) {
        lan = settings.lanEndpoint
        tailscale = settings.tailscaleEndpoint
        mode = settings.connectionMode
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "电脑端连接地址（免密直连）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = lan,
                    onValueChange = { lan = it },
                    label = { Text("局域网地址") },
                    placeholder = { Text("例如 192.168.1.100:8889") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = tailscale,
                    onValueChange = { tailscale = it },
                    label = { Text("Tailscale 远程地址") },
                    placeholder = { Text("例如 100.x.x.x:8889") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    "连接策略",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 4.dp)
                )
                ConnectionMode.entries.forEach { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = mode == item,
                            onClick = { mode = item }
                        )
                        Text(item.label, style = MaterialTheme.typography.bodyMedium)
                    }
                }

                Button(
                    onClick = { onSaveEndpoints(lan, tailscale, mode) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("保存并测试连接")
                }

                probeState.info?.let { info ->
                    Text(
                        text = "已连接：${info.pcName} · 接收目录「${info.receiveRootName}」· 分片 ${info.chunkSizeBytes / 1024 / 1024} MiB",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                probeState.error?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "备份内容与网络限制",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                ToggleRow("同步照片（Photos/YYYY-MM）", settings.syncPhotos) {
                    onSaveSyncOptions(it, settings.syncVideos, settings.syncMusic, settings.wifiOnly)
                }
                ToggleRow("同步视频（Videos/YYYY-MM）", settings.syncVideos) {
                    onSaveSyncOptions(settings.syncPhotos, it, settings.syncMusic, settings.wifiOnly)
                }
                ToggleRow("同步音乐（Music/）", settings.syncMusic) {
                    onSaveSyncOptions(settings.syncPhotos, settings.syncVideos, it, settings.wifiOnly)
                }
                ToggleRow("仅在 Wi-Fi 下执行后台同步", settings.wifiOnly) {
                    onSaveSyncOptions(settings.syncPhotos, settings.syncVideos, settings.syncMusic, it)
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
