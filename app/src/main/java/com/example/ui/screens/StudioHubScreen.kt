package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.BrandingWatermark
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.ColabConnectionState
import com.example.data.local.StudioBackendStatus
import com.example.data.local.VideoProjectWithMasks
import com.example.ui.components.ColabConnectSheet
import com.example.ui.components.LiquidGlassCard
import com.example.ui.components.LiquidGlassPrimaryButton
import com.example.ui.theme.AlertCoral
import com.example.ui.theme.ChampagneContainer
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.DeepRuby
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.LiquidCrimson
import com.example.ui.theme.MaroonHairline
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.MutedMauve
import com.example.ui.theme.ObsidianNoir
import com.example.ui.theme.OnCrimson
import com.example.ui.theme.RoseBlush
import com.example.ui.theme.RoseContainer
import com.example.ui.theme.SmokedMaroon
import com.example.ui.theme.SoftEmerald
import com.example.ui.theme.VelvetOxblood
import com.example.ui.theme.WarmPorcelain
import com.example.ui.viewmodel.HubViewModel
import java.io.File

private enum class ProjectFilter(val label: String) {
    ALL("All"),
    CLEANED("Cleaned"),
    DRAFTS("Drafts")
}

private enum class PendingPickerAction {
    OPEN_EDITOR,
    WATERMARK_PRESET,
    TRIM_PRESET,
    EXTRACT_AUDIO
}

private data class StudioQuickTool(
    val id: String,
    val label: String,
    val badge: String?,
    val icon: ImageVector,
    val accent: Color,
    val container: Color,
    val testTag: String
)

