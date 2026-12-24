package com.example.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import com.example.data.local.BridgePreferencesStore
import com.example.data.local.ColabConnectionState
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.EraseEngineMode
import com.example.data.local.GhostEraserDao
import com.example.data.local.PrewiredBackendConfig
import com.example.data.local.StudioBackendStatus
import com.example.data.local.TextMaskRegionEntity
import com.example.data.local.VideoProjectEntity
import com.example.data.local.VideoProjectWithMasks
import com.example.data.remote.BackendHealthState
import com.example.data.remote.ColabLinkParser
import com.example.data.remote.ExtractResponseDto
import com.example.data.remote.GhostEraserBridgeClient
import com.example.media.ColabProcessingService
import com.example.media.IdmDownloadEngine
import com.example.media.MediaSnifferParser
import com.example.media.VideoMediaManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import java.io.File

class ColabRequiredException(message: String) : IllegalStateException(message)

class StudioRepository(
    private val appContext: Context,
    private val dao: GhostEraserDao,
    private val prefsStore: BridgePreferencesStore,
    private val mediaManager: VideoMediaManager,
    private val backendClient: GhostEraserBridgeClient,
    private val idmEngine: IdmDownloadEngine
) {
    val projectsFlow: Flow<List<VideoProjectWithMasks>> = dao.observeProjectsWithMasks()
    val downloadsFlow: Flow<List<DownloadTaskEntity>> = dao.observeDownloads()
    val inpaintSettingsFlow: Flow<com.example.data.local.InpaintEngineSettings> = prefsStore.inpaintSettingsFlow

    private val connectionStateFlow = MutableStateFlow(ColabConnectionState.DISCONNECTED)
    private val backendHardwareFlow = MutableStateFlow("Disconnected")
    private val backendLatencyFlow = MutableStateFlow(0L)
    private val backendErrorFlow = MutableStateFlow<String?>(null)

    val backendStatusFlow: Flow<StudioBackendStatus> = combine(
        connectionStateFlow,
        backendHardwareFlow,
        backendLatencyFlow,
        backendErrorFlow,
        prefsStore.colabPrefsFlow
    ) { connState, hardware, latency, error, colabPrefs ->
        val hasColab = PrewiredBackendConfig.isValidPublicHttpsUrl(colabPrefs.tunnelUrl)
        val isOnline = connState == ColabConnectionState.CONNECTED
        StudioBackendStatus(
            isConfigured = hasColab || PrewiredBackendConfig.isConfigured,
            isOnline = isOnline,
            isColabConnected = isOnline && hasColab,
            connectionState = connState,
            activeTunnelUrl = colabPrefs.tunnelUrl,
            activeSessionKey = colabPrefs.sessionKey,
            notebookUrl = colabPrefs.notebookUrl,
            hardwareLabel = if (isOnline) hardware else if (connState == ColabConnectionState.CONNECTING) "Connecting..." else "Disconnected",
            lastLatencyMs = latency,
            lastError = error,
            preferredEngine = EraseEngineMode.REMOTE_LAMA_GPU
        )
    }

    suspend fun refreshBackendHealth(
        showConnectingState: Boolean = false,
        retryAttempts: Int = 1
    ): BackendHealthState {
        val endpoint = prefsStore.getActiveEndpoint()
        if (!endpoint.isConfigured) {
            connectionStateFlow.value = ColabConnectionState.DISCONNECTED
            backendHardwareFlow.value = "Disconnected"
            backendLatencyFlow.value = 0L
            backendErrorFlow.value = null
            return BackendHealthState(false, "Disconnected")
        }
        if (showConnectingState) {
            connectionStateFlow.value = ColabConnectionState.CONNECTING
            backendErrorFlow.value = null
        }
        val health = backendClient.checkHealth(endpoint, retryAttempts = retryAttempts)
        if (health.isOnline) {
            connectionStateFlow.value = ColabConnectionState.CONNECTED
            backendHardwareFlow.value = health.hardwareLabel
            backendLatencyFlow.value = health.latencyMs
            backendErrorFlow.value = null
        } else {
            connectionStateFlow.value = if (showConnectingState) ColabConnectionState.ERROR else ColabConnectionState.DISCONNECTED
            backendHardwareFlow.value = health.hardwareLabel
            backendLatencyFlow.value = health.latencyMs
            backendErrorFlow.value = health.errorMessage
        }
        return health
    }

    suspend fun testActiveConnection(): Result<BackendHealthState> {
        val endpoint = prefsStore.getActiveEndpoint()
        if (!endpoint.isConfigured) {
            val msg = "No Colab tunnel linked yet. Run the cell in Colab and tap Connect."
            connectionStateFlow.value = ColabConnectionState.DISCONNECTED
            backendErrorFlow.value = msg
            return Result.failure(IllegalStateException(msg))
        }
        val health = refreshBackendHealth(showConnectingState = true, retryAttempts = 3)
        return if (health.isOnline) {
            Result.success(health)
        } else {
            Result.failure(IllegalStateException(health.errorMessage ?: "Colab server is not responding"))
        }
    }

    suspend fun connectColabTunnel(rawUrl: String, sessionKey: String): Result<BackendHealthState> {
        val parsed = ColabLinkParser.parse(rawUrl, fallbackKey = sessionKey)
        if (parsed == null) {
            val msg = "Enter a valid public https:// Colab tunnel URL or Connect Link"
            connectionStateFlow.value = ColabConnectionState.ERROR
            backendErrorFlow.value = msg
            return Result.failure(IllegalArgumentException(msg))
        }

        connectionStateFlow.value = ColabConnectionState.CONNECTING
        backendErrorFlow.value = null
        prefsStore.saveColabConnection(parsed.tunnelUrl, parsed.sessionKey)

        val endpoint = prefsStore.getActiveEndpoint()
        // Automatic retry handles Cloudflare Quick Tunnel DNS/edge warmup cleanly
        val health = backendClient.checkHealth(endpoint, retryAttempts = 4)
        if (health.isOnline) {
            connectionStateFlow.value = ColabConnectionState.CONNECTED
            backendHardwareFlow.value = health.hardwareLabel
            backendLatencyFlow.value = health.latencyMs
            backendErrorFlow.value = null
            return Result.success(health)
        } else {
            connectionStateFlow.value = ColabConnectionState.ERROR
            backendHardwareFlow.value = health.hardwareLabel
            backendLatencyFlow.value = health.latencyMs
            val msg = health.errorMessage ?: "Colab server isn't responding yet. Re-copy the latest command and run in Colab."
            backendErrorFlow.value = msg
            return Result.failure(IllegalStateException(msg))
        }
    }

    suspend fun disconnectColab() {
        prefsStore.clearColabConnection()
        connectionStateFlow.value = ColabConnectionState.DISCONNECTED
        backendHardwareFlow.value = "Disconnected"
        backendLatencyFlow.value = 0L
        backendErrorFlow.value = null
    }

    suspend fun saveColabNotebookUrl(url: String): Result<Unit> {
        val clean = url.trim()
        if (clean.isNotEmpty() && !PrewiredBackendConfig.isValidPublicHttpsUrl(clean)) {
            return Result.failure(IllegalArgumentException("Enter a valid https:// Colab notebook link"))
        }
        prefsStore.saveColabNotebookUrl(clean)
        return Result.success(Unit)
    }

    fun observeProject(projectId: Long): Flow<VideoProjectEntity?> = dao.observeProject(projectId)
    fun observeMasks(projectId: Long): Flow<List<TextMaskRegionEntity>> = dao.observeMasksForProject(projectId)
    suspend fun getEnabledMasksNow(projectId: Long): List<TextMaskRegionEntity> =
        dao.observeMasksForProject(projectId).first().filter { it.isEnabled }

    suspend fun importVideoFromGallery(uri: Uri): Result<Long> {
        return mediaManager.importFromUri(uri).mapCatching { meta ->
            dao.insertProject(
                VideoProjectEntity(
                    title = meta.title,
                    localVideoPath = meta.localVideoPath,
                    thumbnailPath = meta.thumbnailPath,
                    durationMs = meta.durationMs,
                    width = meta.width,
                    height = meta.height,
                    sourceLabel = "Photos"
                )
            )
        }
    }

    suspend fun createSampleDemoProject(): Result<Long> {
        return mediaManager.createSampleCaptionVideo().mapCatching { meta ->
            dao.insertProject(
                VideoProjectEntity(
                    title = meta.title,
                    localVideoPath = meta.localVideoPath,
                    thumbnailPath = meta.thumbnailPath,
                    durationMs = meta.durationMs,
                    width = meta.width,
                    height = meta.height,
                    sourceLabel = "Demo"
                )
            )
        }
    }

    // Phantom Capture Multi-Thread Download Operations
    fun enqueueCaptureDownload(
        url: String,
        title: String,
        platform: String,
        referer: String = "",
        cookieHeader: String = "",
        userAgent: String = MediaSnifferParser.MOBILE_CHROME_UA,
        isHls: Boolean = MediaSnifferParser.isHlsUrl(url),
        qualityLabel: String = MediaSnifferParser.inferQualityLabel(url),
        formatLabel: String = MediaSnifferParser.inferFormatLabel(url)
    ) {
        idmEngine.enqueueAndStart(
            url = url,
            title = title,
            platform = platform,
            referer = referer,
            cookieHeader = cookieHeader,
            userAgent = userAgent,
            isHls = isHls,
            qualityLabel = qualityLabel,
            formatLabel = formatLabel
        )
    }

    suspend fun probeStreamVariants(candidate: com.example.media.SniffedMediaCandidate): List<com.example.media.SniffedMediaCandidate> {
        return idmEngine.probeStreamVariants(candidate)
    }

    suspend fun extractViaBackendFallback(pageUrl: String): Result<ExtractResponseDto> {
        val endpoint = prefsStore.getActiveEndpoint()
        return backendClient.extractStreamFromBackend(endpoint, pageUrl)
    }

    suspend fun prepareColabDownload(pageUrl: String, formatId: String): Result<Pair<String, Long>> {
        val endpoint = prefsStore.getActiveEndpoint()
        return backendClient.prepareColabExtractDownload(endpoint, pageUrl, formatId)
    }

    suspend fun extractDirectYouTubeFallback(pageUrl: String): Result<List<com.example.media.SniffedMediaCandidate>> {
        return com.example.media.YouTubeDirectExtractor.extractStreams(pageUrl)
    }

    suspend fun saveInpaintSettings(modelApiValue: String, featherPx: Int, dilatePx: Int) {
        prefsStore.saveInpaintSettings(modelApiValue, featherPx, dilatePx)
    }

    fun pauseDownload(taskId: Long) = idmEngine.pauseTask(taskId)
    fun resumeDownload(taskId: Long) = idmEngine.startTask(taskId)
    fun deleteDownload(taskId: Long) = idmEngine.cancelAndDeleteTask(taskId)
    suspend fun clearCompletedDownloads() = dao.clearCompletedDownloads()

    suspend fun deleteProject(projectId: Long) {
        val existing = dao.getProjectById(projectId)
        dao.deleteProjectById(projectId)
        if (existing != null) {
            runCatching { File(existing.localVideoPath).delete() }
            existing.thumbnailPath?.let { runCatching { File(it).delete() } }
            existing.exportedVideoPath?.let { runCatching { File(it).delete() } }
        }
    }

    suspend fun renameProject(projectId: Long, newTitle: String) {
        val trimmed = newTitle.trim()
        if (trimmed.isNotEmpty()) dao.renameProject(projectId, trimmed)
    }

    suspend fun extractFilmstrip(videoPath: String, durationMs: Long, frameCount: Int = 10): List<Bitmap> {
        return mediaManager.extractFilmstrip(videoPath, durationMs, frameCount)
    }

    /**
     * Strict Colab T4 RapidOCR (PP-OCRv4) text detection.
     * Never falls back to lower-accuracy local OCR when Colab is disconnected.
     */
    suspend fun runAutoOcrScan(
        project: VideoProjectEntity,
        onProgress: (Float, String) -> Unit
    ): Result<Pair<Int, Boolean>> = runCatching {
        val endpoint = prefsStore.getActiveEndpoint()
        val isOnline = connectionStateFlow.value == ColabConnectionState.CONNECTED && endpoint.isConfigured
        if (!isOnline || endpoint.isGradioSpace) {
            throw ColabRequiredException("Connect Google Colab T4 to run RapidOCR text detection.")
        }

        ColabProcessingService.start(appContext, "Scanning text on Colab T4...")
        var lastNotifyAt = 0L
        var lastPct = -1
        val detected = try {
            backendClient.runRemoteDetectJob(
                endpoint = endpoint,
                projectId = project.id,
                videoFile = File(project.localVideoPath),
                onProgress = { progress, stage ->
                    onProgress(progress, stage)
                    val now = SystemClock.elapsedRealtime()
                    val pct = (progress * 100f).toInt()
                    if (now - lastNotifyAt >= 600L || kotlin.math.abs(pct - lastPct) >= 5) {
                        lastNotifyAt = now
                        lastPct = pct
                        ColabProcessingService.update(appContext, stage, progress)
                    }
                }
            ).getOrElse { err ->
                if (err.message == "UPDATE_COLAB_SCRIPT") {
                    throw IllegalStateException("Please copy and run the latest Colab command in your notebook.")
                }
                throw err
            }
        } finally {
            ColabProcessingService.stop(appContext)
        }

        dao.deleteAutoMasksForProject(project.id)
        if (detected.isNotEmpty()) dao.insertMasks(detected)
        detected.size to true
    }

    suspend fun addManualMask(
        projectId: Long,
        playheadMs: Long,
        durationMs: Long,
        presetCornerWatermark: Boolean = false
    ): Long {
        val safeDur = durationMs.coerceAtLeast(1000L)
        val start = if (presetCornerWatermark) 0L else (playheadMs - 500L).coerceAtLeast(0L)
        val end = if (presetCornerWatermark) safeDur else (playheadMs + 2500L).coerceAtMost(safeDur).coerceAtLeast((start + 600L).coerceAtMost(safeDur))
        return dao.insertMask(
            TextMaskRegionEntity(
                projectId = projectId,
                label = if (presetCornerWatermark) "Watermark" else "Text Mask",
                left = if (presetCornerWatermark) 0.04f else 0.22f,
                top = if (presetCornerWatermark) 0.05f else 0.68f,
                right = if (presetCornerWatermark) 0.42f else 0.78f,
                bottom = if (presetCornerWatermark) 0.13f else 0.80f,
                startMs = start,
                endMs = end,
                isEnabled = true,
                isAutoDetected = false
            )
        )
    }

    suspend fun updateMask(mask: TextMaskRegionEntity) = dao.updateMask(mask)
    suspend fun deleteMask(maskId: Long) = dao.deleteMaskById(maskId)
    suspend fun clearAllMasks(projectId: Long) = dao.deleteMasksForProject(projectId)
    suspend fun setPreferredEngine(mode: EraseEngineMode) = prefsStore.setPreferredEngine(mode)

    /**
     * Strict Colab T4 video cleaning (Big-LaMa / Telea / Navier-Stokes + outer-ring feathering + optional trim).
     * Never processes locally if Colab is disconnected.
     */
    suspend fun cleanVideo(
        project: VideoProjectEntity,
        masks: List<TextMaskRegionEntity>,
        modelName: String = "lama",
        featherPx: Int = 9,
        dilatePx: Int = 6,
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        onProgress: (Float, String) -> Unit
    ): Result<Pair<File, EraseEngineMode>> {
        val endpoint = prefsStore.getActiveEndpoint()
        val isColabReady = connectionStateFlow.value == ColabConnectionState.CONNECTED && endpoint.isConfigured
        if (!isColabReady) {
            return Result.failure(ColabRequiredException("Connect Google Colab T4 to clean videos."))
        }

        val outFile = mediaManager.createExportOutputFile(project.title)
        ColabProcessingService.start(appContext, "Cleaning video on Colab T4 GPU...")
        var lastNotifyAt = 0L
        var lastPct = -1
        val renderResult = try {
            backendClient.runRemoteEraseJob(
                endpoint = endpoint,
                videoFile = File(project.localVideoPath),
                masks = masks,
                outputFile = outFile,
                modelName = modelName,
                featherPx = featherPx,
                dilatePx = dilatePx,
                trimStartMs = trimStartMs,
                trimEndMs = trimEndMs,
                onProgress = { progress, stage ->
                    onProgress(progress, stage)
                    val now = SystemClock.elapsedRealtime()
                    val pct = (progress * 100f).toInt()
                    if (now - lastNotifyAt >= 600L || kotlin.math.abs(pct - lastPct) >= 5) {
                        lastNotifyAt = now
                        lastPct = pct
                        ColabProcessingService.update(appContext, stage, progress)
                    }
                }
            )
        } finally {
            ColabProcessingService.stop(appContext)
        }

        return renderResult.mapCatching { file ->
            dao.updateExportedPath(project.id, file.absolutePath)
            file to EraseEngineMode.REMOTE_LAMA_GPU
        }
    }

    suspend fun extractAudioFromVideo(uri: Uri): Result<String> {
        return mediaManager.extractAudioToGallery(uri)
    }

    /**
     * Saves a cleaned video to the dedicated Gallery album: Movies/Ghosteraser Cleaned.
     */
    suspend fun saveCleanedVideoToGallery(cleanedFile: File, title: String): Result<Uri> {
        return mediaManager.saveExportToGallery(cleanedFile, title)
    }

    fun getShareUri(file: File): Uri = mediaManager.getShareUri(file)
}
