package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddBox
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.LayersClear
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.R
import com.example.data.local.ColabConnectionState
import com.example.data.local.TextMaskRegionEntity
import com.example.ui.components.CleanedExportSheet
import com.example.ui.components.ColabConnectSheet
import com.example.ui.components.LiquidGlassCard
import com.example.ui.components.LiquidGlassPrimaryButton
import com.example.ui.components.ObsidianMaroonBackdrop
import com.example.ui.components.TimelineDock
import com.example.ui.components.VideoProcessingAuraOverlay
import com.example.ui.theme.AlertCoral
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.LiquidCrimson
import com.example.ui.theme.MaroonHairline
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.MutedMauve
import com.example.ui.theme.ObsidianNoir
import com.example.ui.theme.OnCrimson
import com.example.ui.theme.RoseBlush
import com.example.ui.theme.SmokedMaroon
import com.example.ui.theme.SoftEmerald
import com.example.ui.theme.VelvetOxblood
import com.example.ui.theme.WarmPorcelain
import com.example.ui.viewmodel.EditorViewModel
import com.example.ui.viewmodel.EraseModelOption
import com.example.ui.viewmodel.HubViewModel
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
@Composable
fun EditorScreen(
    editorViewModel: EditorViewModel,
    hubViewModel: HubViewModel,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val uiState by editorViewModel.uiState.collectAsStateWithLifecycle()
    val backendStatus by editorViewModel.backendStatus.collectAsStateWithLifecycle()
    val hubUiState by hubViewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showTuneSheet by remember { mutableStateOf(false) }

    // Keep display awake while Colab T4 is actively cleaning or scanning so Android doesn't sleep sockets
    DisposableEffect(view, uiState.isProcessing) {
        view.keepScreenOn = uiState.isProcessing
        onDispose { view.keepScreenOn = false }
    }

    val project = uiState.project

    val exoPlayer = remember(context) {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ALL
        }
    }

    // Track exact decoded video aspect ratio from ExoPlayer so mask boxes align 1:1 with rendered pixels
    var playerVideoAspect by remember(project?.id) {
        val fallbackW = (project?.width ?: 9).coerceAtLeast(1).toFloat()
        val fallbackH = (project?.height ?: 16).coerceAtLeast(1).toFloat()
        mutableFloatStateOf(fallbackW / fallbackH)
    }

    // Seamlessly switch playback between original clip and the cleaned MP4 returned from Colab T4
    val activeVideoPath = if (uiState.isViewingCleaned && uiState.cleanedVideoFile?.exists() == true) {
        uiState.cleanedVideoFile?.absolutePath
    } else {
        project?.localVideoPath
    }

    LaunchedEffect(activeVideoPath) {
        val path = activeVideoPath ?: return@LaunchedEffect
        val resumePos = exoPlayer.currentPosition.coerceAtLeast(0L)
        exoPlayer.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))))
        exoPlayer.prepare()
        if (resumePos > 0L) exoPlayer.seekTo(resumePos)
        exoPlayer.playWhenReady = true
    }

    // Auto-dismiss editor Colab sheet when connection succeeds
    LaunchedEffect(backendStatus.isOnline) {
        if (backendStatus.isOnline && uiState.showColabSheet) {
            editorViewModel.dismissColabSheet()
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                editorViewModel.setPlaying(isPlaying)
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val ratio = (videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio) / videoSize.height.toFloat()
                    if (ratio.isFinite() && ratio > 0.05f && ratio < 20f) {
                        playerVideoAspect = ratio
                    }
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) exoPlayer.pause()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 60fps playhead sync for frame-accurate box timing and clean trimmed-loop playback
    LaunchedEffect(exoPlayer, uiState.trimStartMs, uiState.trimEndMs, uiState.hasActiveTrim, uiState.isViewingCleaned) {
        while (true) {
            if (exoPlayer.isPlaying) {
                val pos = exoPlayer.currentPosition
                if (!uiState.isViewingCleaned && uiState.hasActiveTrim) {
                    val start = uiState.trimStartMs
                    val end = uiState.trimEndMs
                    if (end > start + 200L && (pos < start || pos >= end)) {
                        exoPlayer.seekTo(start)
                        editorViewModel.updatePlayhead(start)
                    } else {
                        editorViewModel.updatePlayhead(pos)
                    }
                } else {
                    editorViewModel.updatePlayhead(pos)
                }
            }
            delay(16L)
        }
    }

    LaunchedEffect(uiState.toastMessage) {
        uiState.toastMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            editorViewModel.clearToast()
        }
    }

    ObsidianMaroonBackdrop {
        // Zero default window insets so our bottom dock hugs the device bottom edge flush like Edits / CapCut!
        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.navigationBarsPadding().padding(bottom = 70.dp)
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                // Ultra-Minimal CapCut / Edits Top Bar:
                // Close + Colab Status on Left | Connect Colab (if offline) OR Clean / Cleaned + Reprocess + Export on Right
                CapCutMinimalTopBar(
                    isColabOnline = backendStatus.isOnline,
                    colabState = if (hubUiState.isConnectingColab || hubUiState.isTestingConnection) {
                        ColabConnectionState.CONNECTING
                    } else {
                        backendStatus.connectionState
                    },
                    isProcessing = uiState.isProcessing,
                    processingProgress = uiState.processingProgress,
                    isCleaned = uiState.isCleaned,
                    isViewingCleaned = uiState.isViewingCleaned,
                    isExporting = uiState.isExportingToGallery,
                    onBack = onNavigateBack,
                    onOpenColab = {
                        exoPlayer.pause()
                        editorViewModel.openColabSheet()
                    },
                    onClean = {
                        exoPlayer.pause()
                        editorViewModel.startCleanVideo()
                    },
                    onToggleCleanedPreview = editorViewModel::toggleCleanedPreview,
                    onExportClick = {
                        exoPlayer.pause()
                        editorViewModel.exportCleanedToGallery()
                    },
                    modifier = Modifier.statusBarsPadding()
                )

                // Cinema Video Stage with Animated Gradient Perimeter + Particles Aura when Processing
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val videoAspect = playerVideoAspect.coerceIn(0.25f, 4f)

                    val containerW = maxWidth
                    val containerH = maxHeight
                    val containerAspect = if (containerH.value > 0f) containerW.value / containerH.value else 1f

                    val fittedW = if (videoAspect > containerAspect) containerW else containerH * videoAspect
                    val fittedH = if (videoAspect > containerAspect) containerW / videoAspect else containerH

                    Box(
                        modifier = Modifier
                            .size(width = fittedW, height = fittedH)
                            .clip(RoundedCornerShape(20.dp))
                            .background(ObsidianNoir)
                            .border(
                                width = 1.dp,
                                brush = Brush.linearGradient(
                                    listOf(
                                        Color.White.copy(alpha = 0.20f),
                                        RoseBlush.copy(alpha = 0.14f),
                                        Color.White.copy(alpha = 0.04f)
                                    )
                                ),
                                shape = RoundedCornerShape(20.dp)
                            )
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    player = exoPlayer
                                    useController = false
                                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                                    setBackgroundColor(android.graphics.Color.BLACK)
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                }
                            },
                            update = { view ->
                                if (view.player !== exoPlayer) view.player = exoPlayer
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable {
                                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                }
                        )

                        // Interactive spatial mask overlays (hidden when viewing Colab Cleaned output, processing, or hidden via eye toggle)
                        if (!uiState.isViewingCleaned && !uiState.isProcessing && uiState.isErasePreviewEnabled) {
                            val density = LocalDensity.current
                            val stageWidthPx = with(density) { fittedW.toPx().coerceAtLeast(1f) }
                            val stageHeightPx = with(density) { fittedH.toPx().coerceAtLeast(1f) }

                            val visibleMasks = uiState.masks.filter { mask ->
                                uiState.playheadMs in mask.startMs..mask.endMs || mask.id == uiState.selectedMaskId
                            }

                            val videoRefWidth = (project?.width ?: 1080).coerceAtLeast(360).toFloat()
                            val pxScale = (stageWidthPx / videoRefWidth).coerceIn(0.25f, 1.5f)
                            visibleMasks.forEach { mask ->
                                LiquidMaskOverlayBox(
                                    mask = mask,
                                    isSelected = mask.id == uiState.selectedMaskId,
                                    stageWidthPx = stageWidthPx,
                                    stageHeightPx = stageHeightPx,
                                    dilateStagePx = uiState.dilatePx * pxScale,
                                    featherStagePx = uiState.featherPx * pxScale,
                                    onSelect = { editorViewModel.selectMask(mask.id) },
                                    onUpdateBounds = { l, t, r, b ->
                                        editorViewModel.updateMaskBounds(mask, l, t, r, b)
                                    }
                                )
                            }
                        }

                        if (uiState.isCleaned && !uiState.isProcessing) {
                            Text(
                                text = if (uiState.isViewingCleaned) "CLEANED" else "ORIGINAL",
                                style = MonoBadgeStyle,
                                color = if (uiState.isViewingCleaned) SoftEmerald else WarmPorcelain,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(10.dp)
                                    .clip(CircleShape)
                                    .background(ObsidianNoir.copy(alpha = 0.72f))
                                    .padding(horizontal = 9.dp, vertical = 3.dp)
                            )
                        }

                        if (uiState.isProcessing) {
                            VideoProcessingAuraOverlay(
                                progress = uiState.processingProgress,
                                stageText = uiState.processingStage,
                                cornerRadius = 20.dp
                            )
                        }
                    }
                }

                // Pro CapCut / Edits Multi-Track Timeline (scrolls horizontally freely, ruler-only playhead, trim, markers & snap)
                TimelineDock(
                    durationMs = project?.durationMs ?: 5000L,
                    playheadMs = uiState.playheadMs,
                    isPlaying = uiState.isPlaying,
                    isErasePreviewEnabled = uiState.isErasePreviewEnabled,
                    filmstrip = uiState.filmstrip,
                    masks = uiState.masks,
                    selectedMaskId = uiState.selectedMaskId,
                    isVideoSelected = uiState.isVideoSelected,
                    trimStartMs = uiState.trimStartMs,
                    trimEndMs = uiState.trimEndMs,
                    hasActiveTrim = uiState.hasActiveTrim,
                    markers = uiState.markers,
                    isSnapEnabled = uiState.isSnapEnabled,
                    activeSnapGuideMs = uiState.activeSnapGuideMs,
                    onTogglePlay = {
                        if (exoPlayer.isPlaying) {
                            exoPlayer.pause()
                        } else {
                            if (uiState.hasActiveTrim && !uiState.isViewingCleaned) {
                                val pos = exoPlayer.currentPosition
                                if (pos < uiState.trimStartMs || pos >= uiState.trimEndMs) {
                                    exoPlayer.seekTo(uiState.trimStartMs)
                                    editorViewModel.updatePlayhead(uiState.trimStartMs)
                                }
                            }
                            exoPlayer.play()
                        }
                    },
                    onToggleErasePreview = editorViewModel::toggleErasePreview,
                    onSeekTo = { targetMs ->
                        exoPlayer.seekTo(targetMs)
                        editorViewModel.updatePlayhead(targetMs)
                    },
                    onSelectMask = { maskId ->
                        editorViewModel.selectMask(maskId)
                        if (maskId != null) {
                            uiState.masks.firstOrNull { it.id == maskId }?.let { mask ->
                                val mid = (mask.startMs + mask.endMs) / 2L
                                exoPlayer.seekTo(mid)
                                editorViewModel.updatePlayhead(mid)
                            }
                        }
                    },
                    onSelectVideoClip = editorViewModel::selectVideoClip,
                    onUpdateVideoTrim = { s, e ->
                        editorViewModel.updateVideoTrim(s, e)
                        val cur = exoPlayer.currentPosition
                        if (cur < s) exoPlayer.seekTo(s) else if (cur > e) exoPlayer.seekTo(e)
                    },
                    onResetVideoTrim = editorViewModel::resetVideoTrim,
                    onToggleMaskEnabled = editorViewModel::toggleMaskEnabled,
                    onUpdateMaskTiming = editorViewModel::updateMaskTiming,
                    onDeleteMask = editorViewModel::deleteMask,
                    onToggleMarkerAtPlayhead = editorViewModel::toggleMarkerAtPlayhead,
                    onRemoveMarker = editorViewModel::removeMarker,
                    onToggleSnap = editorViewModel::toggleSnap,
                    onSnapGuideChange = editorViewModel::setActiveSnapGuide
                )

                // Flush Edge-to-Edge Bottom-Hugging Edits / CapCut Pro Tool Dock
                val isEngineCustomized = uiState.selectedModel != EraseModelOption.LAMA ||
                    uiState.featherPx != 9 || uiState.dilatePx != 6
                EditsBottomHuggingToolBar(
                    isProcessing = uiState.isProcessing,
                    isColabOnline = backendStatus.isOnline,
                    isTrimActive = uiState.isVideoSelected || uiState.hasActiveTrim,
                    isEngineCustomized = isEngineCustomized,
                    isCompareActive = uiState.isCompareMode || (uiState.isCleaned && !uiState.isViewingCleaned),
                    hasMasks = uiState.masks.isNotEmpty(),
                    onDetect = editorViewModel::runAutoOcrScan,
                    onAddMask = editorViewModel::addManualMask,
                    onToggleTrim = { editorViewModel.selectVideoClip(!uiState.isVideoSelected) },
                    onOpenTune = { showTuneSheet = true },
                    onToggleCompare = editorViewModel::toggleCompareMode,
                    onClearMasks = editorViewModel::clearAllMasks
                )
            }
        }
    }

    // Model + Feather + Mask Expand Sheet (Colab T4 synced)
    if (showTuneSheet) {
        EraseTuneSheet(
            selectedModel = uiState.selectedModel,
            featherPx = uiState.featherPx,
            dilatePx = uiState.dilatePx,
            isColabOnline = backendStatus.isOnline,
            hasMasks = uiState.masks.any { it.isEnabled },
            onSelectModel = editorViewModel::selectModel,
            onFeatherChange = editorViewModel::updateFeatherPx,
            onDilateChange = editorViewModel::updateDilatePx,
            onResetDefaults = editorViewModel::resetInpaintDefaults,
            onApplyAndClean = {
                showTuneSheet = false
                editorViewModel.startCleanVideo()
            },
            onDismiss = { showTuneSheet = false }
        )
    }

    // Colab Connect Sheet accessible directly inside Editor whenever Colab is required
    if (uiState.showColabSheet) {
        ColabConnectSheet(
            backendStatus = backendStatus,
            isConnecting = hubUiState.isConnectingColab,
            isTestingConnection = hubUiState.isTestingConnection,
            testResultMessage = hubUiState.colabTestResult,
            testIsError = hubUiState.colabTestIsError,
            onRunInColab = { notebookUrl ->
                val target = notebookUrl.trim().takeIf { it.startsWith("https://") }
                    ?: "https://colab.research.google.com/"
                val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                }
                val launched = runCatching { context.startActivity(browserIntent) }.isSuccess
                if (!launched) {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
                }
            },
            onCopyCommandDone = {
                hubViewModel.showBanner("Command copied — paste in Colab cell & tap Run")
            },
            onTestConnection = hubViewModel::testColabConnection,
            onConnectTunnel = { url, key -> hubViewModel.connectColab(url, key, closeOnSuccess = true) },
            onDisconnect = hubViewModel::disconnectColab,
            onSaveNotebookUrl = hubViewModel::saveColabNotebookUrl,
            onDismiss = editorViewModel::dismissColabSheet
        )
    }

    // Export & Share Sheet after saving to Movies/Ghosteraser Cleaned
    val cleanedFile = uiState.cleanedVideoFile
    if (uiState.showExportSheet && cleanedFile != null && cleanedFile.exists()) {
        CleanedExportSheet(
            exportedFile = cleanedFile,
            savedToGallery = uiState.exportedToGallery,
            onShareFile = { file ->
                val shareUri = editorViewModel.getShareUri(file)
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "video/mp4"
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(sendIntent, "Share cleaned video"))
            },
            onDismiss = editorViewModel::dismissExportSheet
        )
    }
}

