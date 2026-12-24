package com.example.data.local

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(tableName = "video_projects")
data class VideoProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val localVideoPath: String,
    val exportedVideoPath: String? = null,
    val thumbnailPath: String? = null,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val sourceLabel: String = "Gallery",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "text_mask_regions",
    foreignKeys = [
        ForeignKey(
            entity = VideoProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["projectId"])]
)
data class TextMaskRegionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: Long,
    val label: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val startMs: Long,
    val endMs: Long,
    val isEnabled: Boolean = true,
    val isAutoDetected: Boolean = true,
    val featherStrength: Float = 0.03f
)

data class VideoProjectWithMasks(
    @Embedded val project: VideoProjectEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "projectId"
    )
    val masks: List<TextMaskRegionEntity>
)
