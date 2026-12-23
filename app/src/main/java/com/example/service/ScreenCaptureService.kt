package com.example.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.example.ScrollSnapApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android 14+ / 15+ compliant Foreground Service (`foregroundServiceType="mediaProjection"`)
 * owning the MediaProjection session, VirtualDisplay, and ImageReader frame capture pipeline.
 */
class ScreenCaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null

    private var captureWidth = 1080
    private var captureHeight = 2400
    private var captureDensity = DisplayMetrics.DENSITY_HIGH
    private var projectionStopped = false

    private val sessionManager: CaptureSessionManager
        get() = (application as ScrollSnapApp).sessionManager

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            projectionStopped = true
            releaseProjectionResources()
            sessionManager.onProjectionRevokedExternally()
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (width > 64 && height > 64 && (width != captureWidth || height != captureHeight)) {
                captureWidth = width
                captureHeight = height
                recreateSurface(width, height)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        handlerThread = HandlerThread("ScrollSnapProjectionThread").also {
            it.start()
            backgroundHandler = Handler(it.looper)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                // MUST call startForeground with mediaProjection type BEFORE getMediaProjection()
                startForegroundWithType(buildNotification(getString(R.string.notif_capture_title)))

                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    stopSelfService()
                    return START_NOT_STICKY
                }

                initProjection(resultCode, resultData)
                sessionManager.attachService(this)
            }
            ACTION_STOP_STITCH -> {
                sessionManager.stopAndStitch()
            }
            ACTION_CANCEL -> {
                sessionManager.cancelSession()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        releaseProjectionResources()
        sessionManager.detachService()
        handlerThread?.quitSafely()
        handlerThread = null
        backgroundHandler = null
        super.onDestroy()
    }

    private fun initProjection(resultCode: Int, data: Intent) {
        releaseProjectionResources()
        projectionStopped = false

        val bounds = resolveDisplayBounds()
        captureWidth = bounds.width().coerceAtLeast(320)
        captureHeight = bounds.height().coerceAtLeast(480)
        captureDensity = resources.displayMetrics.densityDpi

        val projectionManager = getSystemService(MediaProjectionManager::class.java)
        val projection = projectionManager.getMediaProjection(resultCode, data) ?: run {
            stopSelfService()
            return
        }
        mediaProjection = projection

        // Required on Android 14+: register callback BEFORE createVirtualDisplay()
        projection.registerCallback(projectionCallback, backgroundHandler)

        val reader = ImageReader.newInstance(
            captureWidth,
            captureHeight,
            PixelFormat.RGBA_8888,
            2
        )
        imageReader = reader

        virtualDisplay = projection.createVirtualDisplay(
            "ScrollSnapDisplay",
            captureWidth,
            captureHeight,
            captureDensity,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            backgroundHandler
        )
    }

    private fun recreateSurface(width: Int, height: Int) {
        val display = virtualDisplay ?: return
        val oldReader = imageReader
        val newReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = newReader
        display.resize(width, height, captureDensity)
        display.surface = newReader.surface
        oldReader?.close()
    }

    /**
     * Grabs the latest rendered frame from ImageReader as a clean ARGB_8888 Bitmap,
     * properly stripping any GPU rowStride padding.
     */
    suspend fun captureFrame(): Bitmap? = withContext(Dispatchers.IO) {
        if (projectionStopped) return@withContext null
        val reader = imageReader ?: return@withContext null

        var attempts = 0
        while (attempts < 10) {
            val image: Image? = runCatching { reader.acquireLatestImage() }.getOrNull()
            if (image != null) {
                try {
                    return@withContext imageToBitmap(image)
                } finally {
                    image.close()
                }
            }
            attempts++
            kotlinx.coroutines.delay(45L)
        }
        null
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val width = image.width
        val height = image.height
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * width

        val paddedWidth = width + if (pixelStride > 0) rowPadding / pixelStride else 0
        val tempBitmap = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        tempBitmap.copyPixelsFromBuffer(buffer)

        return if (paddedWidth == width) {
            tempBitmap
        } else {
            val cropped = Bitmap.createBitmap(tempBitmap, 0, 0, width, height)
            tempBitmap.recycle()
            cropped
        }
    }

    fun updateNotification(frameCount: Int) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(
            NOTIFICATION_ID,
            buildNotification(getString(R.string.notif_capture_active, frameCount))
        )
    }

    fun updateStitchingNotification(frameCount: Int) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(
            NOTIFICATION_ID,
            buildNotification(getString(R.string.notif_capture_stitching, frameCount), ongoingActions = false)
        )
    }

    fun stopProjectionOnly() {
        releaseProjectionResources()
    }

    fun stopSelfService() {
        releaseProjectionResources()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releaseProjectionResources() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        }
        mediaProjection = null
    }

    private fun startForegroundWithType(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun buildNotification(contentText: String, ongoingActions: Boolean = true): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = NotificationCompat.Builder(this, ScrollSnapApp.CHANNEL_CAPTURE_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(contentText)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (ongoingActions) {
            val stopIntent = PendingIntent.getService(
                this,
                1,
                Intent(this, ScreenCaptureService::class.java).apply { action = ACTION_STOP_STITCH },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val cancelIntent = PendingIntent.getService(
                this,
                2,
                Intent(this, ScreenCaptureService::class.java).apply { action = ACTION_CANCEL },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(0, getString(R.string.notif_action_stop), stopIntent)
            builder.addAction(0, getString(R.string.notif_action_cancel), cancelIntent)
        }

        return builder.build()
    }

    private fun resolveDisplayBounds(): Rect {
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
        const val NOTIFICATION_ID = 1042
        const val ACTION_START = "com.example.action.START_CAPTURE"
        const val ACTION_STOP_STITCH = "com.example.action.STOP_STITCH"
        const val ACTION_CANCEL = "com.example.action.CANCEL_CAPTURE"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        fun startCaptureIntent(context: Context, resultCode: Int, data: Intent): Intent {
            return Intent(context, ScreenCaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
        }
    }
}
