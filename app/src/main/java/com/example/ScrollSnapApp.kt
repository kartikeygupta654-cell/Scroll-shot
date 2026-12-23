package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.example.data.local.AppDatabase
import com.example.data.local.PreferencesRepository
import com.example.data.repository.CaptureRepository
import com.example.domain.ocr.OcrTextExtractor
import com.example.domain.stitch.BitmapStitcher
import com.example.service.CaptureSessionManager

class ScrollSnapApp : Application() {

    lateinit var database: AppDatabase
        private set
    lateinit var preferencesRepository: PreferencesRepository
        private set
    lateinit var captureRepository: CaptureRepository
        private set
    lateinit var bitmapStitcher: BitmapStitcher
        private set
    lateinit var ocrExtractor: OcrTextExtractor
        private set
    lateinit var sessionManager: CaptureSessionManager
        private set

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()

        database = AppDatabase.getInstance(this)
        preferencesRepository = PreferencesRepository(this)
        captureRepository = CaptureRepository(this, database.captureDao())
        bitmapStitcher = BitmapStitcher()
        ocrExtractor = OcrTextExtractor()
        sessionManager = CaptureSessionManager(
            context = this,
            repository = captureRepository,
            preferences = preferencesRepository,
            stitcher = bitmapStitcher,
            ocrExtractor = ocrExtractor
        )
    }

    private fun createNotificationChannels() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_CAPTURE_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_CAPTURE_ID = "scrollsnap_capture_channel"
    }
}
