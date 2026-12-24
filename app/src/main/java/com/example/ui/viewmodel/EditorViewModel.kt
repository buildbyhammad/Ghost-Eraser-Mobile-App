package com.example.ui.viewmodel

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.StudioBackendStatus
import com.example.data.local.TextMaskRegionEntity
import com.example.data.local.VideoProjectEntity
import com.example.data.repository.ColabRequiredException
import com.example.data.repository.StudioRepository
import com.example.media.InpaintShaderState
import com.example.media.InpaintShaderStateHolder
import com.example.ui.components.TimelineSnapEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

enum class ProcessingPhase {
    IDLE,
    DETECTING,
    CLEANING
}

enum class EraseModelOption(val apiValue: String, val displayName: String, val tag: String) {
    LAMA("lama", "Big-LaMa AI", "Best"),
    TELEA("telea", "Telea", "Fast"),
    NS("ns", "Navier-Stokes", "Smooth")
}

data class EditorUiState(
    val project: VideoProjectEntity? = null,
    val masks: List<TextMaskRegionEntity> = emptyList(),
    val selectedMaskId: Long? = null,
    val isVideoSelected: Boolean = false,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val markers: List<Long> = emptyList(),
    val isSnapEnabled: Boolean = true,
    val activeSnapGuideMs: Long? = null,
    val playheadMs: Long = 0L,
    val isPlaying: Boolean = false,
    val filmstrip: List<Bitmap> = emptyList(),
    val isErasePreviewEnabled: Boolean = true,
    val isCompareMode: Boolean = false,
    val compareSplitFraction: Float = 0.5f,
    val processingPhase: ProcessingPhase = ProcessingPhase.IDLE,
    val processingProgress: Float = 0f,
    val processingStage: String = "",
    val selectedModel: EraseModelOption = EraseModelOption.LAMA,
    val featherPx: Int = 9,
    val dilatePx: Int = 6,
    val cleanedVideoFile: File? = null,
    val isViewingCleaned: Boolean = false,
    val isExportingToGallery: Boolean = false,
    val showExportSheet: Boolean = false,
    val showColabSheet: Boolean = false,
    val exportedToGallery: Boolean = false,
    val toastMessage: String? = null
) {
    val isProcessing: Boolean
        get() = processingPhase != ProcessingPhase.IDLE
    val isCleaned: Boolean
        get() = cleanedVideoFile != null && cleanedVideoFile.exists()
    val hasActiveTrim: Boolean
        get() {
            val dur = project?.durationMs ?: 0L
            return dur > 0L && (trimStartMs > 40L || (trimEndMs in 1L until (dur - 40L)))
        }
}

