package com.ktlandrop.companion.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object TaskStatus {
    const val QUEUED = "queued"
    const val HASHING = "hashing"
    const val DOWNLOADING = "downloading"
    const val UPLOADING = "uploading"
    const val COMPLETED = "completed"
    const val DUPLICATE = "duplicate"
    const val FAILED = "failed"
    const val PAUSED = "paused"
}

object MediaCategory {
    const val PHOTO = "photo"
    const val VIDEO = "video"
    const val MUSIC = "music"
    const val SHARED = "shared"
}

@Entity(
    tableName = "synced_media",
    primaryKeys = ["pcId", "libraryId", "mediaKey"],
    indices = [Index(value = ["pcId", "libraryId", "category"])]
)
data class SyncedMediaEntity(
    val pcId: String,
    val libraryId: String,
    val mediaKey: String,
    val category: String,
    val fileName: String,
    val size: Long,
    val generationModified: Long,
    val sha256: String,
    val remoteRelativePath: String,
    val syncedAtMs: Long
)

@Entity(
    tableName = "transfer_tasks",
    indices = [
        Index(value = ["status"]),
        Index(value = ["mediaKey"], unique = true)
    ]
)
data class TransferTaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mediaKey: String,
    val contentUri: String,
    val fileName: String,
    val category: String,
    val size: Long,
    val takenAtMs: Long,
    val generationModified: Long,
    val sha256: String? = null,
    val downloadKey: String? = null,
    @androidx.room.ColumnInfo(defaultValue = "0") val quickShare: Boolean = false,
    val uploadId: String? = null,
    val targetPcId: String? = null,
    val targetLibraryId: String? = null,
    val receivedBytes: Long = 0,
    val status: String = TaskStatus.QUEUED,
    val remoteRelativePath: String? = null,
    val errorMessage: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis()
)
