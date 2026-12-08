package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {

    @Transaction
    @Query("SELECT * FROM download_tasks ORDER BY priority DESC, queueOrder ASC, createdAt DESC")
    fun observeAllDownloadsWithSegments(): Flow<List<DownloadWithSegments>>

    @Transaction
    @Query("SELECT * FROM download_tasks WHERE id = :id")
    fun observeDownloadWithSegments(id: String): Flow<DownloadWithSegments?>

    @Transaction
    @Query("SELECT * FROM download_tasks WHERE id = :id")
    suspend fun getDownloadWithSegments(id: String): DownloadWithSegments?

    @Query("SELECT * FROM download_tasks WHERE status IN (:statuses) ORDER BY priority DESC, queueOrder ASC, createdAt ASC")
    suspend fun getTasksByStatus(statuses: List<String>): List<DownloadTaskEntity>

    @Query("SELECT * FROM download_tasks WHERE pausedForWifi = 1 ORDER BY priority DESC, queueOrder ASC")
    suspend fun getTasksPausedForWifi(): List<DownloadTaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTask(task: DownloadTaskEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSegments(segments: List<DownloadSegmentEntity>)

    @Query("UPDATE download_segments SET downloadedBytes = :downloadedBytes, isCompleted = :isCompleted WHERE id = :segmentId")
    suspend fun updateSegmentProgress(segmentId: String, downloadedBytes: Long, isCompleted: Boolean)

    @Query("UPDATE download_tasks SET downloadedBytes = :downloadedBytes WHERE id = :id")
    suspend fun updateTaskProgress(id: String, downloadedBytes: Long)

    @Query("UPDATE download_tasks SET status = :status, errorMessage = :errorMessage, completedAt = :completedAt, pausedForWifi = :pausedForWifi WHERE id = :id")
    suspend fun updateTaskStatus(
        id: String,
        status: String,
        errorMessage: String? = null,
        completedAt: Long? = null,
        pausedForWifi: Boolean = false
    )

    @Query("UPDATE download_tasks SET priority = :priority, queueOrder = :queueOrder WHERE id = :id")
    suspend fun updateTaskPriority(id: String, priority: Int, queueOrder: Long)

    @Query("SELECT MIN(queueOrder) FROM download_tasks")
    suspend fun getMinQueueOrder(): Long?

    @Query(
        """
        UPDATE download_tasks
        SET finalUrl = :finalUrl,
            fileName = :fileName,
            mimeType = :mimeType,
            category = :category,
            totalBytes = :totalBytes,
            supportsRanges = :supportsRanges,
            etag = :etag,
            threadCount = :threadCount
        WHERE id = :id
        """
    )
    suspend fun updateTaskMetadata(
        id: String,
        finalUrl: String,
        fileName: String,
        mimeType: String,
        category: String,
        totalBytes: Long,
        supportsRanges: Boolean,
        etag: String?,
        threadCount: Int
    )

    @Query("UPDATE download_tasks SET sha256 = :sha256 WHERE id = :id")
    suspend fun updateTaskSha256(id: String, sha256: String)

    @Query("UPDATE download_tasks SET exportedUri = :exportedUri WHERE id = :id")
    suspend fun updateTaskExportedUri(id: String, exportedUri: String)

    @Query("UPDATE download_tasks SET speedLimitBytesPerSec = :speedLimitBytesPerSec WHERE id = :id")
    suspend fun updateTaskSpeedLimit(id: String, speedLimitBytesPerSec: Long)

    @Query("DELETE FROM download_segments WHERE downloadId = :downloadId")
    suspend fun deleteSegmentsForTask(downloadId: String)

    @Query("DELETE FROM download_tasks WHERE id = :id")
    suspend fun deleteTaskById(id: String)

    @Query("DELETE FROM download_tasks WHERE status = :completedStatus")
    suspend fun clearTasksWithStatus(completedStatus: String = DownloadStatus.COMPLETED.name)
}
