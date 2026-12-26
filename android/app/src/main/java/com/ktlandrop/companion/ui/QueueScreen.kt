package com.ktlandrop.companion.ui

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
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.material3.FilterChip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ktlandrop.companion.data.db.MediaCategory
import com.ktlandrop.companion.data.db.TaskStatus
import com.ktlandrop.companion.data.db.TransferTaskEntity

@Composable
fun QueueScreen(
    allTasks: List<TransferTaskEntity>,
    running: Boolean,
    onPause: () -> Unit,
    speedBytesPerSec: Long,
    onRetryAll: () -> Unit,
    onRetryTask: (TransferTaskEntity) -> Unit,
    onDeleteTask: (TransferTaskEntity) -> Unit,
    onClearFinished: () -> Unit
) {
    var tab by remember { mutableIntStateOf(0) }
    val tasks = allTasks.filter { tab == 0 || (it.downloadKey != null) == (tab == 2) }
    val canResume = allTasks.any { it.status != TaskStatus.COMPLETED && it.status != TaskStatus.DUPLICATE }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("全部", "↑ 上传", "↓ 下载").forEachIndexed { index, label ->
                FilterChip(selected = index == tab, onClick = { tab = index }, label = { Text(label) })
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "共 ${tasks.size} 个任务",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row {
                if (running) {
                    TextButton(onClick = onPause) { Text("暂停全部") }
                } else if (canResume) {
                    TextButton(onClick = onRetryAll) {
                        Text("继续全部")
                    }
                }
                TextButton(onClick = onClearFinished) {
                    Text("清理已完成")
                }
            }
        }

        if (tasks.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "传输队列为空",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(tasks, key = { it.id }) { task ->
                    TaskRowCard(
                        task = task,
                        liveSpeed = if (task.status in listOf(TaskStatus.UPLOADING, TaskStatus.DOWNLOADING)) speedBytesPerSec else 0L,
                        onRetry = { onRetryTask(task) },
                        onDelete = { onDeleteTask(task) }
                    )
                }
            }
        }
    }
}

@Composable
private fun TaskRowCard(
    task: TransferTaskEntity,
    liveSpeed: Long,
    onRetry: () -> Unit,
    onDelete: () -> Unit
) {
    val icon = when (task.category) {
        MediaCategory.PHOTO -> Icons.Rounded.Image
        MediaCategory.VIDEO -> Icons.Rounded.Videocam
        MediaCategory.MUSIC -> Icons.Rounded.AudioFile
        else -> Icons.AutoMirrored.Rounded.InsertDriveFile
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.fileName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val speedSuffix = if (liveSpeed > 0L) " · ${formatBytes(liveSpeed)}/s" else ""
                    Text(
                        text = (if (task.downloadKey != null) "↓ " else "↑ ") + "${statusLabel(task.status)} · ${formatBytes(task.size)}$speedSuffix",
                        style = MaterialTheme.typography.bodySmall,
                        color = when (task.status) {
                            TaskStatus.FAILED -> MaterialTheme.colorScheme.error
                            TaskStatus.COMPLETED, TaskStatus.DUPLICATE -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }

                if (task.status == TaskStatus.FAILED || task.status == TaskStatus.PAUSED) {
                    IconButton(onClick = onRetry) {
                        Icon(Icons.Rounded.Replay, contentDescription = "重试")
                    }
                }
                if (task.status !in listOf(TaskStatus.UPLOADING, TaskStatus.DOWNLOADING, TaskStatus.HASHING, TaskStatus.QUEUED)) {
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "移除")
                    }
                }
            }

            if (task.size > 0L && task.status !in listOf(TaskStatus.COMPLETED, TaskStatus.DUPLICATE) && task.receivedBytes > 0L) {
                Spacer(Modifier.height(6.dp))
                val progress = (task.receivedBytes.toFloat() / task.size.toFloat()).coerceIn(0f, 1f)
                Text("${formatBytes(task.receivedBytes)} · ${(progress * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (!task.remoteRelativePath.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "→ ${task.remoteRelativePath}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (!task.errorMessage.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = task.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

private fun statusLabel(status: String): String = when (status) {
    TaskStatus.QUEUED -> "等待中"
    TaskStatus.HASHING -> "校验指纹"
    TaskStatus.DOWNLOADING -> "下载中"
    TaskStatus.UPLOADING -> "上传中"
    TaskStatus.COMPLETED -> "已完成"
    TaskStatus.DUPLICATE -> "秒传（已去重）"
    TaskStatus.PAUSED -> "已暂停"
    TaskStatus.FAILED -> "失败"
    else -> status
}
