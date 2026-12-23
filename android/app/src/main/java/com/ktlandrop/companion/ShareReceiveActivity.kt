package com.ktlandrop.companion

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.ktlandrop.companion.data.db.MediaCategory
import com.ktlandrop.companion.data.db.TaskStatus
import com.ktlandrop.companion.data.db.TransferTaskEntity
import com.ktlandrop.companion.transfer.TransferScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class ShareReceiveActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris = extractContentUris(intent)
        if (uris.isEmpty()) {
            Toast.makeText(this, "未找到可发送的合法分享文件", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val app = application as KTLanDropApp
        lifecycleScope.launch {
            try {
                val settings = app.settingsRepository.current()
                val count = withContext(Dispatchers.IO) {
                    enqueueSharedUris(app, uris, settings.lastPcId, settings.lastLibraryId)
                }
                if (count > 0) {
                    val scheduled = TransferScheduler.start(this@ShareReceiveActivity, settings.wifiOnly)
                    val tip = if (scheduled) {
                        "已加入 $count 个文件到 KTLanDrop 传输队列"
                    } else {
                        "已加入 $count 个文件，请打开 KTLanDrop 点击继续队列"
                    }
                    Toast.makeText(this@ShareReceiveActivity, tip, Toast.LENGTH_SHORT).show()
                    startActivity(Intent(this@ShareReceiveActivity, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    })
                } else {
                    Toast.makeText(this@ShareReceiveActivity, "读取分享文件失败", Toast.LENGTH_SHORT).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Toast.makeText(
                    this@ShareReceiveActivity,
                    "处理分享文件出错：${t.message ?: "未知错误"}",
                    Toast.LENGTH_SHORT
                ).show()
            } finally {
                finish()
            }
        }
    }

    private fun extractContentUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        val raw = when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                if (uri != null) listOf(uri) else emptyList()
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            }
            else -> emptyList()
        }
        // Only accept content:// URIs from external share intents to prevent arbitrary file:// read
        return raw.filter { it.scheme.equals("content", ignoreCase = true) }
    }

    private suspend fun enqueueSharedUris(
        app: KTLanDropApp,
        uris: List<Uri>,
        targetPcId: String,
        targetLibraryId: String
    ): Int {
        val inboxDir = File(cacheDir, "shared_inbox").apply { mkdirs() }
        val dao = app.database.transferTaskDao()
        var added = 0
        for (uri in uris) {
            val displayName = queryDisplayName(uri) ?: "shared_${System.currentTimeMillis()}.bin"
            val safeName = sanitizeFileName(displayName)
            val cacheFile = File(inboxDir, "${UUID.randomUUID()}_$safeName")
            val copied = runCatching {
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(cacheFile).use { output ->
                        input.copyTo(output, 128 * 1024)
                    }
                } ?: return@runCatching false
                true
            }.getOrDefault(false)

            if (!copied || !cacheFile.exists()) {
                runCatching { cacheFile.delete() }
                continue
            }

            val task = TransferTaskEntity(
                mediaKey = "shared:${UUID.randomUUID()}",
                contentUri = Uri.fromFile(cacheFile).toString(),
                fileName = safeName,
                category = MediaCategory.SHARED,
                size = cacheFile.length(),
                takenAtMs = System.currentTimeMillis(),
                generationModified = 0L,
                targetPcId = targetPcId.ifBlank { null },
                targetLibraryId = targetLibraryId.ifBlank { null },
                status = TaskStatus.QUEUED
            )
            dao.upsert(task)
            added++
        }
        return added
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().trimEnd('.')
        val bounded = if (cleaned.length > 120) cleaned.take(120) else cleaned
        return bounded.ifBlank { "shared_file.bin" }
    }
}