@Composable
fun StudioHubScreen(
    viewModel: HubViewModel,
    onOpenEditor: (Long, String) -> Unit,
    onOpenIdmGrabber: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    val backendStatus by viewModel.backendStatus.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var selectedFilter by rememberSaveable { mutableStateOf(ProjectFilter.ALL) }
    var pendingPickerAction by remember { mutableStateOf(PendingPickerAction.OPEN_EDITOR) }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            when (pendingPickerAction) {
                PendingPickerAction.OPEN_EDITOR -> viewModel.importVideo(uri) { id -> onOpenEditor(id, "none") }
                PendingPickerAction.WATERMARK_PRESET -> viewModel.importVideo(uri) { id -> onOpenEditor(id, "watermark") }
                PendingPickerAction.TRIM_PRESET -> viewModel.importVideo(uri) { id -> onOpenEditor(id, "trim") }
                PendingPickerAction.EXTRACT_AUDIO -> viewModel.extractAudioFromVideo(uri)
            }
        }
    }

    fun launchPicker(action: PendingPickerAction) {
        pendingPickerAction = action
        videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    }

    val filteredProjects = remember(projects, selectedFilter) {
        when (selectedFilter) {
            ProjectFilter.ALL -> projects
            ProjectFilter.CLEANED -> projects.filter {
                !it.project.exportedVideoPath.isNullOrBlank() && File(it.project.exportedVideoPath).exists()
            }
            ProjectFilter.DRAFTS -> projects.filter {
                it.project.exportedVideoPath.isNullOrBlank() || !File(it.project.exportedVideoPath).exists()
            }
        }
    }

    val quickTools = remember {
        listOf(
            StudioQuickTool(
                id = "erase",
                label = "Erase Text",
                badge = "AI",
                icon = Icons.Rounded.AutoFixHigh,
                accent = RoseBlush,
                container = CrimsonContainer,
                testTag = "hub_import_video_button"
            ),
            StudioQuickTool(
                id = "watermark",
                label = "Watermark",
                badge = "1-Tap",
                icon = Icons.Rounded.BrandingWatermark,
                accent = ChampagneGold,
                container = ChampagneContainer,
                testTag = "hub_tool_watermark"
            ),
            StudioQuickTool(
                id = "trim",
                label = "Trim Clip",
                badge = null,
                icon = Icons.Rounded.ContentCut,
                accent = LiquidCrimson,
                container = RoseContainer,
                testTag = "hub_tool_trim"
            ),
            StudioQuickTool(
                id = "capture",
                label = "Capture",
                badge = "HD",
                icon = Icons.Rounded.CloudDownload,
                accent = RoseBlush,
                container = VelvetOxblood,
                testTag = "hub_download_link_button"
            ),
            StudioQuickTool(
                id = "audio",
                label = "Extract Audio",
                badge = "Local",
                icon = Icons.Rounded.GraphicEq,
                accent = SoftEmerald,
                container = EmeraldContainer,
                testTag = "hub_tool_extract_audio"
            ),
            StudioQuickTool(
                id = "demo",
                label = "Demo Clip",
                badge = null,
                icon = Icons.Rounded.AutoAwesome,
                accent = ChampagneGold,
                container = VelvetOxblood,
                testTag = "hero_sample_clip_button"
            )
        )
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 158.dp),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 124.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .widthIn(max = 760.dp)
        ) {
            // 1. Pro Studio Top Bar with Live Pulsing Colab Pill
            item(span = { GridItemSpan(maxLineSpan) }) {
                CapCutStudioHeader(
                    backendStatus = backendStatus,
                    isConnecting = uiState.isConnectingColab || uiState.isTestingConnection,
                    onColabClick = viewModel::openColabSheet
                )
            }

            // 2. CapCut-Style Animated Shimmer "+ New Project" Hero Card
            item(span = { GridItemSpan(maxLineSpan) }) {
                AnimatedNewProjectHero(
                    isBusy = uiState.isImporting || uiState.isExtractingAudio,
                    busyLabel = if (uiState.isExtractingAudio) "Extracting audio..." else "Opening studio...",
                    isColabOnline = backendStatus.isOnline,
                    onClick = { launchPicker(PendingPickerAction.OPEN_EDITOR) }
                )
            }

            // 3. CapCut Horizontal Niche Tools Carousel (100% Real Functional Tools)
            item(span = { GridItemSpan(maxLineSpan) }) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(vertical = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(quickTools, key = { it.id }) { tool ->
                        CapCutToolTile(
                            tool = tool,
                            enabled = !uiState.isImporting && !uiState.isExtractingAudio,
                            onClick = {
                                when (tool.id) {
                                    "erase" -> launchPicker(PendingPickerAction.OPEN_EDITOR)
                                    "watermark" -> launchPicker(PendingPickerAction.WATERMARK_PRESET)
                                    "trim" -> launchPicker(PendingPickerAction.TRIM_PRESET)
                                    "capture" -> onOpenIdmGrabber()
                                    "audio" -> launchPicker(PendingPickerAction.EXTRACT_AUDIO)
                                    "demo" -> viewModel.createSampleDemoClip { id -> onOpenEditor(id, "none") }
                                }
                            }
                        )
                    }
                }
            }

            // 4. Live Cloud Engine Banner (T4 GPU Telemetry / 1-Tap Connect)
            item(span = { GridItemSpan(maxLineSpan) }) {
                ColabEngineTelemetryStrip(
                    backendStatus = backendStatus,
                    isConnecting = uiState.isConnectingColab || uiState.isTestingConnection,
                    onClick = viewModel::openColabSheet
                )
            }

            // 5. Projects Workspace Section Header + Filter Pills
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Projects",
                                style = MaterialTheme.typography.titleLarge,
                                color = WarmPorcelain,
                                fontWeight = FontWeight.Bold
                            )
                            if (projects.isNotEmpty()) {
                                Text(
                                    text = "${projects.size}",
                                    style = MonoBadgeStyle,
                                    color = RoseBlush,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(CrimsonContainer)
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }

                        // Compact CapCut Filter Pills (All / Cleaned / Drafts)
                        if (projects.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ProjectFilter.entries.forEach { filter ->
                                    val selected = selectedFilter == filter
                                    val bg by animateColorAsState(
                                        targetValue = if (selected) CrimsonContainer else VelvetOxblood.copy(alpha = 0.55f),
                                        label = "filterBg"
                                    )
                                    Text(
                                        text = filter.label,
                                        style = MonoBadgeStyle,
                                        color = if (selected) WarmPorcelain else MutedMauve,
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .clip(CircleShape)
                                            .background(bg)
                                            .border(
                                                width = 0.8.dp,
                                                color = if (selected) RoseBlush.copy(alpha = 0.55f) else MaroonHairline.copy(alpha = 0.6f),
                                                shape = CircleShape
                                            )
                                            .clickable { selectedFilter = filter }
                                            .padding(horizontal = 10.dp, vertical = 5.dp)
                                            .testTag("filter_${filter.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 6. Cinema Project Cards Grid or Animated Empty State
            if (filteredProjects.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyStudioGlassCard(
                        hasAnyProjects = projects.isNotEmpty(),
                        isCreating = uiState.isImporting,
                        onCreateDemo = { viewModel.createSampleDemoClip { id -> onOpenEditor(id, "none") } },
                        onResetFilter = { selectedFilter = ProjectFilter.ALL }
                    )
                }
            } else {
                items(filteredProjects, key = { it.project.id }) { item ->
                    CapCutProjectCard(
                        item = item,
                        onClick = { onOpenEditor(item.project.id, "none") },
                        onDelete = { viewModel.deleteProject(item.project.id) }
                    )
                }
            }
        }
    }

    if (uiState.showColabSheet) {
        ColabConnectSheet(
            backendStatus = backendStatus,
            isConnecting = uiState.isConnectingColab,
            isTestingConnection = uiState.isTestingConnection,
            testResultMessage = uiState.colabTestResult,
            testIsError = uiState.colabTestIsError,
            onRunInColab = { notebookUrl ->
                val target = notebookUrl.trim().takeIf { it.startsWith("https://") }
                    ?: "https://colab.research.google.com/"
                val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                }
                val launched = runCatching { context.startActivity(browserIntent) }.isSuccess
                if (!launched) {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
                        .onFailure { viewModel.showBanner("No browser found to open Colab") }
                }
            },
            onCopyCommandDone = {
                viewModel.showBanner("Command copied — paste in Colab cell & tap Run")
            },
            onTestConnection = viewModel::testColabConnection,
            onConnectTunnel = { url, key -> viewModel.connectColab(url, key) },
            onDisconnect = viewModel::disconnectColab,
            onSaveNotebookUrl = viewModel::saveColabNotebookUrl,
            onDismiss = viewModel::dismissColabSheet
        )
    }
}