@Composable
private fun CapCutMinimalTopBar(
    isColabOnline: Boolean,
    colabState: ColabConnectionState,
    isProcessing: Boolean,
    processingProgress: Float,
    isCleaned: Boolean,
    isViewingCleaned: Boolean,
    isExporting: Boolean,
    onBack: () -> Unit,
    onOpenColab: () -> Unit,
    onClean: () -> Unit,
    onToggleCleanedPreview: () -> Unit,
    onExportClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("editor_back_button")
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(VelvetOxblood.copy(alpha = 0.72f))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = WarmPorcelain,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Compact Live T4 Status Pill when Colab is Online (tappable to manage connection)
            if (isColabOnline && !isProcessing) {
                LiquidGlassCard(
                    cornerRadius = 50.dp,
                    elevated = false,
                    accentTint = SoftEmerald,
                    onClick = onOpenColab,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("editor_colab_live_badge")
                ) {
                    Row(
                        modifier = Modifier
                            .padding(horizontal = 10.dp)
                            .align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudDone,
                            contentDescription = "Colab connected",
                            tint = SoftEmerald,
                            modifier = Modifier.size(14.dp)
                        )
                        Text("T4 Live", style = MonoBadgeStyle, color = SoftEmerald)
                    }
                }
            }
        }

        // Dynamic Right Action Cluster:
        // Offline -> Connect Colab | Processing -> % | Cleaned -> Cleaned + Reprocess + Export | Online -> Clean
        AnimatedContent(
            targetState = when {
                isProcessing -> "processing"
                !isColabOnline && !isCleaned -> "offline"
                isCleaned -> "cleaned"
                else -> "ready"
            },
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "topBarCleanState"
        ) { state ->
            when (state) {
                "processing" -> {
                    LiquidGlassCard(
                        cornerRadius = 50.dp,
                        elevated = true,
                        accentTint = RoseBlush,
                        modifier = Modifier.height(44.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .padding(horizontal = 16.dp)
                                .align(Alignment.Center),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                color = RoseBlush,
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = "${(processingProgress * 100).toInt()}%",
                                style = MonoBadgeStyle,
                                color = WarmPorcelain
                            )
                        }
                    }
                }

                "offline" -> {
                    val accent = if (colabState == ColabConnectionState.ERROR) AlertCoral else ChampagneGold
                    LiquidGlassCard(
                        cornerRadius = 50.dp,
                        elevated = true,
                        accentTint = accent,
                        onClick = onOpenColab,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("editor_connect_colab_button")
                    ) {
                        Row(
                            modifier = Modifier
                                .padding(horizontal = 14.dp)
                                .align(Alignment.Center),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            if (colabState == ColabConnectionState.CONNECTING) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(15.dp),
                                    color = ChampagneGold,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = if (colabState == ColabConnectionState.ERROR) {
                                        Icons.Rounded.CloudOff
                                    } else {
                                        Icons.Rounded.CloudQueue
                                    },
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Text(
                                text = if (colabState == ColabConnectionState.CONNECTING) {
                                    "Connecting…"
                                } else {
                                    stringResource(R.string.colab_pill_connect)
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = WarmPorcelain,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                "cleaned" -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LiquidGlassCard(
                            cornerRadius = 50.dp,
                            elevated = true,
                            accentTint = SoftEmerald,
                            onClick = onToggleCleanedPreview,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("editor_cleaned_pill")
                        ) {
                            Row(
                                modifier = Modifier
                                    .padding(horizontal = 11.dp)
                                    .align(Alignment.Center),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = SoftEmerald,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = stringResource(R.string.action_cleaned),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isViewingCleaned) SoftEmerald else WarmPorcelain
                                )
                            }
                        }

                        LiquidGlassCard(
                            cornerRadius = 50.dp,
                            elevated = true,
                            onClick = if (isColabOnline) onClean else onOpenColab,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("editor_reprocess_button")
                        ) {
                            Row(
                                modifier = Modifier
                                    .padding(horizontal = 11.dp)
                                    .align(Alignment.Center),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (isColabOnline) Icons.Rounded.Refresh else Icons.Rounded.CloudQueue,
                                    contentDescription = null,
                                    tint = if (isColabOnline) RoseBlush else ChampagneGold,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = if (isColabOnline) stringResource(R.string.action_reprocess) else "Colab",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = WarmPorcelain
                                )
                            }
                        }

                        IconButton(
                            onClick = onExportClick,
                            enabled = !isExporting,
                            modifier = Modifier.testTag("editor_export_button")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(LiquidCrimson, RoseBlush))),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isExporting) {
                                    CircularProgressIndicator(modifier = Modifier.size(15.dp), color = OnCrimson, strokeWidth = 2.dp)
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.FileUpload,
                                        contentDescription = stringResource(R.string.action_export),
                                        tint = OnCrimson,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                else -> {
                    LiquidGlassPrimaryButton(
                        onClick = onClean,
                        height = 48.dp,
                        modifier = Modifier.testTag("editor_clean_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = OnCrimson,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.action_clean),
                            style = MaterialTheme.typography.labelLarge,
                            color = OnCrimson,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EraseTuneSheet(
    selectedModel: EraseModelOption,
    featherPx: Int,
    dilatePx: Int,
    isColabOnline: Boolean,
    hasMasks: Boolean,
    onSelectModel: (EraseModelOption) -> Unit,
    onFeatherChange: (Int) -> Unit,
    onDilateChange: (Int) -> Unit,
    onResetDefaults: () -> Unit,
    onApplyAndClean: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SmokedMaroon,
        contentColor = WarmPorcelain,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Inpaint Engine", style = MaterialTheme.typography.titleLarge, color = WarmPorcelain)
                    Text(
                        text = if (isColabOnline) {
                            "Synced to Colab T4 · ${selectedModel.displayName} · Fth ${featherPx}px · Exp ${dilatePx}px"
                        } else {
                            "Connect Colab T4 to detect & clean video"
                        },
                        style = MonoBadgeStyle,
                        color = if (isColabOnline) SoftEmerald else ChampagneGold
                    )
                }
                TextButton(
                    onClick = onResetDefaults,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("tune_reset_button")
                ) {
                    Text("Reset", color = RoseBlush)
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Model", style = MaterialTheme.typography.labelLarge, color = MutedMauve)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    EraseModelOption.entries.forEach { option ->
                        val active = option == selectedModel
                        LiquidGlassCard(
                            cornerRadius = 16.dp,
                            elevated = active,
                            accentTint = if (active) LiquidCrimson else null,
                            onClick = { onSelectModel(option) },
                            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("model_option_${option.apiValue}")
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = option.displayName,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (active) WarmPorcelain else MutedMauve,
                                    maxLines = 1
                                )
                                Text(
                                    text = option.tag,
                                    style = MonoBadgeStyle,
                                    color = if (active) RoseBlush else ChampagneGold.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Edge Feather", style = MaterialTheme.typography.labelLarge, color = WarmPorcelain)
                    Text("${featherPx}px", style = MonoBadgeStyle, color = RoseBlush)
                }
                Text(
                    text = if (featherPx == 0) "Hard edge cutout (0px blend)" else "Softly blends inpainted border across ${featherPx}px",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedMauve
                )
                Slider(
                    value = featherPx.toFloat(),
                    onValueChange = { onFeatherChange(it.roundToInt()) },
                    valueRange = 0f..24f,
                    colors = SliderDefaults.colors(
                        thumbColor = WarmPorcelain,
                        activeTrackColor = LiquidCrimson,
                        inactiveTrackColor = VelvetOxblood
                    ),
                    modifier = Modifier.testTag("tune_feather_slider")
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Mask Expand", style = MaterialTheme.typography.labelLarge, color = WarmPorcelain)
                    Text("${dilatePx}px", style = MonoBadgeStyle, color = ChampagneGold)
                }
                Text(
                    text = if (dilatePx == 0) "Exact box bounds (no expansion)" else "Expands every mask outward by ${dilatePx}px to catch shadows & outlines",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedMauve
                )
                Slider(
                    value = dilatePx.toFloat(),
                    onValueChange = { onDilateChange(it.roundToInt()) },
                    valueRange = 0f..20f,
                    colors = SliderDefaults.colors(
                        thumbColor = WarmPorcelain,
                        activeTrackColor = ChampagneGold,
                        inactiveTrackColor = VelvetOxblood
                    ),
                    modifier = Modifier.testTag("tune_dilate_slider")
                )
            }

            LiquidGlassPrimaryButton(
                onClick = onApplyAndClean,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tune_apply_clean_button")
            ) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = OnCrimson, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        !isColabOnline -> "Connect Colab & Apply"
                        hasMasks -> "Apply & Clean on Colab T4"
                        else -> "Apply & Auto-Clean on Colab T4"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = OnCrimson,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun LiquidMaskOverlayBox(
    mask: TextMaskRegionEntity,
    isSelected: Boolean,
    stageWidthPx: Float,
    stageHeightPx: Float,
    dilateStagePx: Float,
    featherStagePx: Float,
    onSelect: () -> Unit,
    onUpdateBounds: (Float, Float, Float, Float) -> Unit
) {
    val density = LocalDensity.current
    val xPx = (mask.left * stageWidthPx).roundToInt()
    val yPx = (mask.top * stageHeightPx).roundToInt()
    val rawWidthPx = ((mask.right - mask.left) * stageWidthPx).coerceAtLeast(48f)
    val rawHeightPx = ((mask.bottom - mask.top) * stageHeightPx).coerceAtLeast(32f)
    val widthDp = with(density) { rawWidthPx.toDp() }
    val heightDp = with(density) { rawHeightPx.toDp() }

    val latestMask by rememberUpdatedState(mask)
    val latestSelect by rememberUpdatedState(onSelect)
    val latestUpdateBounds by rememberUpdatedState(onUpdateBounds)

    val borderColor = when {
        !mask.isEnabled -> MutedMauve.copy(alpha = 0.65f)
        mask.isAutoDetected -> RoseBlush
        else -> ChampagneGold
    }

    // Visual preview of Mask Expand + Edge Feather outer zone when mask is selected
    val totalHaloPx = (dilateStagePx + featherStagePx).coerceAtLeast(0f)
    if (isSelected && mask.isEnabled && totalHaloPx >= 1.5f) {
        val haloX = (xPx - totalHaloPx).coerceAtLeast(0f).roundToInt()
        val haloY = (yPx - totalHaloPx).coerceAtLeast(0f).roundToInt()
        val haloW = (rawWidthPx + totalHaloPx * 2f).coerceAtMost(stageWidthPx - haloX).coerceAtLeast(rawWidthPx)
        val haloH = (rawHeightPx + totalHaloPx * 2f).coerceAtMost(stageHeightPx - haloY).coerceAtLeast(rawHeightPx)
        Box(
            modifier = Modifier
                .offset { IntOffset(haloX, haloY) }
                .size(width = with(density) { haloW.toDp() }, height = with(density) { haloH.toDp() })
                .clip(RoundedCornerShape(10.dp))
                .background(RoseBlush.copy(alpha = 0.08f))
                .border(1.dp, RoseBlush.copy(alpha = 0.42f), RoundedCornerShape(10.dp))
        )
    }

    // 1. Movable Mask Box Body (keyed ONLY on mask.id + stage size so drag NEVER cancels!)
    Box(
        modifier = Modifier
            .offset { IntOffset(xPx, yPx) }
            .size(width = widthDp, height = heightDp)
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (mask.isEnabled) borderColor.copy(alpha = if (isSelected) 0.20f else 0.10f)
                else ObsidianNoir.copy(alpha = 0.25f)
            )
            .border(if (isSelected) 2.2.dp else 1.2.dp, borderColor, RoundedCornerShape(8.dp))
            .clickable(onClick = onSelect)
            .pointerInput(mask.id, stageWidthPx, stageHeightPx) {
                var anchorL = 0f
                var anchorT = 0f
                var anchorW = 0.2f
                var anchorH = 0.1f
                var accumDx = 0f
                var accumDy = 0f
                detectDragGestures(
                    onDragStart = {
                        latestSelect()
                        val cur = latestMask
                        anchorL = cur.left
                        anchorT = cur.top
                        anchorW = (cur.right - cur.left).coerceAtLeast(0.05f)
                        anchorH = (cur.bottom - cur.top).coerceAtLeast(0.03f)
                        accumDx = 0f
                        accumDy = 0f
                    }
                ) { change, dragAmount ->
                    change.consume()
                    accumDx += dragAmount.x
                    accumDy += dragAmount.y
                    val dx = accumDx / stageWidthPx
                    val dy = accumDy / stageHeightPx
                    val newL = (anchorL + dx).coerceIn(0f, (1f - anchorW).coerceAtLeast(0f))
                    val newT = (anchorT + dy).coerceIn(0f, (1f - anchorH).coerceAtLeast(0f))
                    latestUpdateBounds(newL, newT, newL + anchorW, newT + anchorH)
                }
            }
            .testTag("mask_overlay_box_${mask.id}")
    )

    // 2. Sibling 48dp Resize Handle anchored at bottom-right corner so thin subtitle boxes stay effortless to move AND resize
    if (isSelected) {
        val handleSizePx = with(density) { 48.dp.toPx() }
        val handleX = ((xPx + rawWidthPx - handleSizePx * 0.58f)
            .coerceIn(0f, (stageWidthPx - handleSizePx).coerceAtLeast(0f))).roundToInt()
        val handleY = ((yPx + rawHeightPx - handleSizePx * 0.58f)
            .coerceIn(0f, (stageHeightPx - handleSizePx).coerceAtLeast(0f))).roundToInt()

        Box(
            modifier = Modifier
                .offset { IntOffset(handleX, handleY) }
                .size(48.dp)
                .pointerInput(mask.id, stageWidthPx, stageHeightPx) {
                    var anchorL = 0f
                    var anchorT = 0f
                    var anchorR = 0.5f
                    var anchorB = 0.5f
                    var accumDx = 0f
                    var accumDy = 0f
                    detectDragGestures(
                        onDragStart = {
                            val cur = latestMask
                            anchorL = cur.left
                            anchorT = cur.top
                            anchorR = cur.right
                            anchorB = cur.bottom
                            accumDx = 0f
                            accumDy = 0f
                        }
                    ) { change, dragAmount ->
                        change.consume()
                        accumDx += dragAmount.x
                        accumDy += dragAmount.y
                        val newR = (anchorR + accumDx / stageWidthPx).coerceIn(anchorL + 0.06f, 1f)
                        val newB = (anchorB + accumDy / stageHeightPx).coerceIn(anchorT + 0.035f, 1f)
                        latestUpdateBounds(anchorL, anchorT, newR, newB)
                    }
                }
                .testTag("mask_resize_handle_${mask.id}"),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(borderColor)
                    .border(1.5.dp, ObsidianNoir, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.OpenInFull,
                    contentDescription = "Resize mask",
                    tint = ObsidianNoir,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

/**
 * Flush Edge-to-Edge Bottom-Hugging Pro Tool Bar styled directly after Instagram Edits & CapCut:
 * - Zero bottom floating gap — surface extends seamlessly behind system navigation bar via navigationBarsPadding()
 * - Crisp 0.6dp hairline divider separating timeline from tools
 * - Uniform 60dp+ touch targets with clean active dot / pill indicators
 */
@Composable
private fun EditsBottomHuggingToolBar(
    isProcessing: Boolean,
    isColabOnline: Boolean,
    isTrimActive: Boolean,
    isEngineCustomized: Boolean,
    isCompareActive: Boolean,
    hasMasks: Boolean,
    onDetect: () -> Unit,
    onAddMask: () -> Unit,
    onToggleTrim: () -> Unit,
    onOpenTune: () -> Unit,
    onToggleCompare: () -> Unit,
    onClearMasks: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ObsidianNoir)
            .navigationBarsPadding()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.6.dp)
                .background(MaroonHairline.copy(alpha = 0.85f))
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            EditsToolButton(
                label = stringResource(R.string.action_auto_scan),
                icon = Icons.Rounded.AutoFixHigh,
                isActive = isProcessing,
                badgeDotColor = if (isColabOnline) SoftEmerald else ChampagneGold,
                accent = RoseBlush,
                enabled = !isProcessing,
                onClick = onDetect,
                modifier = Modifier.testTag("tool_auto_scan_button")
            )
            EditsToolButton(
                label = stringResource(R.string.action_draw_mask),
                icon = Icons.Rounded.AddBox,
                isActive = false,
                accent = ChampagneGold,
                enabled = !isProcessing,
                onClick = onAddMask,
                modifier = Modifier.testTag("tool_add_mask_button")
            )
            EditsToolButton(
                label = "Trim",
                icon = Icons.Rounded.ContentCut,
                isActive = isTrimActive,
                accent = ChampagneGold,
                enabled = !isProcessing,
                onClick = onToggleTrim,
                modifier = Modifier.testTag("tool_trim_clip_button")
            )
            EditsToolButton(
                label = "Engine",
                icon = Icons.Rounded.Tune,
                isActive = isEngineCustomized,
                badgeDotColor = if (isEngineCustomized) ChampagneGold else null,
                accent = RoseBlush,
                enabled = !isProcessing,
                onClick = onOpenTune,
                modifier = Modifier.testTag("tool_model_tune_button")
            )
            EditsToolButton(
                label = stringResource(R.string.action_compare),
                icon = Icons.Rounded.Compare,
                isActive = isCompareActive,
                accent = RoseBlush,
                enabled = !isProcessing,
                onClick = onToggleCompare,
                modifier = Modifier.testTag("tool_compare_button")
            )
            EditsToolButton(
                label = stringResource(R.string.action_clear_masks),
                icon = Icons.Rounded.LayersClear,
                isActive = false,
                accent = MutedMauve,
                enabled = hasMasks && !isProcessing,
                onClick = onClearMasks,
                modifier = Modifier.testTag("tool_clear_masks_button")
            )
        }
    }
}

@Composable
private fun EditsToolButton(
    label: String,
    icon: ImageVector,
    isActive: Boolean,
    accent: Color,
    badgeDotColor: Color? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tint = when {
        !enabled -> MutedMauve.copy(alpha = 0.32f)
        isActive -> accent
        else -> WarmPorcelain.copy(alpha = 0.92f)
    }

    Column(
        modifier = modifier
            .widthIn(min = 60.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isActive) CrimsonContainer else Color.Transparent),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
            }
            if (badgeDotColor != null && enabled) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = (-1).dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(badgeDotColor)
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
            color = if (isActive) accent else if (enabled) MutedMauve else MutedMauve.copy(alpha = 0.32f),
            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}
