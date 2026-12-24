package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.ColabConnectionState
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.StudioBackendStatus
import com.example.data.local.VideoProjectWithMasks
import com.example.data.repository.StudioRepository
import com.example.media.MediaSnifferParser
import com.example.media.SniffedMediaCandidate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class HubUiState(
    val isImporting: Boolean = false,
    val isExtractingAudio: Boolean = false,
    val isExtractingBackend: Boolean = false,
    val isConnectingColab: Boolean = false,
    val isTestingConnection: Boolean = false,
    val colabTestResult: String? = null,
    val colabTestIsError: Boolean = false,
    val showColabSheet: Boolean = false,
    val activePlatformUrl: String? = null,
    val activePlatformTitle: String = "",
    val detectedStreams: List<SniffedMediaCandidate> = emptyList(),
    val previewCandidate: SniffedMediaCandidate? = null,
    val autoOpenPreviewPending: Boolean = false,
    val bannerMessage: String? = null
)

class HubViewModel(
    private val repository: StudioRepository
) : ViewModel() {

    val projects: StateFlow<List<VideoProjectWithMasks>> = repository.projectsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloads: StateFlow<List<DownloadTaskEntity>> = repository.downloadsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val backendStatus: StateFlow<StudioBackendStatus> = repository.backendStatusFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StudioBackendStatus())

    private val _uiState = MutableStateFlow(HubUiState())
    val uiState: StateFlow<HubUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            repository.refreshBackendHealth(showConnectingState = false)
        }
        // Lightweight periodic heartbeat while connected so Colab stays warm & disconnects are caught cleanly
        viewModelScope.launch {
            while (isActive) {
                delay(45_000L)
                if (backendStatus.value.connectionState == ColabConnectionState.CONNECTED) {
                    repository.refreshBackendHealth(showConnectingState = false)
                }
            }
        }
    }

    fun openColabSheet() {
        _uiState.update { it.copy(showColabSheet = true, colabTestResult = null, colabTestIsError = false) }
        viewModelScope.launch { repository.refreshBackendHealth(showConnectingState = false) }
    }

    fun dismissColabSheet() {
        _uiState.update { it.copy(showColabSheet = false, colabTestResult = null, colabTestIsError = false) }
    }

    fun testColabConnection() {
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingConnection = true, colabTestResult = null, colabTestIsError = false) }
            repository.testActiveConnection()
                .onSuccess { health ->
                    _uiState.update {
                        it.copy(
                            isTestingConnection = false,
                            colabTestResult = "Connected · ${health.hardwareLabel} (${health.latencyMs}ms)",
                            colabTestIsError = false
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isTestingConnection = false,
                            colabTestResult = err.localizedMessage ?: "Connection failed",
                            colabTestIsError = true
                        )
                    }
                }
        }
    }

    fun connectColab(tunnelUrl: String, sessionKey: String, closeOnSuccess: Boolean = true) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isConnectingColab = true,
                    colabTestResult = null,
                    colabTestIsError = false,
                    bannerMessage = null
                )
            }
            repository.connectColabTunnel(tunnelUrl, sessionKey)
                .onSuccess { health ->
                    _uiState.update {
                        it.copy(
                            isConnectingColab = false,
                            colabTestResult = "Connected · ${health.hardwareLabel} (${health.latencyMs}ms)",
                            colabTestIsError = false,
                            showColabSheet = if (closeOnSuccess) false else it.showColabSheet,
                            bannerMessage = "Connected to ${health.hardwareLabel}"
                        )
                    }
                }
                .onFailure { err ->
                    val msg = err.localizedMessage ?: "Could not reach Colab server"
                    _uiState.update {
                        it.copy(
                            isConnectingColab = false,
                            colabTestResult = msg,
                            colabTestIsError = true,
                            bannerMessage = msg
                        )
                    }
                }
        }
    }

    fun handleColabDeepLink(uri: Uri) {
        if (uri.scheme != "ghosteraser" || uri.host != "connect") return
        val tunnelUrl = uri.getQueryParameter("url").orEmpty()
        val sessionKey = uri.getQueryParameter("key").orEmpty()
        if (tunnelUrl.isNotBlank()) {
            connectColab(tunnelUrl, sessionKey, closeOnSuccess = true)
        }
    }

    fun disconnectColab() {
        viewModelScope.launch {
            repository.disconnectColab()
            _uiState.update {
                it.copy(
                    showColabSheet = false,
                    colabTestResult = null,
                    colabTestIsError = false,
                    bannerMessage = "Colab disconnected"
                )
            }
        }
    }

    fun saveColabNotebookUrl(url: String) {
        viewModelScope.launch {
            repository.saveColabNotebookUrl(url)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            colabTestResult = null,
                            colabTestIsError = false,
                            bannerMessage = "Notebook link saved"
                        )
                    }
                }
                .onFailure { err ->
                    val msg = err.localizedMessage ?: "Enter a valid https:// Colab link"
                    _uiState.update {
                        it.copy(
                            colabTestResult = msg,
                            colabTestIsError = true,
                            bannerMessage = msg
                        )
                    }
                }
        }
    }

    fun showBanner(message: String) {
        _uiState.update { it.copy(bannerMessage = message) }
    }

    fun importVideo(uri: Uri, onCreated: (Long) -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isImporting = true, bannerMessage = null) }
            repository.importVideoFromGallery(uri)
                .onSuccess { projectId ->
                    _uiState.update { it.copy(isImporting = false) }
                    onCreated(projectId)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isImporting = false,
                            bannerMessage = err.localizedMessage ?: "Failed to open video"
                        )
                    }
                }
        }
    }

    fun createSampleDemoClip(onCreated: (Long) -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isImporting = true, bannerMessage = null) }
            repository.createSampleDemoProject()
                .onSuccess { projectId ->
                    _uiState.update { it.copy(isImporting = false) }
                    onCreated(projectId)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isImporting = false,
                            bannerMessage = err.localizedMessage ?: "Failed to create demo clip"
                        )
                    }
                }
        }
    }

    fun extractAudioFromVideo(uri: Uri) {
        if (_uiState.value.isExtractingAudio) return
        viewModelScope.launch {
            _uiState.update { it.copy(isExtractingAudio = true, bannerMessage = null) }
            repository.extractAudioFromVideo(uri)
                .onSuccess { fileName ->
                    _uiState.update {
                        it.copy(
                            isExtractingAudio = false,
                            bannerMessage = "Saved audio to Music/Ghosteraser Audio ($fileName)"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isExtractingAudio = false,
                            bannerMessage = err.localizedMessage ?: "Could not extract audio track"
                        )
                    }
                }
        }
    }

    fun deleteProject(projectId: Long) {
        viewModelScope.launch { repository.deleteProject(projectId) }
    }

    // =========================================================================
    // Phantom Capture: Direct Paste -> Fullscreen Video Preview & Fullscreen Platforms
    // =========================================================================

    fun openPlatformFullscreen(name: String, url: String) {
        _uiState.update {
            it.copy(
                activePlatformUrl = url,
                activePlatformTitle = name,
                detectedStreams = emptyList(),
                previewCandidate = null,
                autoOpenPreviewPending = false,
                bannerMessage = null
            )
        }
    }

    fun closePlatformFullscreen() {
        _uiState.update {
            it.copy(
                activePlatformUrl = null,
                activePlatformTitle = "",
                autoOpenPreviewPending = false
            )
        }
    }

    fun submitVideoLink(rawInput: String) {
        val cleanUrl = MediaSnifferParser.extractCleanUrl(rawInput)
        if (cleanUrl == null) {
            _uiState.update { it.copy(bannerMessage = "Paste a valid video link") }
            return
        }

        val platform = MediaSnifferParser.detectPlatform(cleanUrl)
        if (MediaSnifferParser.isDirectVideoExtension(cleanUrl)) {
            val isHls = MediaSnifferParser.isHlsUrl(cleanUrl)
            val candidate = SniffedMediaCandidate(
                url = cleanUrl,
                title = "$platform Video",
                platform = platform,
                mimeType = if (isHls) "application/x-mpegURL" else "video/mp4",
                referer = "",
                cookieHeader = "",
                userAgent = MediaSnifferParser.MOBILE_CHROME_UA,
                isHls = isHls
            )
            _uiState.update {
                it.copy(
                    detectedStreams = listOf(candidate),
                    previewCandidate = candidate,
                    autoOpenPreviewPending = false,
                    bannerMessage = null
                )
            }
            probeAndMergeCandidate(candidate)
            return
        }

        // If Colab is connected, try fast server-side extraction first for instant fullscreen preview;
        // otherwise open fullscreen mobile platform view with auto-preview enabled on first captured stream.
        if (backendStatus.value.isOnline) {
            viewModelScope.launch {
                _uiState.update { it.copy(isExtractingBackend = true, bannerMessage = null) }
                repository.extractViaBackendFallback(cleanUrl)
                    .onSuccess { dto ->
                        val mediaUrl = dto.mediaUrl.orEmpty()
                        val referer = dto.headers?.get("Referer") ?: cleanUrl
                        val ua = dto.headers?.get("User-Agent") ?: MediaSnifferParser.MOBILE_CHROME_UA
                        val candidate = SniffedMediaCandidate(
                            url = mediaUrl,
                            title = dto.title ?: "$platform Video",
                            platform = platform,
                            mimeType = if (MediaSnifferParser.isHlsUrl(mediaUrl)) "application/x-mpegURL" else "video/mp4",
                            referer = referer,
                            cookieHeader = "",
                            userAgent = ua,
                            isHls = MediaSnifferParser.isHlsUrl(mediaUrl)
                        )
                        _uiState.update { state ->
                            state.copy(
                                isExtractingBackend = false,
                                detectedStreams = (listOf(candidate) + state.detectedStreams).distinctBy { it.url },
                                previewCandidate = candidate
                            )
                        }
                        probeAndMergeCandidate(candidate)
                    }
                    .onFailure {
                        _uiState.update {
                            it.copy(
                                isExtractingBackend = false,
                                activePlatformUrl = cleanUrl,
                                activePlatformTitle = platform,
                                detectedStreams = emptyList(),
                                previewCandidate = null,
                                autoOpenPreviewPending = true
                            )
                        }
                    }
            }
        } else {
            _uiState.update {
                it.copy(
                    activePlatformUrl = cleanUrl,
                    activePlatformTitle = platform,
                    detectedStreams = emptyList(),
                    previewCandidate = null,
                    autoOpenPreviewPending = true,
                    bannerMessage = null
                )
            }
        }
    }

    fun registerSniffedStream(candidate: SniffedMediaCandidate) {
        var shouldProbe = false
        _uiState.update { state ->
            if (state.detectedStreams.any { it.url == candidate.url }) {
                state
            } else {
                shouldProbe = true
                val updated = (listOf(candidate) + state.detectedStreams).take(14)
                val autoPreview = if (state.autoOpenPreviewPending && state.previewCandidate == null) {
                    candidate
                } else {
                    state.previewCandidate
                }
                state.copy(
                    detectedStreams = updated,
                    previewCandidate = autoPreview,
                    autoOpenPreviewPending = false
                )
            }
        }
        if (shouldProbe) {
            probeAndMergeCandidate(candidate)
        }
    }

    private fun probeAndMergeCandidate(candidate: SniffedMediaCandidate) {
        viewModelScope.launch {
            val probed = runCatching { repository.probeStreamVariants(candidate) }.getOrNull() ?: return@launch
            if (probed.isEmpty()) return@launch
            _uiState.update { state ->
                val withoutOld = state.detectedStreams.filterNot { it.url == candidate.url }
                val merged = (probed + withoutOld)
                    .distinctBy { it.url }
                    .sortedByDescending { it.estimatedBytes }
                    .take(14)
                val refreshedPreview = state.previewCandidate?.let { current ->
                    if (current.url == candidate.url) probed.first() else current
                }
                state.copy(
                    detectedStreams = merged,
                    previewCandidate = refreshedPreview
                )
            }
        }
    }

    fun openFullscreenPreview(candidate: SniffedMediaCandidate) {
        _uiState.update { it.copy(previewCandidate = candidate, autoOpenPreviewPending = false) }
    }

    fun selectPreviewVariant(candidate: SniffedMediaCandidate) {
        _uiState.update { it.copy(previewCandidate = candidate) }
    }

    fun closeFullscreenPreview() {
        _uiState.update { it.copy(previewCandidate = null, autoOpenPreviewPending = false) }
    }

    fun startCaptureDownloadFromCandidate(candidate: SniffedMediaCandidate) {
        repository.enqueueCaptureDownload(
            url = candidate.url,
            title = candidate.title.ifBlank { "${candidate.platform} Clip" },
            platform = candidate.platform,
            referer = candidate.referer,
            cookieHeader = candidate.cookieHeader,
            userAgent = candidate.userAgent,
            isHls = candidate.isHls,
            qualityLabel = candidate.qualityLabel,
            formatLabel = candidate.formatLabel
        )
        _uiState.update {
            it.copy(
                previewCandidate = null,
                activePlatformUrl = null,
                bannerMessage = "Saving ${candidate.qualityLabel} to Ghosteraser"
            )
        }
    }

    fun tryCloudExtractFallback(rawUrl: String) {
        val cleanUrl = MediaSnifferParser.extractCleanUrl(rawUrl) ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isExtractingBackend = true, bannerMessage = null) }
            repository.extractViaBackendFallback(cleanUrl)
                .onSuccess { dto ->
                    val mediaUrl = dto.mediaUrl.orEmpty()
                    val platform = MediaSnifferParser.detectPlatform(cleanUrl)
                    val candidate = SniffedMediaCandidate(
                        url = mediaUrl,
                        title = dto.title ?: "$platform Video",
                        platform = platform,
                        mimeType = if (MediaSnifferParser.isHlsUrl(mediaUrl)) "application/x-mpegURL" else "video/mp4",
                        referer = dto.headers?.get("Referer") ?: cleanUrl,
                        cookieHeader = "",
                        userAgent = dto.headers?.get("User-Agent") ?: MediaSnifferParser.MOBILE_CHROME_UA,
                        isHls = MediaSnifferParser.isHlsUrl(mediaUrl)
                    )
                    _uiState.update { state ->
                        state.copy(
                            isExtractingBackend = false,
                            detectedStreams = (listOf(candidate) + state.detectedStreams).distinctBy { it.url },
                            previewCandidate = candidate
                        )
                    }
                    probeAndMergeCandidate(candidate)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isExtractingBackend = false,
                            bannerMessage = err.localizedMessage ?: "Cloud extract failed"
                        )
                    }
                }
        }
    }

    fun pauseDownload(taskId: Long) = repository.pauseDownload(taskId)
    fun resumeDownload(taskId: Long) = repository.resumeDownload(taskId)
    fun deleteDownload(taskId: Long) = repository.deleteDownload(taskId)
    fun clearCompletedDownloads() {
        viewModelScope.launch { repository.clearCompletedDownloads() }
    }

    fun getShareUri(file: File): Uri = repository.getShareUri(file)

    fun clearBanner() {
        _uiState.update { it.copy(bannerMessage = null) }
    }

    class Factory(private val repository: StudioRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HubViewModel(repository) as T
        }
    }
}
