package com.example.data

import androidx.annotation.StringRes
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import com.example.R

enum class DownloadStatus(@StringRes val labelRes: Int, val label: String) {
    QUEUED(R.string.status_queued, "Queued"),
    PROBING(R.string.status_probing, "Connecting"),
    DOWNLOADING(R.string.status_downloading, "Downloading"),
    PAUSED(R.string.status_paused, "Paused"),
    COMPLETED(R.string.status_completed, "Completed"),
    FAILED(R.string.status_failed, "Failed")
}

enum class DownloadPriority(val level: Int, @StringRes val labelRes: Int, val label: String) {
    LOW(0, R.string.priority_low, "Low"),
    NORMAL(1, R.string.priority_normal, "Normal"),
    HIGH(2, R.string.priority_high, "High");

    companion object {
        fun fromLevel(level: Int): DownloadPriority =
            entries.firstOrNull { it.level == level } ?: NORMAL
    }
}

enum class FileCategory(@StringRes val labelRes: Int, val label: String) {
    ALL(R.string.cat_all, "All"),
    MEDIA(R.string.cat_media, "Media"),
    DOCUMENTS(R.string.cat_documents, "Docs"),
    ARCHIVES(R.string.cat_archives, "Archives"),
    PROGRAMS(R.string.cat_programs, "Programs"),
    OTHER(R.string.cat_other, "Other")
}

@Entity(tableName = "download_tasks")
data class DownloadTaskEntity(
    @PrimaryKey val id: String,
    val url: String,
    val finalUrl: String = url,
    val fileName: String,
    val mimeType: String = "application/octet-stream",
    val category: String = FileCategory.OTHER.name,
    val localPath: String,
    val exportedUri: String? = null,
    val totalBytes: Long = -1L,
    val downloadedBytes: Long = 0L,
    val supportsRanges: Boolean = false,
    val threadCount: Int = 8,
    val status: String = DownloadStatus.QUEUED.name,
    val priority: Int = DownloadPriority.NORMAL.level,
    val queueOrder: Long = System.currentTimeMillis(),
    val pausedForWifi: Boolean = false,
    val speedLimitBytesPerSec: Long = 0L,
    val etag: String? = null,
    val sha256: String? = null,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null
) {
    val statusEnum: DownloadStatus
        get() = runCatching { DownloadStatus.valueOf(status) }.getOrDefault(DownloadStatus.QUEUED)

    val priorityEnum: DownloadPriority
        get() = DownloadPriority.fromLevel(priority)

    val categoryEnum: FileCategory
        get() = runCatching { FileCategory.valueOf(category) }.getOrDefault(FileCategory.OTHER)

    val progressFraction: Float
        get() = when {
            statusEnum == DownloadStatus.COMPLETED -> 1f
            totalBytes > 0L -> (downloadedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
            else -> 0f
        }
}

@Entity(
    tableName = "download_segments",
    foreignKeys = [
        ForeignKey(
            entity = DownloadTaskEntity::class,
            parentColumns = ["id"],
            childColumns = ["downloadId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["downloadId"])]
)
data class DownloadSegmentEntity(
    @PrimaryKey val id: String,
    val downloadId: String,
    val segmentIndex: Int,
    val startByte: Long,
    val endByte: Long,
    val downloadedBytes: Long = 0L,
    val isCompleted: Boolean = false
) {
    val segmentLength: Long
        get() = if (endByte >= startByte && endByte >= 0L) (endByte - startByte + 1L) else -1L

    val progressFraction: Float
        get() = when {
            isCompleted -> 1f
            segmentLength > 0L -> (downloadedBytes.toDouble() / segmentLength.toDouble()).toFloat().coerceIn(0f, 1f)
            else -> 0f
        }
}

data class DownloadWithSegments(
    @Embedded val task: DownloadTaskEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "downloadId"
    )
    val segments: List<DownloadSegmentEntity>
) {
    val sortedSegments: List<DownloadSegmentEntity>
        get() = segments.sortedBy { it.segmentIndex }
}

data class LiveDownloadMetrics(
    val downloadId: String,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val activeConnections: Int = 0,
    val segmentSpeeds: Map<Int, Long> = emptyMap()
)

data class UrlProbeResult(
    val originalUrl: String,
    val finalUrl: String,
    val fileName: String,
    val mimeType: String,
    val contentLength: Long,
    val supportsRanges: Boolean,
    val etag: String?,
    val isReachable: Boolean = true,
    val probeError: String? = null
)

data class TelemetrySample(
    val timestampMs: Long,
    val totalSpeedBytesPerSec: Long
)
