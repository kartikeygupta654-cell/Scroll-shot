package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.CaptureSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "scrollsnap_prefs")

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val SCROLL_INTERVAL_MS = longPreferencesKey("scroll_interval_ms")
        val SCROLL_DISTANCE = floatPreferencesKey("scroll_distance_fraction")
        val HEADER_CROP = floatPreferencesKey("header_crop_percent")
        val FOOTER_CROP = floatPreferencesKey("footer_crop_percent")
        val MAX_FRAMES = intPreferencesKey("max_frames")
        val AUTO_OCR = booleanPreferencesKey("auto_ocr_enabled")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_completed")
    }

    val settingsFlow: Flow<CaptureSettings> = context.dataStore.data.map { prefs ->
        CaptureSettings(
            scrollIntervalMs = prefs[Keys.SCROLL_INTERVAL_MS] ?: 950L,
            scrollDistanceFraction = prefs[Keys.SCROLL_DISTANCE] ?: 0.56f,
            headerCropPercent = prefs[Keys.HEADER_CROP] ?: 0.08f,
            footerCropPercent = prefs[Keys.FOOTER_CROP] ?: 0.06f,
            maxFrames = prefs[Keys.MAX_FRAMES] ?: 18,
            autoOcrEnabled = prefs[Keys.AUTO_OCR] ?: true,
            onboardingCompleted = prefs[Keys.ONBOARDING_DONE] ?: false
        )
    }

    suspend fun setScrollInterval(ms: Long) {
        context.dataStore.edit { it[Keys.SCROLL_INTERVAL_MS] = ms.coerceIn(500L, 2500L) }
    }

    suspend fun setScrollDistance(fraction: Float) {
        context.dataStore.edit { it[Keys.SCROLL_DISTANCE] = fraction.coerceIn(0.35f, 0.72f) }
    }

    suspend fun setHeaderCrop(percent: Float) {
        context.dataStore.edit { it[Keys.HEADER_CROP] = percent.coerceIn(0f, 0.20f) }
    }

    suspend fun setFooterCrop(percent: Float) {
        context.dataStore.edit { it[Keys.FOOTER_CROP] = percent.coerceIn(0f, 0.18f) }
    }

    suspend fun setMaxFrames(count: Int) {
        context.dataStore.edit { it[Keys.MAX_FRAMES] = count.coerceIn(5, 35) }
    }

    suspend fun setAutoOcr(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_OCR] = enabled }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.dataStore.edit { it[Keys.ONBOARDING_DONE] = completed }
    }
}
