package com.example.data.repository

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.example.data.local.CaptureDao
import com.example.data.local.CaptureEntity
import com.example.domain.model.CaptureItem
import com.example.domain.model.OcrBlock
import com.example.domain.model.OcrStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CaptureRepository(
    private val context: Context,
    private val captureDao: CaptureDao
) {
    private val capturesDir: File
        get() = File(context.filesDir, "captures").apply { mkdirs() }

    val allCaptures: Flow<List<CaptureItem>> = captureDao.observeAll().map { list ->
        list.map { it.toDomain() }
    }

    fun searchCaptures(query: String): Flow<List<CaptureItem>> {
        val trimmed = query.trim()
        return if (trimmed.isEmpty()) {
            allCaptures
        } else {
            captureDao.search(trimmed).map { list -> list.map { it.toDomain() } }
        }
    }

    fun observeCapture(id: Long): Flow<CaptureItem?> =
        captureDao.observeById(id).map { it?.toDomain() }

    suspend fun getCapture(id: Long): CaptureItem? =
        captureDao.getById(id)?.toDomain()

    suspend fun saveNewCapture(
        bitmap: Bitmap,
        frameCount: Int,
        title: String = defaultCaptureTitle()
    ): CaptureItem = withContext(Dispatchers.IO) {
        val timestamp = System.currentTimeMillis()
        val useJpeg = bitmap.height > 8500
        val ext = if (useJpeg) "jpg" else "png"
        val file = File(capturesDir, "scrollsnap_${timestamp}.$ext")
        FileOutputStream(file).use { out ->
            if (useJpeg) {
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            } else {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }
        val entity = CaptureEntity(
            title = title,
            filePath = file.absolutePath,
            width = bitmap.width,
            height = bitmap.height,
            frameCount = frameCount,
            fileSizeBytes = file.length(),
            createdAt = timestamp
        )
        val id = captureDao.insert(entity)
        entity.copy(id = id).toDomain()
    }

    suspend fun saveCroppedCapture(
        id: Long,
        topFraction: Float,
        bottomFraction: Float,
        leftFraction: Float = 0f,
        rightFraction: Float = 1f
    ): Result<CaptureItem> = withContext(Dispatchers.IO) {
        runCatching {
            val entity = captureDao.getById(id) ?: error("Capture not found")
            val sourceFile = File(entity.filePath)
            require(sourceFile.exists()) { "Image file missing on disk" }

            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(sourceFile.absolutePath, boundsOpts)
            val fullW = boundsOpts.outWidth
            val fullH = boundsOpts.outHeight
            require(fullW > 0 && fullH > 0) { "Invalid image dimensions" }

            val cropLeft = (leftFraction.coerceIn(0f, 0.9f) * fullW).toInt()
            val cropRight = (rightFraction.coerceIn(0.1f, 1f) * fullW).toInt().coerceAtLeast(cropLeft + 16)
            val cropTop = (topFraction.coerceIn(0f, 0.95f) * fullH).toInt()
            val cropBottom = (bottomFraction.coerceIn(0.05f, 1f) * fullH).toInt().coerceAtLeast(cropTop + 32)
            val rect = Rect(
                cropLeft.coerceIn(0, fullW - 1),
                cropTop.coerceIn(0, fullH - 1),
                cropRight.coerceIn(1, fullW),
                cropBottom.coerceIn(1, fullH)
            )

            val croppedBitmap = decodeRegionSafely(sourceFile, rect)
            val isJpeg = sourceFile.extension.equals("jpg", ignoreCase = true) || croppedBitmap.height > 8500
            val tempFile = File(capturesDir, "${sourceFile.nameWithoutExtension}_crop.tmp")
            FileOutputStream(tempFile).use { out ->
                if (isJpeg) {
                    croppedBitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                } else {
                    croppedBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            }
            val newW = croppedBitmap.width
            val newH = croppedBitmap.height
            croppedBitmap.recycle()

            if (!tempFile.renameTo(sourceFile)) {
                tempFile.copyTo(sourceFile, overwrite = true)
                tempFile.delete()
            }
            captureDao.updateDimensions(id, newW, newH, sourceFile.length())
            captureDao.getById(id)!!.toDomain()
        }
    }

    @Suppress("DEPRECATION")
    private fun decodeRegionSafely(file: File, rect: Rect): Bitmap {
        val decoder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BitmapRegionDecoder.newInstance(file.absolutePath)
        } else {
            BitmapRegionDecoder.newInstance(file.absolutePath, false)
        }
        return try {
            decoder.decodeRegion(rect, BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }) ?: error("Failed to decode crop region")
        } finally {
            decoder.recycle()
        }
    }

    suspend fun updateTitle(id: Long, newTitle: String) {
        val cleaned = newTitle.trim().ifEmpty { return }
        captureDao.updateTitle(id, cleaned)
    }

    suspend fun updateOcrResult(
        id: Long,
        fullText: String,
        blocks: List<OcrBlock>,
        status: OcrStatus
    ) {
        val json = JSONArray().apply {
            blocks.forEach { block ->
                put(
                    JSONObject().apply {
                        put("text", block.text)
                        put("lines", block.lineCount)
                    }
                )
            }
        }.toString()
        captureDao.updateOcr(id, fullText, json, status.key)
    }

    suspend fun exportToGallery(id: Long): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val entity = captureDao.getById(id) ?: error("Capture not found")
            val sourceFile = File(entity.filePath)
            require(sourceFile.exists()) { "Image file missing" }

            val isJpeg = sourceFile.extension.equals("jpg", ignoreCase = true)
            val mimeType = if (isJpeg) "image/jpeg" else "image/png"
            val ext = if (isJpeg) "jpg" else "png"
            val safeName = entity.title
                .replace(Regex("[^a-zA-Z0-9_-]"), "_")
                .take(40)
                .ifEmpty { "ScrollSnap" }
            val displayName = "${safeName}_${entity.id}.$ext"

            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_PICTURES}/ScrollSnap"
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }

            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Could not create MediaStore entry")

            try {
                resolver.openOutputStream(uri)?.use { output: OutputStream ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(output)
                    }
                } ?: error("Failed to open gallery output stream")

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val done = ContentValues().apply {
                        put(MediaStore.Images.Media.IS_PENDING, 0)
                    }
                    resolver.update(uri, done, null, null)
                }
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }

            captureDao.updateGalleryUri(id, uri.toString())
            uri
        }
    }

    fun getShareUri(item: CaptureItem): Uri {
        val file = File(item.filePath)
        val authority = "${context.packageName}.fileprovider"
        return FileProvider.getUriForFile(context, authority, file)
    }

    suspend fun deleteCapture(id: Long) = withContext(Dispatchers.IO) {
        val entity = captureDao.getById(id) ?: return@withContext
        File(entity.filePath).takeIf { it.exists() }?.delete()
        captureDao.deleteById(id)
    }

    private fun defaultCaptureTitle(): String {
        val formatter = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
        return "Scroll ${formatter.format(Date())}"
    }

    private fun CaptureEntity.toDomain(): CaptureItem {
        val parsedBlocks = runCatching {
            val array = JSONArray(ocrBlocksJson)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val text = obj.optString("text")
                    if (text.isNotBlank()) {
                        add(OcrBlock(text = text, lineCount = obj.optInt("lines", 1)))
                    }
                }
            }
        }.getOrDefault(emptyList())

        return CaptureItem(
            id = id,
            title = title,
            filePath = filePath,
            width = width,
            height = height,
            frameCount = frameCount,
            fileSizeBytes = fileSizeBytes,
            createdAt = createdAt,
            ocrText = ocrText,
            ocrBlocks = parsedBlocks,
            ocrStatus = OcrStatus.fromKey(ocrStatus),
            galleryUri = galleryUri
        )
    }
}
