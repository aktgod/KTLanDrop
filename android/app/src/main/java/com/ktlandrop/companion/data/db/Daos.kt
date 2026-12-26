package com.ktlandrop.companion.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SyncedMediaDao {
    @Query("SELECT * FROM synced_media WHERE pcId = :pcId AND libraryId = :libraryId")
    suspend fun listForLibrary(pcId: String, libraryId: String): List<SyncedMediaEntity>

    @Query("SELECT COUNT(*) FROM synced_media WHERE pcId = :pcId AND libraryId = :libraryId AND category = :category")
    fun countByCategoryFlow(pcId: String, libraryId: String, category: String): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SyncedMediaEntity)
}

@Dao
interface TransferTaskDao {
    @Query("SELECT * FROM transfer_tasks ORDER BY CASE status WHEN 'downloading' THEN 0 WHEN 'uploading' THEN 0 WHEN 'hashing' THEN 1 WHEN 'queued' THEN 2 WHEN 'paused' THEN 3 WHEN 'failed' THEN 4 ELSE 5 END, updatedAtMs DESC")
    fun observeAll(): Flow<List<TransferTaskEntity>>

    @Query("SELECT * FROM transfer_tasks WHERE status IN ('queued', 'hashing', 'uploading', 'downloading') ORDER BY id ASC LIMIT 1")
    suspend fun nextPending(): TransferTaskEntity?

    @Query("SELECT COUNT(*) FROM transfer_tasks WHERE status IN ('queued', 'hashing', 'uploading', 'downloading')")
    fun observeActiveCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM transfer_tasks WHERE status IN ('queued', 'hashing', 'uploading', 'downloading')")
    suspend fun countActive(): Int

    @Query("SELECT * FROM transfer_tasks")
    suspend fun listAllOnce(): List<TransferTaskEntity>

    @Query("SELECT * FROM transfer_tasks WHERE mediaKey = :mediaKey LIMIT 1")
    suspend fun findByMediaKey(mediaKey: String): TransferTaskEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(task: TransferTaskEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: TransferTaskEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tasks: List<TransferTaskEntity>)

    @Query("UPDATE transfer_tasks SET status = :status, errorMessage = :error, updatedAtMs = :now WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String, error: String? = null, now: Long = System.currentTimeMillis())

    @Query("UPDATE transfer_tasks SET sha256 = :sha256, status = :status, updatedAtMs = :now WHERE id = :id")
    suspend fun updateHash(id: Long, sha256: String, status: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE transfer_tasks SET uploadId = :uploadId, targetPcId = :pcId, targetLibraryId = :libraryId, receivedBytes = :receivedBytes, status = :status, errorMessage = NULL, updatedAtMs = :now WHERE id = :id")
    suspend fun updateUploadSession(
        id: Long,
        uploadId: String,
        pcId: String,
        libraryId: String,
        receivedBytes: Long,
        status: String,
        now: Long = System.currentTimeMillis()
    )

    @Query("UPDATE transfer_tasks SET receivedBytes = :receivedBytes, updatedAtMs = :now WHERE id = :id")
    suspend fun updateProgress(id: Long, receivedBytes: Long, now: Long = System.currentTimeMillis())

    @Query("UPDATE transfer_tasks SET status = :status, receivedBytes = size, remoteRelativePath = :relativePath, errorMessage = NULL, updatedAtMs = :now WHERE id = :id")
    suspend fun markFinished(id: Long, status: String, relativePath: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE transfer_tasks SET status = 'queued', errorMessage = NULL, updatedAtMs = :now WHERE status IN ('failed', 'paused')")
    suspend fun requeueFailedAndPaused(now: Long = System.currentTimeMillis())

    @Query("UPDATE transfer_tasks SET status = 'paused', updatedAtMs = :now WHERE status IN ('queued', 'hashing', 'uploading', 'downloading')")
    suspend fun pauseAllActive(now: Long = System.currentTimeMillis())

    @Query("DELETE FROM transfer_tasks WHERE status IN ('completed', 'duplicate')")
    suspend fun clearFinished()

    @Query("UPDATE transfer_tasks SET sha256 = NULL, uploadId = NULL, receivedBytes = 0, status = 'failed', errorMessage = :error, updatedAtMs = :now WHERE id = :id")
    suspend fun resetAfterCorruption(id: Long, error: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE transfer_tasks SET contentUri = :uri, receivedBytes = 0 WHERE id = :id")
    suspend fun attachDownload(id: Long, uri: String)

    @androidx.room.Transaction
    suspend fun enqueueDownloads(batch: List<TransferTaskEntity>): Int {
        var added = 0
        for (task in batch) {
            val old = findByMediaKey(task.mediaKey)
            if (old?.status == TaskStatus.COMPLETED) deleteById(old.id)
            if (insertIgnore(task) != -1L) added++
        }
        return added
    }

    @Query("DELETE FROM transfer_tasks WHERE id = :id")
    suspend fun deleteById(id: Long)
}
