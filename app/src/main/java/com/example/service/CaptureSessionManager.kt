package com.example.service

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.example.MainActivity
import com.example.data.local.PreferencesRepository
import com.example.data.repository.CaptureRepository
import com.example.domain.model.CapturePhase
import com.example.domain.model.CaptureSessionState
import com.example.domain.model.CaptureSettings
import com.example.domain.model.OcrStatus
import com.example.domain.ocr.OcrTextExtractor
import com.example.domain.stitch.BitmapStitcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Coordinates the live scrolling capture loop across ScreenCaptureService,
 * FloatingOverlayManager, AutoScrollAccessibilityService, BitmapStitcher, and OcrTextExtractor.
 */
class CaptureSessionManager(
    private val context: Context,
    private val repository: CaptureRepository,
    private val preferences: PreferencesRepository,
    private val stitcher: BitmapStitcher,
    private val ocrExtractor: OcrTextExtractor
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(CaptureSessionState())
    val state: StateFlow<CaptureSessionState> = _state.asStateFlow()

    private val sessionDir: File
        get() = File(context.cacheDir, "capture_session").apply { mkdirs() }

    private val capturedFiles = ArrayList<File>()
    private var previousFrame: Bitmap? = null
    private var activeSettings: CaptureSettings = CaptureSettings()
    private var autoLoopJob: Job? = null
    private var captureService: ScreenCaptureService? = null
    private var overlayManager: FloatingOverlayManager? = null
    private var consecutiveDuplicates = 0

    fun attachService(service: ScreenCaptureService) {
        captureService = service
        scope.launch {
            activeSettings = preferences.settingsFlow.first()
            clearSessionBuffer()
            _state.value = CaptureSessionState(
                phase = CapturePhase.READY,
                capturedFrames = 0,
                maxFrames = activeSettings.maxFrames,
                statusMessage = "Ready to capture"
            )
            ensureOverlay().show()
            updateOverlay()
        }
    }

    fun detachService() {
        autoLoopJob?.cancel()
        autoLoopJob = null
        overlayManager?.dismiss()
        overlayManager = null
        captureService = null
    }

    fun onProjectionRevokedExternally() {
        autoLoopJob?.cancel()
        autoLoopJob = null
        overlayManager?.dismiss()
        if (capturedFiles.isNotEmpty() && _state.value.phase != CapturePhase.STITCHING) {
            stopAndStitch()
        } else {
            clearSessionBuffer()
            _state.value = CaptureSessionState(phase = CapturePhase.IDLE)
        }
    }

    fun manualCaptureStep() {
        val current = _state.value
        if (current.phase == CapturePhase.AUTO_SCROLLING ||
            current.phase == CapturePhase.STITCHING ||
            current.phase == CapturePhase.EXTRACTING_OCR
        ) return

        scope.launch {
            activeSettings = preferences.settingsFlow.first()
            _state.value = _state.value.copy(
                phase = CapturePhase.CAPTURING_STEP,
                statusMessage = "Capturing frame…"
            )
            updateOverlay()

            val bitmap = captureSingleFrameHidden()
            if (bitmap == null) {
                _state.value = _state.value.copy(
                    phase = CapturePhase.READY,
                    statusMessage = "Frame unavailable — try again"
                )
                updateOverlay()
                return@launch
            }

            val saved = appendFrame(bitmap)
            vibrateLight()
            _state.value = _state.value.copy(
                phase = if (saved) CapturePhase.READY else CapturePhase.END_REACHED,
                capturedFrames = capturedFiles.size,
                statusMessage = if (saved) "Captured frame ${capturedFiles.size}" else "No scroll change detected"
            )
            updateOverlay()
            captureService?.updateNotification(_state.value.capturedFrames)
        }
    }

    fun toggleAutoScroll() {
        if (autoLoopJob?.isActive == true) {
            autoLoopJob?.cancel()
            autoLoopJob = null
            _state.value = _state.value.copy(
                phase = CapturePhase.READY,
                statusMessage = "Paused at ${capturedFiles.size} frames"
            )
            updateOverlay()
            return
        }

        val accessibility = AutoScrollAccessibilityService.instance
        if (accessibility == null) {
            _state.value = _state.value.copy(
                phase = CapturePhase.READY,
                statusMessage = "Enable Accessibility for Auto-Scroll (or tap Step)"
            )
            updateOverlay()
            return
        }

        autoLoopJob = scope.launch {
            activeSettings = preferences.settingsFlow.first()
            consecutiveDuplicates = 0
            _state.value = _state.value.copy(
                phase = CapturePhase.AUTO_SCROLLING,
                maxFrames = activeSettings.maxFrames,
                statusMessage = "Auto-scrolling…"
            )
            updateOverlay()

            while (capturedFiles.size < activeSettings.maxFrames) {
                val frame = captureSingleFrameHidden()
                if (frame == null) {
                    _state.value = _state.value.copy(
                        phase = CapturePhase.READY,
                        statusMessage = "Screen frame unavailable"
                    )
                    updateOverlay()
                    break
                }

                val isDuplicate = previousFrame?.let { prev ->
                    stitcher.isDuplicateFrame(
                        prev = prev,
                        curr = frame,
                        headerCropPercent = activeSettings.headerCropPercent,
                        footerCropPercent = activeSettings.footerCropPercent
                    )
                } ?: false

                if (isDuplicate) {
                    frame.recycle()
                    consecutiveDuplicates++
                    if (consecutiveDuplicates >= 2) {
                        vibrateLight()
                        _state.value = _state.value.copy(
                            phase = CapturePhase.END_REACHED,
                            statusMessage = "Reached end of page"
                        )
                        updateOverlay()
                        delay(450L)
                        stopAndStitch()
                        return@launch
                    }
                } else {
                    consecutiveDuplicates = 0
                    saveFrameToDisk(frame)
                    previousFrame?.recycle()
                    previousFrame = frame
                    _state.value = _state.value.copy(
                        capturedFrames = capturedFiles.size,
                        statusMessage = "Captured ${capturedFiles.size}/${activeSettings.maxFrames}"
                    )
                    updateOverlay()
                    captureService?.updateNotification(capturedFiles.size)
                }

                if (capturedFiles.size >= activeSettings.maxFrames) {
                    _state.value = _state.value.copy(
                        phase = CapturePhase.END_REACHED,
                        statusMessage = "Max frames reached — stitching"
                    )
                    updateOverlay()
                    stopAndStitch()
                    return@launch
                }

                // Dispatch swipe-up gesture to scroll underlying app/webpage
                val activeAccessibility = AutoScrollAccessibilityService.instance
                if (activeAccessibility == null) {
                    _state.value = _state.value.copy(
                        phase = CapturePhase.READY,
                        statusMessage = "Accessibility stopped"
                    )
                    updateOverlay()
                    break
                }
                val gestureOk = activeAccessibility.performScrollDownGesture(
                    distanceFraction = activeSettings.scrollDistanceFraction,
                    durationMs = 420L
                )
                if (!gestureOk) {
                    _state.value = _state.value.copy(
                        phase = CapturePhase.READY,
                        statusMessage = "Scroll paused"
                    )
                    updateOverlay()
                    break
                }

                // Wait configured settle interval so scroll momentum stops before next capture
                delay(activeSettings.scrollIntervalMs)
            }
        }
    }

    fun stopAndStitch() {
        autoLoopJob?.cancel()
        autoLoopJob = null

        val filesSnapshot = capturedFiles.toList()
        if (filesSnapshot.isEmpty()) {
            cancelSession()
            return
        }

        overlayManager?.dismiss()
        overlayManager = null
        captureService?.stopProjectionOnly()

        scope.launch {
            try {
                _state.value = CaptureSessionState(
                    phase = CapturePhase.STITCHING,
                    capturedFrames = filesSnapshot.size,
                    maxFrames = activeSettings.maxFrames,
                    stitchProgress = 0.05f,
                    statusMessage = "Stitching ${filesSnapshot.size} frames…"
                )
                captureService?.updateStitchingNotification(filesSnapshot.size)

                val settings = preferences.settingsFlow.first()
                val stitched = stitcher.stitchFiles(
                    frameFiles = filesSnapshot,
                    headerCropPercent = settings.headerCropPercent,
                    footerCropPercent = settings.footerCropPercent,
                    onProgress = { p ->
                        _state.value = _state.value.copy(stitchProgress = p)
                    }
                )

                val savedCapture = repository.saveNewCapture(
                    bitmap = stitched,
                    frameCount = filesSnapshot.size
                )
                stitched.recycle()

                // Auto-extract OCR text offline if enabled
                if (settings.autoOcrEnabled) {
                    _state.value = _state.value.copy(
                        phase = CapturePhase.EXTRACTING_OCR,
                        latestCaptureId = savedCapture.id,
                        ocrProgress = 0.05f,
                        statusMessage = "Indexing searchable text (ML Kit)…"
                    )
                    repository.updateOcrResult(savedCapture.id, "", emptyList(), OcrStatus.PROCESSING)
                    runCatching {
                        val result = ocrExtractor.extractFromFile(
                            filePath = savedCapture.filePath,
                            onProgress = { p ->
                                _state.value = _state.value.copy(ocrProgress = p)
                            }
                        )
                        repository.updateOcrResult(
                            id = savedCapture.id,
                            fullText = result.fullText,
                            blocks = result.blocks,
                            status = OcrStatus.DONE
                        )
                    }.onFailure {
                        repository.updateOcrResult(savedCapture.id, "", emptyList(), OcrStatus.FAILED)
                    }
                }

                clearSessionBuffer()
                vibrateLight()
                _state.value = CaptureSessionState(
                    phase = CapturePhase.COMPLETE,
                    capturedFrames = filesSnapshot.size,
                    latestCaptureId = savedCapture.id,
                    statusMessage = "Stitch complete"
                )
                captureService?.stopSelfService()
                bringAppToEditor(savedCapture.id)
            } catch (e: Exception) {
                clearSessionBuffer()
                _state.value = CaptureSessionState(
                    phase = CapturePhase.ERROR,
                    errorMessage = e.message ?: "Failed to stitch screenshot"
                )
                captureService?.stopSelfService()
            }
        }
    }

    fun cancelSession() {
        autoLoopJob?.cancel()
        autoLoopJob = null
        overlayManager?.dismiss()
        overlayManager = null
        clearSessionBuffer()
        _state.value = CaptureSessionState(phase = CapturePhase.IDLE)
        captureService?.stopSelfService()
    }

    fun acknowledgeCompleteOrError() {
        if (_state.value.phase == CapturePhase.COMPLETE || _state.value.phase == CapturePhase.ERROR) {
            _state.value = CaptureSessionState(phase = CapturePhase.IDLE)
        }
    }

    private suspend fun captureSingleFrameHidden(): Bitmap? {
        val service = captureService ?: return null
        overlayManager?.setHiddenForCapture(true)
        // Give WindowManager ~130ms so the overlay vanishes from the compositor buffer
        delay(130L)
        val bitmap = service.captureFrame()
        overlayManager?.setHiddenForCapture(false)
        return bitmap
    }

    private suspend fun appendFrame(bitmap: Bitmap): Boolean {
        val isDuplicate = previousFrame?.let { prev ->
            stitcher.isDuplicateFrame(
                prev = prev,
                curr = bitmap,
                headerCropPercent = activeSettings.headerCropPercent,
                footerCropPercent = activeSettings.footerCropPercent
            )
        } ?: false

        return if (isDuplicate && capturedFiles.isNotEmpty()) {
            bitmap.recycle()
            false
        } else {
            saveFrameToDisk(bitmap)
            previousFrame?.recycle()
            previousFrame = bitmap
            true
        }
    }

    private suspend fun saveFrameToDisk(bitmap: Bitmap) = withContext(Dispatchers.IO) {
        val file = File(sessionDir, "frame_${capturedFiles.size.toString().padStart(3, '0')}.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        capturedFiles.add(file)
    }

    private fun clearSessionBuffer() {
        previousFrame?.recycle()
        previousFrame = null
        capturedFiles.clear()
        sessionDir.listFiles()?.forEach { it.delete() }
    }

    private fun ensureOverlay(): FloatingOverlayManager {
        return overlayManager ?: FloatingOverlayManager(
            context = context,
            onToggleAuto = { toggleAutoScroll() },
            onManualStep = { manualCaptureStep() },
            onStopAndStitch = { stopAndStitch() },
            onCancel = { cancelSession() }
        ).also { overlayManager = it }
    }

    private fun updateOverlay() {
        overlayManager?.updateState(_state.value)
    }

    private fun bringAppToEditor(captureId: Long) {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(MainActivity.EXTRA_OPEN_CAPTURE_ID, captureId)
        }
        context.startActivity(intent)
    }

    private fun vibrateLight() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        vibrator?.vibrate(VibrationEffect.createOneShot(28L, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}
