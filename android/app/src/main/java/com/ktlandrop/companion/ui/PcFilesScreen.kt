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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ktlandrop.companion.network.PcFileItem
import com.ktlandrop.companion.network.PcQuickShareItem
import com.ktlandrop.companion.transfer.PcDownloadState

private val VIDEO_EXTS = setOf("mp4", "mkv", "webm", "mov", "m4v", "avi", "ts")
private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
private val COMIC_EXTS = setOf("zip", "cbz")
private val AUDIO_EXTS = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus")

private fun extOf(name: String): String = name.substringAfterLast('.', "").lowercase()

@Composable
fun PcFilesScreen(
    browserState: PcBrowserState,
    downloadState: PcDownloadState,
    onLoadDirectory: (String) -> Unit,
    onLoadQuickShares: () -> Unit,
    onOpenVideo: (endpoint: String, key: String, title: String, isQuickShare: Boolean) -> Unit,
    onOpenComic: (endpoint: String, relPath: String) -> Unit,
    onOpenImage: (endpoint: String, key: String, title: String, isQuickShare: Boolean) -> Unit,
    onDownloadFile: (PcFileItem) -> Unit,
    onDownloadQuickShare: (PcQuickShareItem) -> Unit
) {
    LaunchedEffect(Unit) {
        if (browserState.files.isEmpty() && browserState.quickShares.isEmpty() && !browserState.loading) {
            onLoadDirectory("")
        }
    }

    val hasComicContentInDir = !browserState.showingQuickShares && browserState.files.any { f ->
        !f.isDir && (extOf(f.name) in IMAGE_EXTS || extOf(f.name) in COMIC_EXTS)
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
            if (hasComicContentInDir && browserState.activeEndpoint.isNotBlank() && browserState.currentDir.isNotBlank()) {
                FilledTonalButton(
                    onClick = { onOpenComic(browserState.activeEndpoint, browserState.currentDir) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("漫画阅读")
                }
            }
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
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回上级")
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
                        Text("电脑端暂无快捷分享文件", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(browserState.quickShares, key = { it.id }) { item ->
                            val ext = extOf(item.name)
                            val ep = browserState.activeEndpoint
                            PcItemRow(
                                name = item.name,
                                subtitle = buildSubtitle(false, ext, item.size),
                                icon = iconFor(false, ext),
                                iconTint = tintFor(false, ext),
                                isDir = false,
                                onPrimaryClick = {
                                    when {
                                        ep.isNotBlank() && (ext in VIDEO_EXTS || ext in AUDIO_EXTS) ->
                                            onOpenVideo(ep, item.id, item.name, true)
                                        ep.isNotBlank() && ext in IMAGE_EXTS ->
                                            onOpenImage(ep, item.id, item.name, true)
                                        else -> onDownloadQuickShare(item)
                                    }
                                },
                                onDownloadClick = { onDownloadQuickShare(item) }
                            )
                        }
                    }
                }
            }
            else -> {
                if (browserState.files.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("当前目录为空", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(browserState.files, key = { it.path }) { item ->
                            val ext = extOf(item.name)
                            val ep = browserState.activeEndpoint
                            PcItemRow(
                                name = item.name,
                                subtitle = buildSubtitle(item.isDir, ext, item.size),
                                icon = iconFor(item.isDir, ext),
                                iconTint = tintFor(item.isDir, ext),
                                isDir = item.isDir,
                                onPrimaryClick = {
                                    when {
                                        item.isDir -> onLoadDirectory(item.path)
                                        ep.isNotBlank() && ext in COMIC_EXTS -> onOpenComic(ep, item.path)
                                        ep.isNotBlank() && (ext in VIDEO_EXTS || ext in AUDIO_EXTS) ->
                                            onOpenVideo(ep, item.path, item.name, false)
                                        ep.isNotBlank() && ext in IMAGE_EXTS ->
                                            onOpenImage(ep, item.path, item.name, false)
                                        else -> onDownloadFile(item)
                                    }
                                },
                                onDownloadClick = { onDownloadFile(item) }
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun iconFor(isDir: Boolean, ext: String): ImageVector = when {
    isDir -> Icons.Rounded.Folder
    ext in VIDEO_EXTS -> Icons.Rounded.Movie
    ext in COMIC_EXTS -> Icons.AutoMirrored.Rounded.MenuBook
    ext in IMAGE_EXTS -> Icons.Rounded.Image
    ext in AUDIO_EXTS -> Icons.Rounded.MusicNote
    else -> Icons.AutoMirrored.Rounded.InsertDriveFile
}

private fun tintFor(isDir: Boolean, ext: String): Color = when {
    isDir -> Color(0xFF2563EB)
    ext in VIDEO_EXTS -> Color(0xFF7C3AED)
    ext in COMIC_EXTS -> Color(0xFFEA580C)
    ext in IMAGE_EXTS -> Color(0xFF059669)
    ext in AUDIO_EXTS -> Color(0xFF0284C7)
    else -> Color(0xFF64748B)
}

private fun buildSubtitle(isDir: Boolean, ext: String, size: Long): String {
    if (isDir) return "文件夹"
    val tag = when {
        ext in VIDEO_EXTS -> "点击原生播放 · "
        ext in COMIC_EXTS -> "点击阅读漫画 · "
        ext in IMAGE_EXTS -> "点击大图预览 · "
        ext in AUDIO_EXTS -> "点击播放音频 · "
        else -> ""
    }
    return "$tag${formatBytes(size)}"
}

@Composable
private fun PcItemRow(
    name: String,
    subtitle: String,
    icon: ImageVector,
    iconTint: Color,
    isDir: Boolean,
    onPrimaryClick: () -> Unit,
    onDownloadClick: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPrimaryClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint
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
                IconButton(onClick = onDownloadClick) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = "下载到手机",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}
