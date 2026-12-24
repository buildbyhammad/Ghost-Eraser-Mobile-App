package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

object DownloadStatus {
    const val QUEUED = "QUEUED"
    const val DOWNLOADING = "DOWNLOADING"
    const val PAUSED = "PAUSED"
    const val COMPLETED = "COMPLETED"
    const val FAILED = "FAILED"
}

@Entity(tableName = "download_tasks")
data class DownloadTaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val platform: String,
    val mediaUrl: String,
    val refererUrl: String = "",
    val cookieHeader: String = "",
    val userAgent: String = "",
    val isHls: Boolean = false,
    val qualityLabel: String = "HD",
    val formatLabel: String = "MP4",
    val localFilePath: String = "",
    val thumbnailPath: String? = null,
    val savedToGallery: Boolean = false,
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val threadCount: Int = 1,
    val status: String = DownloadStatus.QUEUED,
    val errorMessage: String? = null,
    val projectId: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else if (status == DownloadStatus.COMPLETED) {
            1f
        } else {
            0f
        }
}
