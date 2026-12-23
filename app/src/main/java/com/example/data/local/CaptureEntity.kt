package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "captures")
data class CaptureEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val filePath: String,
    val width: Int,
    val height: Int,
    val frameCount: Int,
    val fileSizeBytes: Long,
    val createdAt: Long = System.currentTimeMillis(),
    val ocrText: String = "",
    val ocrBlocksJson: String = "[]",
    val ocrStatus: String = "none",
    val galleryUri: String? = null
)
