package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CaptureDao {
    @Query("SELECT * FROM captures ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<CaptureEntity>>

    @Query(
        """
        SELECT * FROM captures
        WHERE title LIKE '%' || :query || '%'
           OR ocrText LIKE '%' || :query || '%'
        ORDER BY createdAt DESC
        """
    )
    fun search(query: String): Flow<List<CaptureEntity>>

    @Query("SELECT * FROM captures WHERE id = :id LIMIT 1")
    fun observeById(id: Long): Flow<CaptureEntity?>

    @Query("SELECT * FROM captures WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): CaptureEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: CaptureEntity): Long

    @Query("UPDATE captures SET title = :title WHERE id = :id")
    suspend fun updateTitle(id: Long, title: String)

    @Query(
        """
        UPDATE captures
        SET width = :width, height = :height, fileSizeBytes = :fileSizeBytes
        WHERE id = :id
        """
    )
    suspend fun updateDimensions(id: Long, width: Int, height: Int, fileSizeBytes: Long)

    @Query(
        """
        UPDATE captures
        SET ocrText = :ocrText, ocrBlocksJson = :ocrBlocksJson, ocrStatus = :ocrStatus
        WHERE id = :id
        """
    )
    suspend fun updateOcr(id: Long, ocrText: String, ocrBlocksJson: String, ocrStatus: String)

    @Query("UPDATE captures SET galleryUri = :galleryUri WHERE id = :id")
    suspend fun updateGalleryUri(id: Long, galleryUri: String)

    @Query("DELETE FROM captures WHERE id = :id")
    suspend fun deleteById(id: Long)
}
