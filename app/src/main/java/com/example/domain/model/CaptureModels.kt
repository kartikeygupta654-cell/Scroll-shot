package com.example.domain.model

enum class OcrStatus(val key: String) {
    NONE("none"),
    PROCESSING("processing"),
    DONE("done"),
    FAILED("failed");

    companion object {
        fun fromKey(key: String): OcrStatus =
            entries.firstOrNull { it.key == key } ?: NONE
    }
}

data class OcrBlock(
    val text: String,
    val lineCount: Int = 1
)

data class CaptureItem(
    val id: Long,
    val title: String,
    val filePath: String,
    val width: Int,
    val height: Int,
    val frameCount: Int,
    val fileSizeBytes: Long,
    val createdAt: Long,
    val ocrText: String,
    val ocrBlocks: List<OcrBlock>,
    val ocrStatus: OcrStatus,
    val galleryUri: String? = null
)

data class CaptureSettings(
    val scrollIntervalMs: Long = 950L,
    val scrollDistanceFraction: Float = 0.56f,
    val headerCropPercent: Float = 0.08f,
    val footerCropPercent: Float = 0.06f,
    val maxFrames: Int = 18,
    val autoOcrEnabled: Boolean = true,
    val onboardingCompleted: Boolean = false
)

data class PermissionStatus(
    val hasOverlayPermission: Boolean = false,
    val hasAccessibilityPermission: Boolean = false,
    val hasNotificationPermission: Boolean = true
) {
    val allCoreGranted: Boolean
        get() = hasOverlayPermission && hasAccessibilityPermission
}

enum class CapturePhase {
    IDLE,
    READY,
    CAPTURING_STEP,
    AUTO_SCROLLING,
    END_REACHED,
    STITCHING,
    EXTRACTING_OCR,
    COMPLETE,
    ERROR
}

data class CaptureSessionState(
    val phase: CapturePhase = CapturePhase.IDLE,
    val capturedFrames: Int = 0,
    val maxFrames: Int = 18,
    val statusMessage: String = "",
    val latestCaptureId: Long? = null,
    val stitchProgress: Float = 0f,
    val ocrProgress: Float = 0f,
    val errorMessage: String? = null
)
