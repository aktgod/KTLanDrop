package com.ktlandrop.companion.scanner

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.ktlandrop.companion.data.db.MediaCategory
import com.ktlandrop.companion.data.db.SyncedMediaEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class MediaCandidate(
    val mediaKey: String,
    val contentUri: Uri,
    val fileName: String,
    val category: String,
    val size: Long,
    val takenAtMs: Long,
    val generationModified: Long
)

data class ScanSummary(
    val totalPhotos: Int = 0,
    val pendingPhotos: Int = 0,
    val totalVideos: Int = 0,
    val pendingVideos: Int = 0,
    val totalMusic: Int = 0,
    val pendingMusic: Int = 0,
    val pendingItems: List<MediaCandidate> = emptyList()
)

class MediaScanner(private val context: Context) {

    suspend fun scan(
        includePhotos: Boolean,
        includeVideos: Boolean,
        includeMusic: Boolean,
        syncedMap: Map<String, SyncedMediaEntity>
    ): ScanSummary = withContext(Dispatchers.IO) {
        val pending = mutableListOf<MediaCandidate>()
        var totalPhotos = 0
        var pendingPhotos = 0
        var totalVideos = 0
        var pendingVideos = 0
        var totalMusic = 0
        var pendingMusic = 0

        if (includePhotos) {
            val photos = queryCollection(
                uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                collectionTag = "images",
                category = MediaCategory.PHOTO,
                hasDateTaken = true
            )
            totalPhotos = photos.size
            for (item in photos) {
                if (needsSync(item, syncedMap)) {
                    pendingPhotos++
                    pending.add(item)
                }
            }
        }

        if (includeVideos) {
            val videos = queryCollection(
                uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                collectionTag = "video",
                category = MediaCategory.VIDEO,
                hasDateTaken = true
            )
            totalVideos = videos.size
            for (item in videos) {
                if (needsSync(item, syncedMap)) {
                    pendingVideos++
                    pending.add(item)
                }
            }
        }

        if (includeMusic) {
            val music = queryCollection(
                uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                collectionTag = "audio",
                category = MediaCategory.MUSIC,
                hasDateTaken = false
            )
            totalMusic = music.size
            for (item in music) {
                if (needsSync(item, syncedMap)) {
                    pendingMusic++
                    pending.add(item)
                }
            }
        }

        ScanSummary(
            totalPhotos = totalPhotos,
            pendingPhotos = pendingPhotos,
            totalVideos = totalVideos,
            pendingVideos = pendingVideos,
            totalMusic = totalMusic,
            pendingMusic = pendingMusic,
            pendingItems = pending
        )
    }

    private fun needsSync(
        candidate: MediaCandidate,
        syncedMap: Map<String, SyncedMediaEntity>
    ): Boolean {
        val synced = syncedMap[candidate.mediaKey] ?: return true
        return synced.size != candidate.size || synced.generationModified != candidate.generationModified
    }

    private fun queryCollection(
        uri: Uri,
        collectionTag: String,
        category: String,
        hasDateTaken: Boolean
    ): List<MediaCandidate> {
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.MediaColumns.GENERATION_MODIFIED)
            add(MediaStore.MediaColumns.VOLUME_NAME)
            add(MediaStore.MediaColumns.IS_PENDING)
            if (hasDateTaken) add(MediaStore.MediaColumns.DATE_TAKEN)
        }.toTypedArray()

        val selection = "${MediaStore.MediaColumns.IS_PENDING} = 0 AND ${MediaStore.MediaColumns.SIZE} >= 0"
        val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        val results = mutableListOf<MediaCandidate>()

        val cursor = try {
            context.contentResolver.query(uri, projection, selection, null, sortOrder)
        } catch (_: SecurityException) {
            null
        }

        cursor?.use { c ->
            val idIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val sizeIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val modifiedIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val genIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.GENERATION_MODIFIED)
            val volIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.VOLUME_NAME)
            val takenIdx = if (hasDateTaken) c.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN) else -1

            while (c.moveToNext()) {
                val id = c.getLong(idIdx)
                val name = c.getString(nameIdx)?.takeIf { it.isNotBlank() } ?: "${collectionTag}_$id"
                val size = c.getLong(sizeIdx)
                val modifiedSec = c.getLong(modifiedIdx)
                val gen = c.getLong(genIdx)
                val volume = c.getString(volIdx).orEmpty().ifBlank { "external_primary" }
                val dateTaken = if (takenIdx >= 0) c.getLong(takenIdx) else 0L
                val effectiveTakenMs = if (dateTaken > 0L) dateTaken else modifiedSec * 1000L

                val contentUri = ContentUris.withAppendedId(uri, id)
                val mediaKey = "$volume:$collectionTag:$id"
                results.add(
                    MediaCandidate(
                        mediaKey = mediaKey,
                        contentUri = contentUri,
                        fileName = name,
                        category = category,
                        size = size,
                        takenAtMs = effectiveTakenMs,
                        generationModified = gen
                    )
                )
            }
        }
        return results
    }
}