class EditorViewModel(
    private val projectId: Long,
    private val repository: StudioRepository,
    private val initialPreset: String = "none"
) : ViewModel() {

    val shaderStateHolder = InpaintShaderStateHolder()

    val backendStatus: StateFlow<StudioBackendStatus> = repository.backendStatusFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StudioBackendStatus())

    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private var filmstripLoadedPath: String? = null
    private var trimInitializedForProject: Long? = null
    private var presetApplied: Boolean = false

    init {
        viewModelScope.launch {
            combine(
                repository.observeProject(projectId),
                repository.observeMasks(projectId)
            ) { project, masks -> project to masks }
                .collect { (project, masks) ->
                    val currentSelected = _uiState.value.selectedMaskId
                    val validSelected = if (masks.any { it.id == currentSelected }) {
                        currentSelected
                    } else {
                        null
                    }
                    val existingCleaned = project?.exportedVideoPath
                        ?.let { File(it) }
                        ?.takeIf { it.exists() }

                    val shouldInitTrim = project != null && trimInitializedForProject != project.id
                    if (shouldInitTrim && project != null) {
                        trimInitializedForProject = project.id
                    }

                    _uiState.update { state ->
                        val dur = project?.durationMs?.coerceAtLeast(1000L) ?: state.trimEndMs
                        state.copy(
                            project = project,
                            masks = masks,
                            selectedMaskId = validSelected,
                            trimStartMs = if (shouldInitTrim) 0L else state.trimStartMs.coerceIn(0L, (dur - 400L).coerceAtLeast(0L)),
                            trimEndMs = if (shouldInitTrim) dur else state.trimEndMs.coerceIn(400L.coerceAtMost(dur), dur),
                            cleanedVideoFile = state.cleanedVideoFile ?: existingCleaned
                        )
                    }
                    syncShaderState()

                    if (project != null && !presetApplied) {
                        presetApplied = true
                        applyInitialPresetIfNeeded(project, masks)
                    }

                    if (project != null && filmstripLoadedPath != project.localVideoPath) {
                        filmstripLoadedPath = project.localVideoPath
                        loadFilmstrip(project.localVideoPath, project.durationMs)
                    }
                }
        }
    }

    private fun applyInitialPresetIfNeeded(project: VideoProjectEntity, existingMasks: List<TextMaskRegionEntity>) {
        when (initialPreset) {
            "watermark" -> {
                if (existingMasks.isEmpty()) {
                    addWatermarkMask()
                }
            }
            "trim" -> {
                _uiState.update { it.copy(isVideoSelected = true, selectedMaskId = null) }
            }
        }
    }

    private fun loadFilmstrip(videoPath: String, durationMs: Long) {
        viewModelScope.launch {
            val frames = repository.extractFilmstrip(videoPath, durationMs, frameCount = 20)
            _uiState.update { it.copy(filmstrip = frames) }
        }
    }

    private fun syncShaderState() {
        val state = _uiState.value
        val smoothMode = when (state.selectedModel) {
            EraseModelOption.LAMA -> 0
            EraseModelOption.TELEA -> 1
            EraseModelOption.NS -> 2
        }
        val previewMasks = if (state.isViewingCleaned) emptyList() else state.masks
        shaderStateHolder.update(
            InpaintShaderState(
                masks = previewMasks,
                isErasePreviewEnabled = state.isErasePreviewEnabled && !state.isViewingCleaned,
                isCompareMode = state.isCompareMode && !state.isViewingCleaned,
                compareSplitX = state.compareSplitFraction,
                featherPx = state.featherPx,
                dilatePx = state.dilatePx,
                smoothMode = smoothMode
            )
        )
    }

    fun updatePlayhead(positionMs: Long) {
        val dur = _uiState.value.project?.durationMs?.coerceAtLeast(1000L) ?: Long.MAX_VALUE
        _uiState.update { it.copy(playheadMs = positionMs.coerceIn(0L, dur)) }
    }

    fun setPlaying(playing: Boolean) {
        _uiState.update { it.copy(isPlaying = playing) }
    }

    fun selectMask(maskId: Long?) {
        _uiState.update {
            it.copy(
                selectedMaskId = maskId,
                isVideoSelected = if (maskId != null) false else it.isVideoSelected,
                isViewingCleaned = false
            )
        }
        syncShaderState()
    }

    fun selectVideoClip(selected: Boolean = !_uiState.value.isVideoSelected) {
        _uiState.update {
            it.copy(
                isVideoSelected = selected,
                selectedMaskId = if (selected) null else it.selectedMaskId
            )
        }
    }

    fun updateVideoTrim(startMs: Long, endMs: Long) {
        val maxDur = _uiState.value.project?.durationMs?.coerceAtLeast(1000L) ?: 6000L
        val safeStart = startMs.coerceIn(0L, (maxDur - 400L).coerceAtLeast(0L))
        val safeEnd = endMs.coerceIn((safeStart + 400L).coerceAtMost(maxDur), maxDur)
        _uiState.update { state ->
            state.copy(
                trimStartMs = safeStart,
                trimEndMs = safeEnd,
                playheadMs = state.playheadMs.coerceIn(safeStart, safeEnd)
            )
        }
    }

    fun resetVideoTrim() {
        val maxDur = _uiState.value.project?.durationMs?.coerceAtLeast(1000L) ?: 6000L
        _uiState.update { it.copy(trimStartMs = 0L, trimEndMs = maxDur) }
    }

    fun toggleMarkerAtPlayhead() {
        val pos = _uiState.value.playheadMs
        val existing = TimelineSnapEngine.findNearestMarker(pos, _uiState.value.markers, toleranceMs = 240L)
        if (existing != null) {
            removeMarker(existing)
        } else {
            _uiState.update { state ->
                val updated = (state.markers + pos).distinct().sorted()
                state.copy(markers = updated, toastMessage = "Marker added")
            }
        }
    }

    fun removeMarker(markerMs: Long) {
        _uiState.update { state ->
            state.copy(
                markers = state.markers.filterNot { it == markerMs },
                toastMessage = "Marker removed"
            )
        }
    }

    fun clearAllMarkers() {
        _uiState.update { it.copy(markers = emptyList(), toastMessage = "Markers cleared") }
    }

    fun toggleSnap() {
        _uiState.update { state ->
            val next = !state.isSnapEnabled
            state.copy(
                isSnapEnabled = next,
                activeSnapGuideMs = if (next) state.activeSnapGuideMs else null,
                toastMessage = if (next) "Magnetic snap on" else "Magnetic snap off"
            )
        }
    }

    fun setActiveSnapGuide(guideMs: Long?) {
        if (_uiState.value.activeSnapGuideMs != guideMs) {
            _uiState.update { it.copy(activeSnapGuideMs = guideMs) }
        }
    }

    fun openColabSheet() {
        _uiState.update { it.copy(showColabSheet = true) }
    }

    fun dismissColabSheet() {
        _uiState.update { it.copy(showColabSheet = false) }
    }

    fun toggleErasePreview() {
        _uiState.update { it.copy(isErasePreviewEnabled = !it.isErasePreviewEnabled) }
        syncShaderState()
    }

    fun toggleCleanedPreview() {
        if (!_uiState.value.isCleaned) return
        _uiState.update {
            it.copy(
                isViewingCleaned = !it.isViewingCleaned,
                isCompareMode = false
            )
        }
        syncShaderState()
    }

    fun toggleCompareMode() {
        val state = _uiState.value
        if (state.isCleaned) {
            toggleCleanedPreview()
            return
        }
        _uiState.update {
            it.copy(
                isCompareMode = !it.isCompareMode,
                isErasePreviewEnabled = true
            )
        }
        syncShaderState()
    }

    fun updateCompareSplit(fraction: Float) {
        _uiState.update { it.copy(compareSplitFraction = fraction.coerceIn(0.08f, 0.92f)) }
        syncShaderState()
    }

    fun selectModel(model: EraseModelOption) {
        _uiState.update { it.copy(selectedModel = model) }
        syncShaderState()
    }

    fun updateFeatherPx(value: Int) {
        _uiState.update { it.copy(featherPx = value.coerceIn(0, 24)) }
        syncShaderState()
    }

    fun updateDilatePx(value: Int) {
        _uiState.update { it.copy(dilatePx = value.coerceIn(0, 20)) }
        syncShaderState()
    }

    fun resetInpaintDefaults() {
        _uiState.update {
            it.copy(
                selectedModel = EraseModelOption.LAMA,
                featherPx = 9,
                dilatePx = 6
            )
        }
        syncShaderState()
    }

    /**
     * Strict Colab T4 RapidOCR text detection.
     * If Colab is offline, prompts the user to connect Colab rather than running weak local OCR.
     */
    fun runAutoOcrScan() {
        val project = _uiState.value.project ?: return
        if (_uiState.value.isProcessing) return

        if (!backendStatus.value.isOnline) {
            _uiState.update {
                it.copy(
                    showColabSheet = true,
                    toastMessage = "Connect Google Colab T4 to detect text"
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isViewingCleaned = false,
                    processingPhase = ProcessingPhase.DETECTING,
                    processingProgress = 0.06f,
                    processingStage = "Colab T4 · RapidOCR scanning...",
                    toastMessage = null
                )
            }
            syncShaderState()

            repository.runAutoOcrScan(project) { progress, message ->
                _uiState.update { it.copy(processingProgress = progress, processingStage = message) }
            }.onSuccess { (count, _) ->
                _uiState.update {
                    it.copy(
                        processingPhase = ProcessingPhase.IDLE,
                        processingProgress = 0f,
                        processingStage = "",
                        toastMessage = if (count > 0) {
                            "Detected $count text track${if (count == 1) "" else "s"} on Colab T4"
                        } else {
                            "No text found — tap Mask to add manually"
                        }
                    )
                }
            }.onFailure { err ->
                val needsColab = err is ColabRequiredException
                _uiState.update {
                    it.copy(
                        processingPhase = ProcessingPhase.IDLE,
                        processingProgress = 0f,
                        processingStage = "",
                        showColabSheet = needsColab || it.showColabSheet,
                        toastMessage = err.localizedMessage ?: "Colab text detection failed"
                    )
                }
            }
        }
    }

    /**
     * Strict Colab T4 Clean / Reprocess action.
     * Refuses to process locally when Colab is disconnected and opens ColabConnectSheet instead.
     */
    fun startCleanVideo() {
        val project = _uiState.value.project ?: return
        if (_uiState.value.isProcessing) return

        if (!backendStatus.value.isOnline) {
            _uiState.update {
                it.copy(
                    showColabSheet = true,
                    toastMessage = "Connect Google Colab T4 to clean video"
                )
            }
            return
        }

        viewModelScope.launch {
            var masksToClean = _uiState.value.masks.filter { it.isEnabled }

            // Minimum-click UX: if user taps Clean without scanning first, detect on Colab T4 automatically
            if (masksToClean.isEmpty()) {
                _uiState.update {
                    it.copy(
                        isViewingCleaned = false,
                        processingPhase = ProcessingPhase.DETECTING,
                        processingProgress = 0.05f,
                        processingStage = "Colab T4 · RapidOCR scanning...",
                        toastMessage = null
                    )
                }
                syncShaderState()

                val detectResult = repository.runAutoOcrScan(project) { progress, stage ->
                    _uiState.update {
                        it.copy(
                            processingProgress = (progress * 0.35f).coerceIn(0.05f, 0.35f),
                            processingStage = stage
                        )
                    }
                }
                if (detectResult.isFailure) {
                    val err = detectResult.exceptionOrNull()
                    _uiState.update {
                        it.copy(
                            processingPhase = ProcessingPhase.IDLE,
                            processingProgress = 0f,
                            processingStage = "",
                            showColabSheet = err is ColabRequiredException || it.showColabSheet,
                            toastMessage = err?.localizedMessage ?: "Colab detection failed"
                        )
                    }
                    return@launch
                }
                masksToClean = repository.getEnabledMasksNow(project.id)
                if (masksToClean.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            processingPhase = ProcessingPhase.IDLE,
                            processingProgress = 0f,
                            processingStage = "",
                            toastMessage = "No text detected — tap Mask to draw a box"
                        )
                    }
                    return@launch
                }
            }

            val current = _uiState.value
            val sendTrimStart = if (current.hasActiveTrim) current.trimStartMs else 0L
            val sendTrimEnd = if (current.hasActiveTrim) current.trimEndMs else 0L

            _uiState.update {
                it.copy(
                    isViewingCleaned = false,
                    processingPhase = ProcessingPhase.CLEANING,
                    processingProgress = 0.10f,
                    processingStage = "Colab T4 · ${current.selectedModel.displayName}",
                    toastMessage = null
                )
            }
            syncShaderState()

            repository.cleanVideo(
                project = project,
                masks = masksToClean,
                modelName = current.selectedModel.apiValue,
                featherPx = current.featherPx,
                dilatePx = current.dilatePx,
                trimStartMs = sendTrimStart,
                trimEndMs = sendTrimEnd
            ) { progress, stage ->
                _uiState.update {
                    it.copy(
                        processingProgress = progress.coerceIn(0.05f, 0.99f),
                        processingStage = stage
                    )
                }
            }.onSuccess { (cleanedFile, _) ->
                _uiState.update {
                    it.copy(
                        processingPhase = ProcessingPhase.IDLE,
                        processingProgress = 1f,
                        processingStage = "",
                        cleanedVideoFile = cleanedFile,
                        isViewingCleaned = true,
                        isCompareMode = false,
                        exportedToGallery = false,
                        toastMessage = "Cleaned with Colab T4 · ${current.selectedModel.displayName}"
                    )
                }
                syncShaderState()
            }.onFailure { err ->
                val needsColab = err is ColabRequiredException
                _uiState.update {
                    it.copy(
                        processingPhase = ProcessingPhase.IDLE,
                        processingProgress = 0f,
                        processingStage = "",
                        showColabSheet = needsColab || it.showColabSheet,
                        toastMessage = err.localizedMessage ?: "Colab cleaning failed"
                    )
                }
            }
        }
    }

    fun exportCleanedToGallery() {
        val project = _uiState.value.project ?: return
        val file = _uiState.value.cleanedVideoFile ?: return
        if (_uiState.value.isExportingToGallery) return

        viewModelScope.launch {
            _uiState.update { it.copy(isExportingToGallery = true) }
            repository.saveCleanedVideoToGallery(file, project.title)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            isExportingToGallery = false,
                            exportedToGallery = true,
                            showExportSheet = true
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isExportingToGallery = false,
                            toastMessage = err.localizedMessage ?: "Export failed"
                        )
                    }
                }
        }
    }

    fun dismissExportSheet() {
        _uiState.update { it.copy(showExportSheet = false) }
    }

    fun addManualMask() {
        val project = _uiState.value.project ?: return
        viewModelScope.launch {
            val newId = repository.addManualMask(project.id, _uiState.value.playheadMs, project.durationMs)
            _uiState.update {
                it.copy(
                    selectedMaskId = newId,
                    isVideoSelected = false,
                    isViewingCleaned = false
                )
            }
            syncShaderState()
        }
    }

    fun addWatermarkMask() {
        val project = _uiState.value.project ?: return
        viewModelScope.launch {
            val newId = repository.addManualMask(
                projectId = project.id,
                playheadMs = 0L,
                durationMs = project.durationMs,
                presetCornerWatermark = true
            )
            _uiState.update {
                it.copy(
                    selectedMaskId = newId,
                    isVideoSelected = false,
                    isViewingCleaned = false,
                    toastMessage = "Corner watermark box added — drag to align"
                )
            }
            syncShaderState()
        }
    }

    fun toggleMaskEnabled(mask: TextMaskRegionEntity) {
        viewModelScope.launch { repository.updateMask(mask.copy(isEnabled = !mask.isEnabled)) }
    }

    fun updateMaskBounds(mask: TextMaskRegionEntity, left: Float, top: Float, right: Float, bottom: Float) {
        val clampedL = left.coerceIn(0f, 0.94f)
        val clampedT = top.coerceIn(0f, 0.94f)
        val clampedR = right.coerceIn(clampedL + 0.05f, 1f)
        val clampedB = bottom.coerceIn(clampedT + 0.03f, 1f)
        val updated = mask.copy(left = clampedL, top = clampedT, right = clampedR, bottom = clampedB)

        _uiState.update { state ->
            state.copy(masks = state.masks.map { if (it.id == updated.id) updated else it })
        }
        syncShaderState()

        viewModelScope.launch { repository.updateMask(updated) }
    }

    fun updateMaskTiming(mask: TextMaskRegionEntity, startMs: Long, endMs: Long) {
        val maxDur = _uiState.value.project?.durationMs?.coerceAtLeast(1000L) ?: 6000L
        val safeStart = startMs.coerceIn(0L, (maxDur - 250L).coerceAtLeast(0L))
        val safeEnd = endMs.coerceIn((safeStart + 250L).coerceAtMost(maxDur), maxDur)
        val updated = mask.copy(startMs = safeStart, endMs = safeEnd)

        _uiState.update { state ->
            state.copy(masks = state.masks.map { if (it.id == updated.id) updated else it })
        }
        syncShaderState()

        viewModelScope.launch { repository.updateMask(updated) }
    }

    fun deleteMask(maskId: Long) {
        viewModelScope.launch { repository.deleteMask(maskId) }
    }

    fun clearAllMasks() {
        viewModelScope.launch {
            repository.clearAllMasks(projectId)
            _uiState.update { it.copy(selectedMaskId = null, toastMessage = "Masks cleared") }
        }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    fun getShareUri(file: File): Uri = repository.getShareUri(file)

    override fun onCleared() {
        super.onCleared()
        _uiState.value.filmstrip.forEach { runCatching { it.recycle() } }
    }

    class Factory(
        private val projectId: Long,
        private val repository: StudioRepository,
        private val initialPreset: String = "none"
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return EditorViewModel(projectId, repository, initialPreset) as T
        }
    }
}
