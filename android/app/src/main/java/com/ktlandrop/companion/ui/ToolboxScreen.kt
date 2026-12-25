package com.ktlandrop.companion.ui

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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ktlandrop.companion.data.CompanionSettings
import com.ktlandrop.companion.data.CustomWebTool

@Composable
fun ToolboxScreen(
    settings: CompanionSettings,
    onOpenMessages: () -> Unit,
    onOpenNezha: () -> Unit,
    onOpenNezhaConfig: () -> Unit,
    onOpenCustomTool: (CustomWebTool) -> Unit,
    onAddCustomTool: (title: String, url: String, useCfAccess: Boolean) -> Unit,
    onDeleteCustomTool: (String) -> Unit
) {
    var showAddDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            "内置工具",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // 1. Nezha v1 VPS Monitor card
        ToolEntryCard(
            icon = Icons.Rounded.Dns,
            tint = Color(0xFF0EA5E9),
            title = "哪吒 v1 · VPS 状态监控",
            subtitle = when {
                settings.nezhaUrl.isBlank() -> "尚未配置域名，点击去设置哪吒地址与 Cloudflare Token"
                settings.cfAccessClientId.isNotBlank() -> "${settings.nezhaUrl}（已启用 CF Service Token 免登）"
                else -> settings.nezhaUrl
            },
            actionText = if (settings.nezhaUrl.isBlank()) "去配置" else "打开面板",
            onClick = {
                if (settings.nezhaUrl.isBlank()) onOpenNezhaConfig() else onOpenNezha()
            },
            trailingAction = {
                IconButton(onClick = onOpenNezhaConfig) {
                    Icon(Icons.Rounded.Settings, contentDescription = "配置哪吒")
                }
            }
        )

        // 2. Text Transfer card
        ToolEntryCard(
            icon = Icons.AutoMirrored.Rounded.Chat,
            tint = Color(0xFF10B981),
            title = "局域网 / 远程文本互传",
            subtitle = "与电脑双向互发文字、链接、验证码，不覆盖电脑剪贴板",
            actionText = "进入",
            onClick = onOpenMessages
        )

        Spacer(Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "自定义扩展（全屏 Web 工具）",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(onClick = { showAddDialog = true }) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("添加服务")
            }
        }

        if (settings.customWebTools.isEmpty()) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        "以后部署了新的自托管服务（如 Alist、下载器、NAS、面板等），点右上角「添加服务」填上网址就能直接变成无地址栏的 App 内模块。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onClick = { showAddDialog = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("添加自定义服务")
                    }
                }
            }
        } else {
            settings.customWebTools.forEach { tool ->
                ToolEntryCard(
                    icon = Icons.Rounded.Language,
                    tint = Color(0xFF8B5CF6),
                    title = tool.title,
                    subtitle = tool.url + if (tool.useCfAccess) " · CF Token" else "",
                    actionText = "打开",
                    onClick = { onOpenCustomTool(tool) },
                    trailingAction = {
                        IconButton(onClick = { onDeleteCustomTool(tool.id) }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除")
                        }
                    }
                )
            }
        }
    }

    if (showAddDialog) {
        var title by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        var useCf by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("添加自定义全屏服务") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("名称") },
                        placeholder = { Text("例如 Alist / qBittorrent") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("网址") },
                        placeholder = { Text("https://...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { useCf = !useCf }
                    ) {
                        Checkbox(checked = useCf, onCheckedChange = { useCf = it })
                        Text("复用已配置的 Cloudflare Service Token", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = title.isNotBlank() && url.isNotBlank(),
                    onClick = {
                        onAddCustomTool(title.trim(), url.trim(), useCf)
                        showAddDialog = false
                    }
                ) {
                    Text("添加")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun ToolEntryCard(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    actionText: String,
    onClick: () -> Unit,
    trailingAction: (@Composable () -> Unit)? = null
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = tint.copy(alpha = 0.14f),
                modifier = Modifier.size(46.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.padding(10.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (trailingAction != null) {
                trailingAction()
            } else {
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(onClick = onClick) {
                    Text(actionText)
                }
            }
        }
    }
}
