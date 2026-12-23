package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * AccessibilityService that ONLY dispatches vertical swipe-up gestures when the user
 * triggers Auto-Scroll Capture from the floating toolbar. Does not read window content.
 */
class AutoScrollAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally unused: ScrollSnap does not inspect or log accessibility content.
    }

    override fun onInterrupt() {
        // No continuous feedback queue to clear.
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    /**
     * Dispatches a steady swipe-up gesture across the middle of the screen to scroll down.
     * Returns true if the system completed the gesture, false if cancelled or rejected.
     */
    suspend fun performScrollDownGesture(
        distanceFraction: Float = 0.56f,
        durationMs: Long = 420L
    ): Boolean {
        val bounds = getDisplayBounds()
        val width = bounds.width().coerceAtLeast(320)
        val height = bounds.height().coerceAtLeast(480)

        // Start slightly above bottom nav bar / keyboard region and swipe straight up
        val centerX = width * 0.5f
        val startY = height * 0.78f
        val swipeDelta = (height * distanceFraction.coerceIn(0.30f, 0.68f))
        val endY = (startY - swipeDelta).coerceAtLeast(height * 0.14f)

        val path = Path().apply {
            moveTo(centerX, startY)
            lineTo(centerX, endY)
        }

        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(220L, 900L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        return suspendCancellableCoroutine { cont ->
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                mainHandler
            )
            if (!dispatched && cont.isActive) {
                cont.resume(false)
            }
        }
    }

    private fun getDisplayBounds(): Rect {
        val wm = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.maximumWindowMetrics.bounds
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            Rect(0, 0, metrics.widthPixels, metrics.heightPixels)
        }
    }

    companion object {
        @Volatile
        var instance: AutoScrollAccessibilityService? = null
            private set
    }
}
