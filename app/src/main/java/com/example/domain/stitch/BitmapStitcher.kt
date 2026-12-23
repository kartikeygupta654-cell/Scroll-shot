package com.example.domain.stitch

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Memory-conscious vertical stitching engine with:
 * - Sticky header/footer trimming on intermediate frames
 * - Row-signature overlap detection to eliminate duplicate scrolled regions
 * - End-of-scroll duplicate frame detection
 * - Disk-backed frame loading to avoid OOM on large long captures
 */
class BitmapStitcher(
    private val maxOutputHeight: Int = 16384
) {
    /**
     * Checks whether two full-screen frames are essentially identical inside their
     * scrollable content band (ignoring fixed status bar / nav bar areas).
     */
    fun isDuplicateFrame(
        prev: Bitmap,
        curr: Bitmap,
        headerCropPercent: Float,
        footerCropPercent: Float,
        madThreshold: Float = 2.6f
    ): Boolean {
        if (prev.width != curr.width || prev.height != curr.height) return false
        val h = prev.height
        val w = prev.width
        val top = (h * headerCropPercent.coerceIn(0f, 0.25f)).toInt()
        val bottom = (h * (1f - footerCropPercent.coerceIn(0f, 0.25f))).toInt()
        if (bottom - top < 100) return false

        // Ignore outer 14% margins on each side so scrollbars or floating corner FABs don't fool diff
        val startX = (w * 0.14f).toInt()
        val endX = (w * 0.86f).toInt()
        val stepX = max(4, (endX - startX) / 48)
        val stepY = max(6, (bottom - top) / 80)

        var totalDiff = 0L
        var samples = 0L

        var y = top
        while (y < bottom) {
            var x = startX
            while (x < endX) {
                val p1 = prev.getPixel(x, y)
                val p2 = curr.getPixel(x, y)
                totalDiff += abs(luminance(p1) - luminance(p2))
                samples++
                x += stepX
            }
            y += stepY
        }

        if (samples == 0L) return false
        val meanAbsDiff = totalDiff.toFloat() / samples.toFloat()
        return meanAbsDiff < madThreshold
    }

    /**
     * Stitches a sequence of captured frame files saved on disk into a single seamless Bitmap.
     * Each intermediate frame has sticky header/footer margins excluded before overlap matching.
     */
    suspend fun stitchFiles(
        frameFiles: List<File>,
        headerCropPercent: Float,
        footerCropPercent: Float,
        onProgress: (Float) -> Unit = {}
    ): Bitmap = withContext(Dispatchers.Default) {
        val validFiles = frameFiles.filter { it.exists() && it.length() > 0L }
        require(validFiles.isNotEmpty()) { "No frames available to stitch" }

        if (validFiles.size == 1) {
            onProgress(1f)
            return@withContext decodeFrame(validFiles.first())
        }

        // First pass: decode bounds to compute consistent width
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(validFiles.first().absolutePath, bounds)
        val width = bounds.outWidth
        require(width > 0) { "Invalid frame width" }

        // Keep an ordered list of vertical slices to draw onto the final canvas.
        // We store (fileIndex, sourceTopY, sourceBottomY) so we only keep 2 full bitmaps in RAM at a time!
        data class FrameSlice(val file: File, val srcTop: Int, val srcBottom: Int)

        val slices = ArrayList<FrameSlice>(validFiles.size)
        var totalHeight = 0

        var prevBitmap = decodeFrame(validFiles[0])
        val firstHeaderCut = (prevBitmap.height * headerCropPercent.coerceIn(0f, 0.25f)).toInt()
        val firstFooterCut = (prevBitmap.height * footerCropPercent.coerceIn(0f, 0.25f)).toInt()

        // Keep the full top (including status bar/title) on the very first frame,
        // and trim footer if there are more frames coming.
        val firstBottom = (prevBitmap.height - firstFooterCut).coerceAtLeast(1)
        slices.add(FrameSlice(validFiles[0], 0, firstBottom))
        totalHeight += firstBottom
        onProgress(0.1f)

        for (i in 1 until validFiles.size) {
            val isLast = i == validFiles.lastIndex
            val currFile = validFiles[i]
            val currBitmap = decodeFrame(currFile)

            if (currBitmap.width != prevBitmap.width) {
                prevBitmap.recycle()
                prevBitmap = currBitmap
                continue
            }

            val currHeaderCut = (currBitmap.height * headerCropPercent.coerceIn(0f, 0.25f)).toInt()
            val currFooterCut = if (isLast) 0 else (currBitmap.height * footerCropPercent.coerceIn(0f, 0.25f)).toInt()
            val prevHeaderCut = if (i == 1) firstHeaderCut else (prevBitmap.height * headerCropPercent.coerceIn(0f, 0.25f)).toInt()
            val prevFooterCut = (prevBitmap.height * footerCropPercent.coerceIn(0f, 0.25f)).toInt()

            val prevContentTop = prevHeaderCut
            val prevContentBottom = (prevBitmap.height - prevFooterCut).coerceAtLeast(prevContentTop + 1)
            val currContentTop = currHeaderCut
            val currContentBottom = (currBitmap.height - currFooterCut).coerceAtLeast(currContentTop + 1)

            val overlapPx = findBestOverlap(
                prev = prevBitmap,
                prevTop = prevContentTop,
                prevBottom = prevContentBottom,
                curr = currBitmap,
                currTop = currContentTop,
                currBottom = currContentBottom
            )

            val appendStartY = (currContentTop + overlapPx).coerceIn(currContentTop, currContentBottom)
            val appendEndY = currContentBottom
            val appendedHeight = appendEndY - appendStartY

            if (appendedHeight > 12) {
                val allowedHeight = (maxOutputHeight - totalHeight).coerceAtLeast(0)
                if (allowedHeight <= 0) {
                    currBitmap.recycle()
                    break
                }
                val finalEndY = appendStartY + min(appendedHeight, allowedHeight)
                slices.add(FrameSlice(currFile, appendStartY, finalEndY))
                totalHeight += (finalEndY - appendStartY)
            }

            prevBitmap.recycle()
            prevBitmap = currBitmap
            onProgress(0.1f + 0.55f * (i.toFloat() / validFiles.lastIndex.toFloat()))
        }
        prevBitmap.recycle()

        // If everything overlapped completely (e.g., user didn't scroll), return frame 0 intact
        if (slices.isEmpty() || totalHeight < 64) {
            onProgress(1f)
            return@withContext decodeFrame(validFiles.first())
        }

        // Second pass: allocate output bitmap (RGB_565 when very tall to halve RAM usage and prevent OOM)
        val config = if (totalHeight > 9000) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        val output = Bitmap.createBitmap(width, totalHeight, config)
        val canvas = Canvas(output)
        canvas.drawColor(Color.BLACK)

        var cursorY = 0
        slices.forEachIndexed { idx, slice ->
            val frame = decodeFrame(slice.file)
            val sliceHeight = slice.srcBottom - slice.srcTop
            val srcRect = Rect(0, slice.srcTop, min(frame.width, width), min(frame.height, slice.srcBottom))
            val dstRect = Rect(0, cursorY, width, cursorY + sliceHeight)
            canvas.drawBitmap(frame, srcRect, dstRect, null)
            frame.recycle()
            cursorY += sliceHeight
            onProgress(0.65f + 0.35f * ((idx + 1).toFloat() / slices.size.toFloat()))
        }

        output
    }

    /**
     * Finds the vertical overlap height (in pixels) where the bottom of prev's content region
     * aligns with the top of curr's content region.
     *
     * Strategy:
     * 1. Compute horizontal luminance signatures (sampled across central 64% width to ignore scrollbars)
     * 2. Stage 1 (coarse): scan offsets in steps of 4px scoring a 32-row band from curr's top region
     * 3. Stage 2 (fine): verify candidate offsets pixel-row by pixel-row around the top coarse matches
     *
     * Returns 0 if no strong seam confidence is found (so we gracefully append non-overlapping content
     * rather than accidentally truncating valid content).
     */
    internal fun findBestOverlap(
        prev: Bitmap,
        prevTop: Int,
        prevBottom: Int,
        curr: Bitmap,
        currTop: Int,
        currBottom: Int
    ): Int {
        val prevContentH = prevBottom - prevTop
        val currContentH = currBottom - currTop
        if (prevContentH < 120 || currContentH < 120) return 0

        val w = prev.width
        val sampleStartX = (w * 0.16f).toInt()
        val sampleEndX = (w * 0.84f).toInt()
        val cols = 48
        val stepX = max(1, (sampleEndX - sampleStartX) / cols)

        // Precompute grayscale signatures for prev and curr content bands
        val prevSig = buildRowSignatures(prev, prevTop, prevBottom, sampleStartX, sampleEndX, stepX)
        val currSig = buildRowSignatures(curr, currTop, currBottom, sampleStartX, sampleEndX, stepX)

        // Search overlap values from 60px up to 92% of the shorter content band
        val minOverlap = min(64, min(prevContentH, currContentH) / 4)
        val maxOverlap = (min(prevContentH, currContentH) * 0.92f).toInt()
        if (maxOverlap <= minOverlap) return 0

        // Coarse search using uniform rows across the overlap region (sampled every 4 rows)
        var bestCoarseOverlap = 0
        var bestCoarseScore = Float.MAX_VALUE
        val candidates = ArrayList<Pair<Int, Float>>()

        var overlap = minOverlap
        while (overlap <= maxOverlap) {
            val prevStartRow = prevContentH - overlap
            val score = scoreOverlap(
                prevSig = prevSig,
                prevStart = prevStartRow,
                currSig = currSig,
                overlap = overlap,
                rowStride = 8
            )
            // Keep candidates that look reasonably close
            if (score < 22f) {
                candidates.add(overlap to score)
            }
            if (score < bestCoarseScore) {
                bestCoarseScore = score
                bestCoarseOverlap = overlap
            }
            overlap += 4
        }

        // Fine search around the best candidates (plus the absolute best coarse match)
        val topSeeds = candidates
            .sortedBy { it.second }
            .take(6)
            .map { it.first }
            .ifEmpty { listOf(bestCoarseOverlap) }

        var bestFineOverlap = 0
        var bestFineScore = Float.MAX_VALUE

        for (seed in topSeeds) {
            val from = max(minOverlap, seed - 6)
            val to = min(maxOverlap, seed + 6)
            for (cand in from..to) {
                val prevStartRow = prevContentH - cand
                val score = scoreOverlap(
                    prevSig = prevSig,
                    prevStart = prevStartRow,
                    currSig = currSig,
                    overlap = cand,
                    rowStride = 2
                )
                // Prefer larger overlap slightly when scores tie to avoid leaving thin duplicate slivers
                val adjustedScore = score - (cand.toFloat() / maxOverlap.toFloat()) * 0.6f
                if (adjustedScore < bestFineScore) {
                    bestFineScore = adjustedScore
                    bestFineOverlap = cand
                }
            }
        }

        // Confidence gate: reject weak/random matches (e.g. solid flat backgrounds can trigger
        // false large overlaps if all rows are identical, so verify actual row variance too).
        if (bestFineOverlap > 0 && bestFineScore < 16f) {
            val variance = computeRowVariance(currSig, 0, bestFineOverlap)
            if (variance < 3.0f && bestFineOverlap > maxOverlap * 0.8f) {
                // Solid blank region — fall back conservatively to 0 overlap
                return 0
            }
            return bestFineOverlap
        }

        return 0
    }

    private fun buildRowSignatures(
        bitmap: Bitmap,
        top: Int,
        bottom: Int,
        startX: Int,
        endX: Int,
        stepX: Int
    ): Array<IntArray> {
        val height = bottom - top
        val colCount = ((endX - startX) + stepX - 1) / stepX
        val rowPixels = IntArray(bitmap.width)
        return Array(height) { rowIdx ->
            bitmap.getPixels(rowPixels, 0, bitmap.width, 0, top + rowIdx, bitmap.width, 1)
            val sig = IntArray(colCount)
            var c = 0
            var x = startX
            while (x < endX && c < colCount) {
                sig[c] = luminance(rowPixels[x])
                c++
                x += stepX
            }
            sig
        }
    }

    private fun scoreOverlap(
        prevSig: Array<IntArray>,
        prevStart: Int,
        currSig: Array<IntArray>,
        overlap: Int,
        rowStride: Int
    ): Float {
        var totalDiff = 0L
        var samples = 0L
        val cols = prevSig[0].size

        var r = 0
        while (r < overlap) {
            val pRow = prevSig[prevStart + r]
            val cRow = currSig[r]
            for (c in 0 until cols) {
                totalDiff += abs(pRow[c] - cRow[c])
            }
            samples += cols
            r += rowStride
        }

        return if (samples == 0L) Float.MAX_VALUE else totalDiff.toFloat() / samples.toFloat()
    }

    private fun computeRowVariance(
        sig: Array<IntArray>,
        start: Int,
        length: Int
    ): Float {
        if (length <= 0 || sig.isEmpty()) return 0f
        val cols = sig[0].size
        var sum = 0L
        var count = 0L
        val step = max(1, length / 24)
        var r = start
        while (r < start + length && r < sig.size) {
            val row = sig[r]
            for (c in 0 until cols) {
                sum += row[c]
                count++
            }
            r += step
        }
        if (count == 0L) return 0f
        val mean = sum.toFloat() / count.toFloat()
        var absDev = 0f
        r = start
        while (r < start + length && r < sig.size) {
            val row = sig[r]
            for (c in 0 until cols) {
                absDev += abs(row[c] - mean)
            }
            r += step
        }
        return absDev / count.toFloat()
    }

    private fun decodeFrame(file: File): Bitmap {
        return BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        ) ?: error("Unable to decode frame: ${file.name}")
    }

    private fun luminance(color: Int): Int {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (r * 77 + g * 150 + b * 29) shr 8
    }
}
