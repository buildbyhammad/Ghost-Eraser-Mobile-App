package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface GhostEraserDao {
    @Transaction
    @Query("SELECT * FROM video_projects ORDER BY updatedAt DESC")
    fun observeProjectsWithMasks(): Flow<List<VideoProjectWithMasks>>

    @Query("SELECT * FROM video_projects WHERE id = :projectId")
    fun observeProject(projectId: Long): Flow<VideoProjectEntity?>

    @Query("SELECT * FROM video_projects WHERE id = :projectId")
    suspend fun getProjectById(projectId: Long): VideoProjectEntity?

    @Query("SELECT * FROM text_mask_regions WHERE projectId = :projectId ORDER BY startMs ASC, id ASC")
    fun observeMasksForProject(projectId: Long): Flow<List<TextMaskRegionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProject(project: VideoProjectEntity): Long

    @Query("UPDATE video_projects SET exportedVideoPath = :exportedPath, updatedAt = :updatedAt WHERE id = :projectId")
    suspend fun updateExportedPath(projectId: Long, exportedPath: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE video_projects SET title = :title, updatedAt = :updatedAt WHERE id = :projectId")
    suspend fun renameProject(projectId: Long, title: String, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM video_projects WHERE id = :projectId")
    suspend fun deleteProjectById(projectId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMask(mask: TextMaskRegionEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMasks(masks: List<TextMaskRegionEntity>)

    @Update
    suspend fun updateMask(mask: TextMaskRegionEntity)

    @Query("DELETE FROM text_mask_regions WHERE id = :maskId")
    suspend fun deleteMaskById(maskId: Long)

    @Query("DELETE FROM text_mask_regions WHERE projectId = :projectId")
    suspend fun deleteMasksForProject(projectId: Long)

    @Query("DELETE FROM text_mask_regions WHERE projectId = :projectId AND isAutoDetected = 1")
    suspend fun deleteAutoMasksForProject(projectId: Long)

    // IDM Download Queue Operations
    @Query("SELECT * FROM download_tasks ORDER BY createdAt DESC")
    fun observeDownloads(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE id = :taskId")
    suspend fun getDownloadById(taskId: Long): DownloadTaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDownload(task: DownloadTaskEntity): Long

    @Update
    suspend fun updateDownload(task: DownloadTaskEntity)

    @Query("DELETE FROM download_tasks WHERE id = :taskId")
    suspend fun deleteDownloadById(taskId: Long)

    @Query("DELETE FROM download_tasks WHERE status = 'COMPLETED'")
    suspend fun clearCompletedDownloads()
}
