package com.example.domain.ocr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import com.example.domain.model.OcrBlock
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.min

data class OcrExtractionResult(
    val fullText: String,
    val blocks: List<OcrBlock>
)

/**
 * Offline on-device OCR extractor powered by bundled Google ML Kit Text Recognition.
 *
 * Tall stitched screenshots are processed in overlapping vertical chunks via BitmapRegionDecoder
 * so ML Kit retains crisp glyph resolution while staying well within heap limits.
 */
class OcrTextExtractor(
    private val chunkHeightPx: Int = 2000,
    private val overlapPx: Int = 180
) {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun extractFromFile(
        filePath: String,
        onProgress: (Float) -> Unit = {}
    ): OcrExtractionResult = withContext(Dispatchers.Default) {
        val file = File(filePath)
        require(file.exists()) { "Image file does not exist: $filePath" }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        require(width > 0 && height > 0) { "Invalid image dimensions for OCR" }

        val decoder = createRegionDecoder(file)
        try {
            val collectedBlocks = ArrayList<OcrBlock>()
            val seenFingerprints = LinkedHashSet<String>()
            val step = (chunkHeightPx - overlapPx).coerceAtLeast(400)
            val totalChunks = ((height - 1) / step) + 1

            var chunkIdx = 0
            var topY = 0
            while (topY < height) {
                val bottomY = min(height, topY + chunkHeightPx)
                val rect = Rect(0, topY, width, bottomY)
                val chunkBitmap = decoder.decodeRegion(
                    rect,
                    BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                )

                if (chunkBitmap != null) {
                    try {
                        val visionText = recognizeBitmap(chunkBitmap)
                        val sortedBlocks = visionText.textBlocks.sortedWith(
                            compareBy<Text.TextBlock> { it.boundingBox?.top ?: 0 }
                                .thenBy { it.boundingBox?.left ?: 0 }
                        )
                        for (block in sortedBlocks) {
                            val normalized = block.text.trim()
                            if (normalized.isEmpty()) continue
                            val fingerprint = normalized
                                .lowercase()
                                .replace(Regex("\\s+"), " ")
                            // Deduplicate blocks caught in the overlap strip between chunks
                            if (seenFingerprints.add(fingerprint)) {
                                collectedBlocks.add(
                                    OcrBlock(
                                        text = normalized,
                                        lineCount = block.lines.size.coerceAtLeast(1)
                                    )
                                )
                            }
                        }
                    } finally {
                        chunkBitmap.recycle()
                    }
                }

                chunkIdx++
                onProgress((chunkIdx.toFloat() / totalChunks.toFloat()).coerceIn(0f, 1f))
                if (bottomY >= height) break
                topY += step
            }

            val fullText = collectedBlocks.joinToString("\n\n") { it.text }
            OcrExtractionResult(fullText = fullText, blocks = collectedBlocks)
        } finally {
            decoder.recycle()
        }
    }

    private suspend fun recognizeBitmap(bitmap: Bitmap): Text {
        val image = InputImage.fromBitmap(bitmap, 0)
        return suspendCancellableCoroutine { cont ->
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    if (cont.isActive) cont.resume(result)
                }
                .addOnFailureListener { error ->
                    if (cont.isActive) cont.resumeWithException(error)
                }
        }
    }

    @Suppress("DEPRECATION")
    private fun createRegionDecoder(file: File): BitmapRegionDecoder {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BitmapRegionDecoder.newInstance(file.absolutePath)
        } else {
            BitmapRegionDecoder.newInstance(file.absolutePath, false)
        }
    }

    fun close() {
        recognizer.close()
    }
}
