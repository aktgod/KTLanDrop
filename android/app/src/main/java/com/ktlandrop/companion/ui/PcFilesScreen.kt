package com.ktlandrop.companion.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ktlandrop.companion.network.PcFileItem
import com.ktlandrop.companion.network.PcQuickShareItem
import com.ktlandrop.companion.transfer.PcDownloadState

@Composable
fun PcFilesScreen(
    browserState: PcBrowserState,
    downloadState: PcDownloadState,
    onLoadDirectory: (String) -> Unit,
    onLoadQuickShares: () -> Unit,
    onDownloadFile: (PcFileItem) -> Unit,
    onDownloadQuickShare: (PcQuickShareItem) -> Unit
) {
    LaunchedEffect(Unit) {
        if (browserState.files.isEmpty() && browserState.quickShares.isEmpty() && !browserState.loading) {
            onLoadDirectory("")
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Mode switch + refresh
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = !browserState.showingQuickShares,
                onClick = { onLoadDirectory(browserState.currentDir) },
                label = { Text("共享目录") }
            )
            FilterChip(
                selected = browserState.showingQuickShares,
                onClick = onLoadQuickShares,
                label = { Text("快捷分享") }
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = {
                if (browserState.showingQuickShares) onLoadQuickShares()
                else onLoadDirectory(browserState.currentDir)
            }) {
                Icon(Icons.Rounded.Refresh, contentDescription = "刷新")
            }
        }

        // Download progress banner
        if (downloadState.isDownloading || downloadState.statusText.isNotBlank() || downloadState.error != null) {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = downloadState.error ?: downloadState.statusText,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (downloadState.error != null) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (downloadState.isDownloading && downloadState.speedBytesPerSec > 0L) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "${formatBytes(downloadState.speedBytesPerSec)}/s",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    if (downloadState.isDownloading) {
                        Spacer(Modifier.height(6.dp))
                        if (downloadState.totalBytes > 0L) {
                            val progress = (downloadState.downloadedBytes.toFloat() /
                                downloadState.totalBytes.toFloat()).coerceIn(0f, 1f)
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }

        // Breadcrumb bar for shared directory
        if (!browserState.showingQuickShares && browserState.currentDir.isNotBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = {
                    val parent = browserState.currentDir.substringBeforeLast('/', "")
                    onLoadDirectory(parent)
                }) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "返回上级")
                }
                Text(
                    text = "/${browserState.currentDir}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        when {
            browserState.loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            browserState.error != null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = browserState.error,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            browserState.showingQuickShares -> {
                if (browserState.quickShares.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "电脑端暂无快捷分享文件",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(browserState.quickShares, key = { it.id }) { item ->
                            PcItemRow(
                                name = item.name,
                                subtitle = formatBytes(item.size),
                                isDir = false,
                                onClick = { onDownloadQuickShare(item) }
                            )
                        }
                    }
                }
            }
            else -> {
                if (browserState.files.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "当前目录为空",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(browserState.files, key = { it.path }) { item ->
                            PcItemRow(
                                name = item.name,
                                subtitle = if (item.isDir) "文件夹" else formatBytes(item.size),
                                isDir = item.isDir,
                                onClick = {
                                    if (item.isDir) onLoadDirectory(item.path)
                                    else onDownloadFile(item)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PcItemRow(
    name: String,
    subtitle: String,
    isDir: Boolean,
    onClick: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isDir) Icons.Rounded.Folder else Icons.Rounded.InsertDriveFile,
                contentDescription = null,
                tint = if (isDir) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!isDir) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = "下载到手机",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
