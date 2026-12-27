package com.ktlandrop.companion.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ktlandrop.companion.network.PcFileItem
import androidx.compose.runtime.*
import androidx.compose.material3.TextButton
import androidx.compose.material3.Checkbox
import androidx.activity.compose.BackHandler

internal val VIDEO_EXTS = setOf("mp4", "mkv", "webm", "mov", "m4v", "avi", "ts")
private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
private val COMIC_EXTS = setOf("zip", "cbz")
private val AUDIO_EXTS = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus")

private fun extOf(name: String): String = name.substringAfterLast('.', "").lowercase()

enum class PcFilesSection {
    FILES,
    QUICK_SHARES,
    MESSAGES
}

@Composable
fun PcFilesScreen(
    browserState: PcBrowserState,
    messagesState: MessagesUiState,
    section: PcFilesSection = PcFilesSection.FILES,
    onSectionChange: (PcFilesSection) -> Unit = {},
    selecting: Boolean = false,
    onSelectingChange: (Boolean) -> Unit = {},
    onLoadDirectory: (String) -> Unit,
    onLoadQuickShares: () -> Unit,
    onPollMessages: (Boolean) -> Unit,
    onSendMessage: (String) -> Unit,
    onOpenVideo: (endpoint: String, key: String, title: String, isQuickShare: Boolean) -> Unit,
    onOpenComic: (endpoint: String, relPath: String) -> Unit,
    onOpenImage: (endpoint: String, key: String, title: String, isQuickShare: Boolean) -> Unit,
    recycling: Boolean,
    authorized: Boolean,
    onRecycle: (PcFileItem, String) -> Unit,
    onDownload: (List<PcFileItem>, Boolean) -> Unit
) {
    val quick = section == PcFilesSection.QUICK_SHARES
    val files = remember(browserState, quick) {
        if (quick) browserState.quickShares.map { PcFileItem(it.name, it.id, false, it.size) }
        else browserState.files.filterNot { it.isDir }
    }
    val selected = remember(browserState, section) { mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(browserState.currentDir, section) {
        selected.clear()
        if (selecting) onSelectingChange(false)
    }
    var pending by remember(browserState) { mutableStateOf<PcFileItem?>(null) }
    pending?.let { file ->
        RecycleDialog(file, authorized, recycling, dismiss = { pending = null }, onRecycle = onRecycle)
    }
    BackHandler(enabled = selecting) {
        onSelectingChange(false)
        selected.clear()
    }
    LaunchedEffect(section) {
        when (section) {
            PcFilesSection.FILES -> {
                if (browserState.files.isEmpty() && !browserState.loading) {
                    onLoadDirectory(browserState.currentDir)
                }
            }
            PcFilesSection.QUICK_SHARES -> {
                if (browserState.quickShares.isEmpty() && !browserState.loading) {
                    onLoadQuickShares()
                }
            }
            PcFilesSection.MESSAGES -> Unit
        }
    }

    val hasComicContentInDir = section == PcFilesSection.FILES && browserState.files.any { f ->
        !f.isDir && (extOf(f.name) in IMAGE_EXTS || extOf(f.name) in COMIC_EXTS)
    }
    val showComicButton = !selecting && hasComicContentInDir &&
        browserState.activeEndpoint.isNotBlank() && browserState.currentDir.isNotBlank()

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
                selected = section == PcFilesSection.FILES,
                onClick = {
                    onSectionChange(PcFilesSection.FILES)
                    onLoadDirectory(browserState.currentDir)
                },
                label = { Text("共享目录", maxLines = 1, softWrap = false) }
            )
            FilterChip(
                selected = section == PcFilesSection.QUICK_SHARES,
                onClick = {
                    onSectionChange(PcFilesSection.QUICK_SHARES)
                    onLoadQuickShares()
                },
                label = { Text("快捷分享", maxLines = 1, softWrap = false) }
            )
            FilterChip(
                selected = section == PcFilesSection.MESSAGES,
                onClick = { onSectionChange(PcFilesSection.MESSAGES) },
                label = { Text("文本互传", maxLines = 1, softWrap = false) }
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = {
                when (section) {
                    PcFilesSection.FILES -> onLoadDirectory(browserState.currentDir)
                    PcFilesSection.QUICK_SHARES -> onLoadQuickShares()
                    PcFilesSection.MESSAGES -> onPollMessages(false)
                }
            }) {
                Icon(Icons.Rounded.Refresh, contentDescription = "刷新")
            }
        }

        if (section == PcFilesSection.MESSAGES) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                MessagesScreen(
                    state = messagesState,
                    onPoll = onPollMessages,
                    onSend = onSendMessage
                )
            }
            return
        }

        if (selecting) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onSelectingChange(false); selected.clear() }) { Text("取消") }
                TextButton(onClick = {
                    if (selected.size == files.size) selected.clear()
                    else files.forEach { selected[it.path] = true }
                }) { Text(if (selected.size == files.size) "取消全选" else "全选") }
                Spacer(Modifier.weight(1f))
                FilledTonalButton(enabled = selected.isNotEmpty(), onClick = {
                    onDownload(files.filter { it.path in selected }, quick)
                    onSelectingChange(false)
                    selected.clear()
                }) { Text("下载 · ${selected.size}") }
            }
        } else if (showComicButton) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(
                    onClick = { onOpenComic(browserState.activeEndpoint, browserState.currentDir) },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("漫画阅读", maxLines = 1, softWrap = false)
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
                                selection = if (selecting) selected else null,
                                itemKey = item.id,
                                onPrimaryClick = {
                                    when {
                                        ep.isNotBlank() && (ext in VIDEO_EXTS || ext in AUDIO_EXTS) ->
                                            onOpenVideo(ep, item.id, item.name, true)
                                        ep.isNotBlank() && ext in IMAGE_EXTS ->
                                            onOpenImage(ep, item.id, item.name, true)
                                        else -> onDownload(listOf(PcFileItem(item.name, item.id, false, item.size)), true)
                                    }
                                },
                                onDownloadClick = { onDownload(listOf(PcFileItem(item.name, item.id, false, item.size)), true) }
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
                                selection = if (selecting) selected else null,
                                itemKey = item.path,
                                onRecycleClick = if (!item.isDir && !browserState.loading && !recycling &&
                                    item.recycleRevision.isNotEmpty()) ({ pending = item }) else null,
                                onPrimaryClick = {
                                    when {
                                        item.isDir -> onLoadDirectory(item.path)
                                        ep.isNotBlank() && ext in COMIC_EXTS -> onOpenComic(ep, item.path)
                                        ep.isNotBlank() && (ext in VIDEO_EXTS || ext in AUDIO_EXTS) ->
                                            onOpenVideo(ep, item.path, item.name, false)
                                        ep.isNotBlank() && ext in IMAGE_EXTS ->
                                            onOpenImage(ep, item.path, item.name, false)
                                        else -> onDownload(listOf(item), false)
                                    }
                                },
                                onDownloadClick = { onDownload(listOf(item), false) }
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
    selection: MutableMap<String, Boolean>?,
    itemKey: String,
    onPrimaryClick: () -> Unit,
    onRecycleClick: (() -> Unit)? = null,
    onDownloadClick: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = selection == null || !isDir) {
                if (selection == null) onPrimaryClick()
                else if (selection.remove(itemKey) == null) selection[itemKey] = true
            }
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
            if (!isDir && selection != null) {
                Checkbox(checked = itemKey in selection, onCheckedChange = null)
            } else if (!isDir) {
                if (onRecycleClick != null) {
                    var menu by remember(itemKey) { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Rounded.MoreVert, "更多文件操作")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("移入电脑回收站", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null) },
                                onClick = { menu = false; onRecycleClick() })
                        }
                    }
                }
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