@Composable
private fun CapCutStudioHeader(
    backendStatus: StudioBackendStatus,
    isConnecting: Boolean,
    onColabClick: () -> Unit
) {
    val effectiveState = if (isConnecting) ColabConnectionState.CONNECTING else backendStatus.connectionState
    val pillAccent = when (effectiveState) {
        ColabConnectionState.CONNECTED -> SoftEmerald
        ColabConnectionState.CONNECTING -> ChampagneGold
        ColabConnectionState.ERROR -> AlertCoral
        ColabConnectionState.DISCONNECTED -> RoseBlush
    }
    val pillLabel = when (effectiveState) {
        ColabConnectionState.CONNECTED -> stringResource(R.string.colab_pill_live)
        ColabConnectionState.CONNECTING -> stringResource(R.string.colab_pill_connecting)
        ColabConnectionState.ERROR -> stringResource(R.string.colab_pill_error)
        ColabConnectionState.DISCONNECTED -> stringResource(R.string.colab_pill_connect)
    }

    val pulseTransition = rememberInfiniteTransition(label = "liveDotPulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseScale"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_maroon_icon_1798043665181),
                contentDescription = stringResource(R.string.app_name),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .border(
                        1.dp,
                        Brush.linearGradient(listOf(Color.White.copy(alpha = 0.30f), RoseBlush.copy(alpha = 0.16f))),
                        RoundedCornerShape(12.dp)
                    )
            )
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    color = WarmPorcelain,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "AI VIDEO STUDIO",
                    style = MonoBadgeStyle.copy(fontSize = 9.5.sp, letterSpacing = 1.2.sp),
                    color = RoseBlush.copy(alpha = 0.85f)
                )
            }
        }

        LiquidGlassCard(
            cornerRadius = 50.dp,
            elevated = true,
            accentTint = pillAccent,
            onClick = onColabClick,
            modifier = Modifier
                .height(48.dp)
                .testTag("colab_connect_pill")
        ) {
            Row(
                modifier = Modifier
                    .padding(horizontal = 14.dp)
                    .align(Alignment.Center),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                when (effectiveState) {
                    ColabConnectionState.CONNECTING -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            color = ChampagneGold,
                            strokeWidth = 2.dp
                        )
                    }
                    ColabConnectionState.CONNECTED -> {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(16.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .scale(pulseScale)
                                    .clip(CircleShape)
                                    .background(SoftEmerald.copy(alpha = 0.25f))
                            )
                            Icon(
                                imageVector = Icons.Rounded.CloudDone,
                                contentDescription = stringResource(R.string.cd_colab_connect),
                                tint = SoftEmerald,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    ColabConnectionState.ERROR -> {
                        Icon(
                            imageVector = Icons.Rounded.CloudOff,
                            contentDescription = stringResource(R.string.cd_colab_connect),
                            tint = AlertCoral,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    ColabConnectionState.DISCONNECTED -> {
                        Icon(
                            imageVector = Icons.Rounded.CloudQueue,
                            contentDescription = stringResource(R.string.cd_colab_connect),
                            tint = ChampagneGold,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Text(
                    text = pillLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = when (effectiveState) {
                        ColabConnectionState.CONNECTED -> SoftEmerald
                        ColabConnectionState.ERROR -> AlertCoral
                        else -> WarmPorcelain
                    }
                )
            }
        }
    }
}

/**
 * CapCut-style animated hero banner with sweeping diagonal light shimmer + breathing crimson aura.
 */
@Composable
private fun AnimatedNewProjectHero(
    isBusy: Boolean,
    busyLabel: String,
    isColabOnline: Boolean,
    onClick: () -> Unit
) {
    val transition = rememberInfiniteTransition(label = "heroShimmer")
    val shimmerProgress by transition.animateFloat(
        initialValue = -0.5f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmerX"
    )
    val glowBreath by transition.animateFloat(
        initialValue = 0.14f,
        targetValue = 0.30f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glowBreath"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(148.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(LiquidCrimson, DeepRuby, Color(0xFF421223))
                )
            )
            .border(
                width = 1.2.dp,
                brush = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 0.38f),
                        RoseBlush.copy(alpha = 0.25f),
                        ChampagneGold.copy(alpha = 0.18f)
                    )
                ),
                shape = RoundedCornerShape(26.dp)
            )
            .clickable(enabled = !isBusy, onClick = onClick)
            .testTag("hub_new_project_hero")
    ) {
        // Subtle Cinema Hero Art Blended Underneath
        Image(
            painter = painterResource(id = R.drawable.img_maroon_hero_1798043665330),
            contentDescription = stringResource(R.string.cd_studio_hero),
            contentScale = ContentScale.Crop,
            alpha = 0.28f,
            modifier = Modifier.fillMaxSize()
        )

        // Animated Breathing Radial Glow + Diagonal Specular Shimmer Sweep
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(RoseBlush.copy(alpha = glowBreath), Color.Transparent),
                    center = Offset(size.width * 0.85f, size.height * 0.2f),
                    radius = size.width * 0.65f
                ),
                radius = size.width * 0.65f,
                center = Offset(size.width * 0.85f, size.height * 0.2f)
            )

            val sweepX = shimmerProgress * size.width
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color.White.copy(alpha = 0.16f),
                        Color.Transparent
                    ),
                    start = Offset(sweepX - size.width * 0.28f, 0f),
                    end = Offset(sweepX + size.width * 0.12f, size.height)
                )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 22.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isColabOnline) "BIG-LAMA T4 READY" else "COLAB T4 ENGINE",
                    style = MonoBadgeStyle.copy(fontSize = 10.sp, letterSpacing = 1.sp),
                    color = WarmPorcelain.copy(alpha = 0.92f),
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(ObsidianNoir.copy(alpha = 0.32f))
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                )
                Text(
                    text = "4K · 60FPS",
                    style = MonoBadgeStyle.copy(fontSize = 10.sp),
                    color = ChampagneGold
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(WarmPorcelain)
                        .border(2.dp, RoseBlush.copy(alpha = 0.45f), RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            color = LiquidCrimson,
                            strokeWidth = 2.5.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "New project",
                            tint = ObsidianNoir,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = if (isBusy) busyLabel else "New Project",
                        style = MaterialTheme.typography.headlineSmall,
                        color = WarmPorcelain,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Erase captions, watermarks & trim clips",
                        style = MaterialTheme.typography.bodySmall,
                        color = WarmPorcelain.copy(alpha = 0.84f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun CapCutToolTile(
    tool: StudioQuickTool,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(86.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(SmokedMaroon.copy(alpha = 0.88f))
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.16f), MaroonHairline.copy(alpha = 0.4f))
                ),
                shape = RoundedCornerShape(20.dp)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 6.dp)
            .testTag(tool.testTag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(tool.container)
                    .border(1.dp, tool.accent.copy(alpha = 0.30f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = tool.icon,
                    contentDescription = tool.label,
                    tint = tool.accent,
                    modifier = Modifier.size(22.dp)
                )
            }
            if (tool.badge != null) {
                Text(
                    text = tool.badge,
                    style = MonoBadgeStyle.copy(fontSize = 8.5.sp),
                    color = ObsidianNoir,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(tool.accent)
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
        }
        Text(
            text = tool.label,
            style = MaterialTheme.typography.labelMedium,
            color = WarmPorcelain,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ColabEngineTelemetryStrip(
    backendStatus: StudioBackendStatus,
    isConnecting: Boolean,
    onClick: () -> Unit
) {
    val isOnline = backendStatus.isOnline
    val accent = when {
        isConnecting -> ChampagneGold
        isOnline -> SoftEmerald
        backendStatus.connectionState == ColabConnectionState.ERROR -> AlertCoral
        else -> RoseBlush
    }

    LiquidGlassCard(
        cornerRadius = 18.dp,
        elevated = false,
        accentTint = if (isOnline) SoftEmerald else null,
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hub_colab_telemetry_strip")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.16f))
                    .border(1.dp, accent.copy(alpha = 0.38f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (isConnecting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = ChampagneGold, strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = if (isOnline) Icons.Rounded.CloudDone else Icons.Rounded.CloudQueue,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                Text(
                    text = when {
                        isConnecting -> "Connecting Google Colab T4..."
                        isOnline -> "${backendStatus.hardwareLabel} · ${backendStatus.lastLatencyMs}ms"
                        else -> "Connect Google Colab T4 GPU"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = WarmPorcelain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (isOnline) {
                        "RapidOCR & Big-LaMa cloud pipeline active"
                    } else {
                        "Required for AI text detection & neural video cleaning"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isOnline) SoftEmerald.copy(alpha = 0.85f) else MutedMauve,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MutedMauve,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun CapCutProjectCard(
    item: VideoProjectWithMasks,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val project = item.project
    val activeMasks = item.masks.count { it.isEnabled }
    val isCleaned = !project.exportedVideoPath.isNullOrBlank() && File(project.exportedVideoPath).exists()
    val resBadge = remember(project.width, project.height) {
        val shortEdge = minOf(project.width, project.height)
        when {
            shortEdge >= 2000 -> "4K"
            shortEdge >= 1000 -> "1080p"
            shortEdge >= 700 -> "720p"
            else -> "HD"
        }
    }

    LiquidGlassCard(
        cornerRadius = 20.dp,
        elevated = false,
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("project_card_${project.id}")
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.02f)
                    .background(VelvetOxblood)
            ) {
                if (project.thumbnailPath != null && File(project.thumbnailPath).exists()) {
                    AsyncImage(
                        model = File(project.thumbnailPath),
                        contentDescription = stringResource(R.string.cd_project_thumbnail),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.MovieCreation,
                        contentDescription = null,
                        tint = MutedMauve,
                        modifier = Modifier
                            .size(34.dp)
                            .align(Alignment.Center)
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(ObsidianNoir.copy(alpha = 0.16f), Color.Transparent, ObsidianNoir.copy(alpha = 0.78f))
                            )
                        )
                )

                Text(
                    text = formatTimecodeShort(project.durationMs),
                    style = MonoBadgeStyle,
                    color = WarmPorcelain,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(9.dp)
                        .clip(CircleShape)
                        .background(ObsidianNoir.copy(alpha = 0.72f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )

                if (isCleaned) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(9.dp)
                            .clip(CircleShape)
                            .background(EmeraldContainer.copy(alpha = 0.94f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = SoftEmerald, modifier = Modifier.size(11.dp))
                        Text("Cleaned", style = MonoBadgeStyle, color = SoftEmerald)
                    }
                } else {
                    Text(
                        text = resBadge,
                        style = MonoBadgeStyle,
                        color = ChampagneGold,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(9.dp)
                            .clip(CircleShape)
                            .background(ObsidianNoir.copy(alpha = 0.72f))
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(9.dp)
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(LiquidCrimson, RoseBlush))),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = OnCrimson, modifier = Modifier.size(18.dp))
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 2.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = project.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = WarmPorcelain,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when {
                            isCleaned -> "Ready to export"
                            activeMasks > 0 -> "$activeMasks text layer${if (activeMasks == 1) "" else "s"}"
                            else -> "Tap to edit"
                        },
                        style = MonoBadgeStyle,
                        color = if (isCleaned) SoftEmerald else if (activeMasks > 0) RoseBlush else MutedMauve,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("delete_project_${project.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.cd_delete_project),
                        tint = MutedMauve,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyStudioGlassCard(
    hasAnyProjects: Boolean,
    isCreating: Boolean,
    onCreateDemo: () -> Unit,
    onResetFilter: () -> Unit
) {
    LiquidGlassCard(
        cornerRadius = 22.dp,
        elevated = false,
        contentPadding = PaddingValues(24.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = if (hasAnyProjects) "No matching projects" else stringResource(R.string.empty_projects_title),
                style = MaterialTheme.typography.titleMedium,
                color = WarmPorcelain
            )
            if (hasAnyProjects) {
                LiquidGlassPrimaryButton(
                    onClick = onResetFilter,
                    modifier = Modifier.testTag("empty_reset_filter_button")
                ) {
                    Text("Show All Projects", color = OnCrimson, fontWeight = FontWeight.SemiBold)
                }
            } else {
                LiquidGlassPrimaryButton(
                    onClick = onCreateDemo,
                    enabled = !isCreating,
                    modifier = Modifier.testTag("empty_try_sample_button")
                ) {
                    if (isCreating) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = OnCrimson, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Creating...", color = OnCrimson, fontWeight = FontWeight.SemiBold)
                    } else {
                        Text(stringResource(R.string.action_try_demo), color = OnCrimson, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

fun formatTimecodeShort(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    val tenths = ((ms % 1000L) / 100L).coerceIn(0L, 9L)
    return "%02d:%02d.%d".format(mins, secs, tenths)
}
