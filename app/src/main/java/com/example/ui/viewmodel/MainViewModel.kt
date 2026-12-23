package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ScrollSnapApp
import com.example.domain.model.CaptureItem
import com.example.domain.model.CaptureSessionState
import com.example.domain.model.CaptureSettings
import com.example.domain.model.OcrStatus
import com.example.domain.model.PermissionStatus
import com.example.util.PermissionHelper
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface UiEvent {
    data class ShowMessage(val message: String) : UiEvent
    data class ShareImage(val captureId: Long) : UiEvent
    data class ShareText(val text: String, val title: String) : UiEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as ScrollSnapApp
    private val repository = app.captureRepository
    private val preferences = app.preferencesRepository
    private val ocrExtractor = app.ocrExtractor
    private val sessionManager = app.sessionManager

    val settings: StateFlow<CaptureSettings> = preferences.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), CaptureSettings())

    val sessionState: StateFlow<CaptureSessionState> = sessionManager.state

    private val _permissions = MutableStateFlow(PermissionHelper.checkStatus(application))
    val permissions: StateFlow<PermissionStatus> = _permissions.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val allCaptures: StateFlow<List<CaptureItem>> = repository.allCaptures
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredCaptures: StateFlow<List<CaptureItem>> = _searchQuery
        .flatMapLatest { query -> repository.searchCaptures(query) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _ocrRunningId = MutableStateFlow<Long?>(null)
    val ocrRunningId: StateFlow<Long?> = _ocrRunningId.asStateFlow()

    private val _ocrProgress = MutableStateFlow(0f)
    val ocrProgress: StateFlow<Float> = _ocrProgress.asStateFlow()

    private val _isCroppingBusy = MutableStateFlow(false)
    val isCroppingBusy: StateFlow<Boolean> = _isCroppingBusy.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>()
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    fun observeCapture(id: Long): Flow<CaptureItem?> = repository.observeCapture(id)

    fun refreshPermissions() {
        _permissions.value = PermissionHelper.checkStatus(getApplication())
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun updateScrollInterval(ms: Long) {
        viewModelScope.launch { preferences.setScrollInterval(ms) }
    }

    fun updateScrollDistance(fraction: Float) {
        viewModelScope.launch { preferences.setScrollDistance(fraction) }
    }

    fun updateHeaderCrop(percent: Float) {
        viewModelScope.launch { preferences.setHeaderCrop(percent) }
    }

    fun updateFooterCrop(percent: Float) {
        viewModelScope.launch { preferences.setFooterCrop(percent) }
    }

    fun updateMaxFrames(count: Int) {
        viewModelScope.launch { preferences.setMaxFrames(count) }
    }

    fun updateAutoOcr(enabled: Boolean) {
        viewModelScope.launch { preferences.setAutoOcr(enabled) }
    }

    fun completeOnboarding() {
        viewModelScope.launch { preferences.setOnboardingCompleted(true) }
    }

    fun acknowledgeSessionResult() {
        sessionManager.acknowledgeCompleteOrError()
    }

    fun runOcr(captureId: Long) {
        if (_ocrRunningId.value != null) return
        viewModelScope.launch {
            val item = repository.getCapture(captureId) ?: return@launch
            _ocrRunningId.value = captureId
            _ocrProgress.value = 0.05f
            repository.updateOcrResult(captureId, item.ocrText, item.ocrBlocks, OcrStatus.PROCESSING)

            runCatching {
                ocrExtractor.extractFromFile(item.filePath) { progress ->
                    _ocrProgress.value = progress
                }
            }.onSuccess { result ->
                repository.updateOcrResult(captureId, result.fullText, result.blocks, OcrStatus.DONE)
                val msg = if (result.blocks.isEmpty()) {
                    "No readable text detected"
                } else {
                    "Extracted ${result.blocks.size} text block${if (result.blocks.size == 1) "" else "s"}"
                }
                _events.emit(UiEvent.ShowMessage(msg))
            }.onFailure { err ->
                repository.updateOcrResult(captureId, item.ocrText, item.ocrBlocks, OcrStatus.FAILED)
                _events.emit(UiEvent.ShowMessage(err.message ?: "OCR extraction failed"))
            }

            _ocrRunningId.value = null
            _ocrProgress.value = 0f
        }
    }

    fun applyCrop(captureId: Long, topFraction: Float, bottomFraction: Float) {
        if (_isCroppingBusy.value) return
        viewModelScope.launch {
            _isCroppingBusy.value = true
            repository.saveCroppedCapture(
                id = captureId,
                topFraction = topFraction,
                bottomFraction = bottomFraction
            ).onSuccess {
                _events.emit(UiEvent.ShowMessage("Crop applied"))
            }.onFailure { err ->
                _events.emit(UiEvent.ShowMessage(err.message ?: "Failed to crop image"))
            }
            _isCroppingBusy.value = false
        }
    }

    fun renameCapture(captureId: Long, newTitle: String) {
        viewModelScope.launch {
            repository.updateTitle(captureId, newTitle)
            _events.emit(UiEvent.ShowMessage("Renamed"))
        }
    }

    fun saveToGallery(captureId: Long) {
        viewModelScope.launch {
            repository.exportToGallery(captureId)
                .onSuccess {
                    _events.emit(UiEvent.ShowMessage("Saved to Pictures/ScrollSnap"))
                }
                .onFailure { err ->
                    _events.emit(UiEvent.ShowMessage(err.message ?: "Could not save to gallery"))
                }
        }
    }

    fun requestShareImage(captureId: Long) {
        viewModelScope.launch { _events.emit(UiEvent.ShareImage(captureId)) }
    }

    fun requestShareText(title: String, text: String) {
        viewModelScope.launch { _events.emit(UiEvent.ShareText(text = text, title = title)) }
    }

    fun deleteCapture(captureId: Long, onDeleted: () -> Unit = {}) {
        viewModelScope.launch {
            repository.deleteCapture(captureId)
            _events.emit(UiEvent.ShowMessage("Screenshot deleted"))
            onDeleted()
        }
    }

    fun getShareUri(item: CaptureItem) = repository.getShareUri(item)
}