@Composable
internal fun RecycleDialog(
    file: PcFileItem,
    authorized: Boolean,
    recycling: Boolean,
    comicSummary: String? = null,
    dismiss: () -> Unit,
    onRecycle: (PcFileItem, String) -> Unit
) {
    var code by remember(file) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { dismiss() },
        title = { Text(if (file.isDir) "回收整本漫画？" else "移入电脑回收站？") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (comicSummary != null) Text("《${file.name}》 · $comicSummary")
                Text(file.path, style = MaterialTheme.typography.titleMedium)
                Text(if (file.isDir) "${formatBytes(file.size)} · 将把此目录的全部章节、封面和元数据一起移入电脑回收站。还原后可继续阅读。"
                    else "${formatBytes(file.size)} · 可在 Windows 回收站还原，手机上的副本不受影响。")
                if (!authorized) {
                    Text("首次使用请右键电脑托盘 KTLanDrop 图标，选择「手机回收文件 · 获取配对码」。配对后长期有效，可在电脑撤销。请在可信网络配对。")
                    OutlinedTextField(value = code,
                        onValueChange = { code = it.filter { c -> c in '0'..'9' }.take(8) },
                        label = { Text("8 位一次性配对码") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !recycling && (authorized || code.length == 8), onClick = {
                dismiss()
                onRecycle(file, code)
            }) { Text(if (authorized) "移入回收站" else "配对并回收", color = if (authorized || code.length == 8) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant) }
        },
        dismissButton = { TextButton(onClick = { dismiss() }) { Text("取消") } }
    )
}
