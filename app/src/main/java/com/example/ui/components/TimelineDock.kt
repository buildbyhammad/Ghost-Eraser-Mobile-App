package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.TextMaskRegionEntity
import com.example.ui.screens.formatTimecodeShort
import com.example.ui.theme.AlertCoral
import com.example.ui.theme.ChampagneContainer
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.LiquidCrimson
import com.example.ui.theme.MaroonHairline
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.MonoTimecodeStyle
import com.example.ui.theme.MutedMauve
import com.example.ui.theme.ObsidianNoir
import com.example.ui.theme.RoseBlush
import com.example.ui.theme.SmokedMaroon
import com.example.ui.theme.SubtleMauve
import com.example.ui.theme.VelvetOxblood
import com.example.ui.theme.WarmPorcelain
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

private val LEAD_PADDING_DP = 24.dp
private val TRAIL_PADDING_DP = 76.dp
private val RAIL_WIDTH_DP = 44.dp
private val VIDEO_LANE_HEIGHT = 54.dp
private val TEXT_LANE_HEIGHT = 38.dp
private val LANE_SPACING = 6.dp
private val TIMELINE_LAYERS_VIEWPORT_HEIGHT = 154.dp

/**
 * Pro CapCut / Edits Multi-Track Timeline:
 * - Finger drag across layers ALWAYS scrolls horizontally (zero gesture stealing)
 * - Playhead can ONLY be scrubbed on the pinned top Seconds Ruler bar
 * - Two-finger pinch-to-zoom (1x..8x) + 1-tap zoom cycle badge
 * - Editable & trimmable Video Clip layer (`trimStartMs..trimEndMs`)
 * - Editable, trimmable & horizontally draggable Text Box layers
 * - Timeline Markers (add/remove at playhead, tap marker to jump, long-press to remove)
 * - Magnetic Snapping (with On/Off toggle) to markers, playhead, and clip edges + golden flash guide
 * - Strictly contained timeline-only vertical scroll for multi-layer stacks
 */
@Composable
fun TimelineDock(
    durationMs: Long,
    playheadMs: Long,
    isPlaying: Boolean,
    isErasePreviewEnabled: Boolean,
    filmstrip: List<Bitmap>,
    masks: List<TextMaskRegionEntity>,
    selectedMaskId: Long?,
    isVideoSelected: Boolean,
    trimStartMs: Long,
    trimEndMs: Long,
    hasActiveTrim: Boolean,
    markers: List<Long>,
    isSnapEnabled: Boolean,
    activeSnapGuideMs: Long?,
    onTogglePlay: () -> Unit,
    onToggleErasePreview: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSelectMask: (Long?) -> Unit,
    onSelectVideoClip: (Boolean) -> Unit,
    onUpdateVideoTrim: (Long, Long) -> Unit,
    onResetVideoTrim: () -> Unit,
    onToggleMaskEnabled: (TextMaskRegionEntity) -> Unit,
    onUpdateMaskTiming: (TextMaskRegionEntity, Long, Long) -> Unit,
    onDeleteMask: (Long) -> Unit,
    onToggleMarkerAtPlayhead: () -> Unit,
    onRemoveMarker: (Long) -> Unit,
    onToggleSnap: () -> Unit,
    onSnapGuideChange: (Long?) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeDuration = durationMs.coerceAtLeast(1000L)
    val safeTrimEnd = if (trimEndMs <= 0L) safeDuration else trimEndMs.coerceIn(400L.coerceAtMost(safeDuration), safeDuration)
    val safeTrimStart = trimStartMs.coerceIn(0L, (safeTrimEnd - 400L).coerceAtLeast(0L))
    val playheadFraction = (playheadMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)

    val selectedMask = remember(masks, selectedMaskId) { masks.firstOrNull { it.id == selectedMaskId } }
    val markerNearPlayhead = remember(playheadMs, markers) {
        TimelineSnapEngine.findNearestMarker(playheadMs, markers, toleranceMs = 240L)
    }

    var dpPerSec by remember(safeDuration) { mutableFloatStateOf(-1f) }
    var lastTrackPx by remember(safeDuration) { mutableFloatStateOf(0f) }
    val horizontalScrollState = rememberScrollState()
    val verticalLayerScrollState = rememberScrollState()
    val haptic = LocalHapticFeedback.current

    val latestPlayheadMs by rememberUpdatedState(playheadMs)

    // Precompute magnetic snap targets (markers + playhead + bounds + video trim)
    val baseSnapTargets = remember(markers, playheadMs, safeTrimStart, safeTrimEnd, safeDuration) {
        buildSet {
            add(0L)
            add(safeDuration)
            add(safeTrimStart)
            add(safeTrimEnd)
            add(playheadMs)
            addAll(markers)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            .background(SmokedMaroon.copy(alpha = 0.96f))
            .border(
                width = 0.8.dp,
                brush = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.14f), Color.Transparent)),
                shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
            )
            .padding(top = 4.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // 1. Pro Transport Row: Timecode | Centered Play | Marker + Magnetic Snap + Mask Eye
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .height(48.dp)
        ) {
            Row(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = formatTimecodeShort(playheadMs),
                    style = MonoTimecodeStyle,
                    color = WarmPorcelain,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "/ ${formatTimecodeShort(safeDuration)}",
                    style = MonoTimecodeStyle,
                    color = MutedMauve
                )
            }

            // Centered Frame-Step (-1f) + Crisp White Play/Pause + Frame-Step (+1f)
            Row(
                modifier = Modifier.align(Alignment.Center),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val prevFrame = (playheadMs - TimelineTimeScale.FRAME_MS_30FPS).coerceAtLeast(0L)
                        onSeekTo(prevFrame)
                    },
                    modifier = Modifier.testTag("timeline_prev_frame_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronLeft,
                        contentDescription = "Previous frame",
                        tint = MutedMauve,
                        modifier = Modifier.size(19.dp)
                    )
                }

                IconButton(
                    onClick = onTogglePlay,
                    modifier = Modifier.testTag("editor_play_pause_button")
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(WarmPorcelain),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.cd_play_pause),
                            tint = ObsidianNoir,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }

                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val nextFrame = (playheadMs + TimelineTimeScale.FRAME_MS_30FPS).coerceAtMost(safeDuration)
                        onSeekTo(nextFrame)
                    },
                    modifier = Modifier.testTag("timeline_next_frame_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = "Next frame",
                        tint = MutedMauve,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            // Right Cluster: Marker Add/Remove | Magnetic Snap On/Off | Mask Visibility
            Row(
                modifier = Modifier.align(Alignment.CenterEnd),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleMarkerAtPlayhead()
                    },
                    modifier = Modifier.testTag("timeline_marker_toggle_button")
                ) {
                    Icon(
                        imageVector = if (markerNearPlayhead != null) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkAdd,
                        contentDescription = if (markerNearPlayhead != null) "Remove marker" else "Add marker",
                        tint = if (markerNearPlayhead != null) ChampagneGold else WarmPorcelain.copy(alpha = 0.85f),
                        modifier = Modifier.size(19.dp)
                    )
                }

                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleSnap()
                    },
                    modifier = Modifier.testTag("timeline_snap_toggle_button")
                ) {
                    MagnetSnapIcon(
                        enabled = isSnapEnabled,
                        modifier = Modifier.size(19.dp)
                    )
                }

                IconButton(
                    onClick = onToggleErasePreview,
                    modifier = Modifier.testTag("toggle_erase_preview_button")
                ) {
                    Icon(
                        imageVector = if (isErasePreviewEnabled) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                        contentDescription = stringResource(R.string.cd_toggle_mask),
                        tint = if (isErasePreviewEnabled) RoseBlush else MutedMauve,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }

        // 2. Ultra-Compact Contextual Strip for Selected Text Box or Selected Video Clip
        AnimatedVisibility(visible = selectedMask != null || isVideoSelected) {
            if (selectedMask != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(VelvetOxblood.copy(alpha = 0.88f))
                        .border(1.dp, RoseBlush.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                        .padding(start = 10.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "T",
                        style = MonoBadgeStyle,
                        color = RoseBlush,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(CrimsonContainer)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = selectedMask.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = WarmPorcelain,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${formatTimecodeShort(selectedMask.startMs)}–${formatTimecodeShort(selectedMask.endMs)}",
                        style = MonoBadgeStyle,
                        color = MutedMauve
                    )
                    IconButton(
                        onClick = { onToggleMaskEnabled(selectedMask) },
                        modifier = Modifier.testTag("selected_mask_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (selectedMask.isEnabled) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                            contentDescription = stringResource(R.string.cd_toggle_mask),
                            tint = if (selectedMask.isEnabled) RoseBlush else MutedMauve,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = { onDeleteMask(selectedMask.id) },
                        modifier = Modifier.testTag("selected_mask_delete_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.cd_delete_mask),
                            tint = AlertCoral,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            } else if (isVideoSelected) {
                val trimmedDurationMs = (safeTrimEnd - safeTrimStart).coerceAtLeast(0L)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(VelvetOxblood.copy(alpha = 0.88f))
                        .border(1.dp, WarmPorcelain.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
                        .padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "CLIP",
                        style = MonoBadgeStyle,
                        color = ChampagneGold,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(ChampagneContainer)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${formatTimecodeShort(safeTrimStart)} – ${formatTimecodeShort(safeTrimEnd)} (${"%.1f".format(trimmedDurationMs / 1000f)}s)",
                        style = MonoBadgeStyle,
                        color = WarmPorcelain,
                        modifier = Modifier.weight(1f)
                    )
                    if (hasActiveTrim) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(CircleShape)
                                .background(CrimsonContainer)
                                .clickable(onClick = onResetVideoTrim)
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                                .testTag("video_trim_reset_button")
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = RoseBlush, modifier = Modifier.size(13.dp))
                            Text("Reset", style = MonoBadgeStyle, color = RoseBlush)
                        }
                    } else {
                        Text("Drag edges to trim", style = MonoBadgeStyle, color = MutedMauve)
                    }
                }
            }
        }

        // 3. Multi-Track Timeline Surface with Outer 2-Finger Pinch-to-Zoom (True dpPerSecond Frame Expansion)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .testTag("timeline_filmstrip_scrubber")
        ) {
            val density = LocalDensity.current
            val trackViewportDp = (maxWidth - RAIL_WIDTH_DP - 4.dp).coerceAtLeast(160.dp)
            val trackViewportPx = with(density) { trackViewportDp.toPx().coerceAtLeast(1f) }
            val leadPadPx = with(density) { LEAD_PADDING_DP.toPx() }
            val trailPadPx = with(density) { TRAIL_PADDING_DP.toPx() }

            val minDpPerSec = TimelineTimeScale.minDpPerSec(trackViewportDp.value, safeDuration)
            val maxDpPerSec = TimelineTimeScale.MAX_DP_PER_SEC
            val activeDpPerSec = if (dpPerSec <= 0f) {
                minDpPerSec
            } else {
                dpPerSec.coerceIn(minDpPerSec, maxDpPerSec)
            }
            val latestDpPerSec by rememberUpdatedState(activeDpPerSec)
            val latestMinDpPerSec by rememberUpdatedState(minDpPerSec)

            val zoomedTrackDp = TimelineTimeScale.trackWidthDp(safeDuration, activeDpPerSec, (trackViewportDp - 12.dp).value).dp
            val zoomedTrackPx = with(density) { zoomedTrackDp.toPx().coerceAtLeast(1f) }
            val totalContentWidthDp = LEAD_PADDING_DP + zoomedTrackDp + TRAIL_PADDING_DP
            val totalContentWidthPx = leadPadPx + zoomedTrackPx + trailPadPx
            val snapThresholdMs = TimelineSnapEngine.computeThresholdMs(safeDuration, zoomedTrackPx)
            val relativeZoom = (activeDpPerSec / minDpPerSec).coerceAtLeast(1f)

            // Anchor playhead at its exact visual screen X position whenever zooming in/out
            LaunchedEffect(zoomedTrackPx) {
                val prev = lastTrackPx
                if (prev > 1f && abs(prev - zoomedTrackPx) > 1f) {
                    val anchored = TimelineTimeScale.anchoredScrollForZoom(
                        playheadMs = latestPlayheadMs,
                        durationMs = safeDuration,
                        leadPadPx = leadPadPx,
                        oldTrackPx = prev,
                        newTrackPx = zoomedTrackPx,
                        currentScrollPx = horizontalScrollState.value.toFloat(),
                        viewportWidthPx = trackViewportPx,
                        trailPadPx = trailPadPx
                    )
                    horizontalScrollState.scrollTo(anchored)
                }
                lastTrackPx = zoomedTrackPx
            }

            // Smoothly auto-follow playhead while playing
            LaunchedEffect(playheadMs, isPlaying) {
                if (isPlaying) {
                    val needlePx = leadPadPx + playheadFraction * zoomedTrackPx
                    val visibleStart = horizontalScrollState.value.toFloat()
                    val visibleEnd = visibleStart + trackViewportPx
                    if (needlePx < visibleStart + 36f || needlePx > visibleEnd - 56f) {
                        val maxScroll = (totalContentWidthPx - trackViewportPx).roundToInt().coerceAtLeast(0)
                        val target = (needlePx - trackViewportPx * 0.25f).roundToInt().coerceIn(0, maxScroll)
                        horizontalScrollState.scrollTo(target)
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(safeDuration) {
                        // Strictly 2+ finger pinch-to-zoom so 1-finger layer scrolling is NEVER interrupted
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val event = awaitPointerEvent()
                                val pressedCount = event.changes.count { it.pressed }
                                if (pressedCount >= 2) {
                                    val zoomDelta = event.calculateZoom()
                                    if (abs(zoomDelta - 1f) > 0.005f) {
                                        dpPerSec = (latestDpPerSec * zoomDelta)
                                            .coerceIn(latestMinDpPerSec, maxDpPerSec)
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }
            ) {
                // 3A. PINNED TOP SECONDS RULER BAR (ONLY area where playhead can be dragged!)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Left corner: Compact tap-to-cycle zoom pill (Fit -> 2x -> Detail -> Frame)
                    val zoomLabel = when {
                        activeDpPerSec >= 240f -> "Frm"
                        relativeZoom < 1.15f -> "Fit"
                        else -> "${"%.1f".format(relativeZoom)}x"
                    }
                    Box(
                        modifier = Modifier
                            .width(RAIL_WIDTH_DP)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = zoomLabel,
                            style = MonoBadgeStyle,
                            color = if (activeDpPerSec >= 240f) ChampagneGold else if (relativeZoom > 1.25f) RoseBlush else MutedMauve,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(CircleShape)
                                .background(
                                    when {
                                        activeDpPerSec >= 240f -> ChampagneContainer
                                        relativeZoom > 1.25f -> CrimsonContainer
                                        else -> VelvetOxblood.copy(alpha = 0.7f)
                                    }
                                )
                                .clickable {
                                    val pMid = (minDpPerSec * 2.5f).coerceIn(minDpPerSec, 110f)
                                    val pDetail = 160f.coerceAtLeast(minDpPerSec * 4f).coerceAtMost(maxDpPerSec)
                                    val pFrame = 310f.coerceAtMost(maxDpPerSec)
                                    dpPerSec = when {
                                        activeDpPerSec < pMid * 0.85f -> pMid
                                        activeDpPerSec < pDetail * 0.85f -> pDetail
                                        activeDpPerSec < pFrame * 0.85f -> pFrame
                                        else -> minDpPerSec
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                .testTag("timeline_zoom_reset_pill")
                        )
                    }

                    Spacer(Modifier.width(4.dp))

                    // Seconds Ruler — synced 1:1 with horizontalScrollState, handles playhead scrubbing & marker taps
                    SecondsRulerPlayheadBar(
                        durationMs = safeDuration,
                        playheadMs = playheadMs,
                        markers = markers,
                        isSnapEnabled = isSnapEnabled,
                        snapThresholdMs = snapThresholdMs,
                        scrollOffsetPx = horizontalScrollState.value.toFloat(),
                        leadPadPx = leadPadPx,
                        zoomedTrackPx = zoomedTrackPx,
                        viewportWidthPx = trackViewportPx,
                        onSeekTo = onSeekTo,
                        onRemoveMarker = onRemoveMarker,
                        onSnapGuideChange = onSnapGuideChange,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .testTag("timeline_seconds_ruler")
                    )
                }

                // Hairline divider separating pinned ruler from scrollable layers
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.8.dp)
                        .background(MaroonHairline.copy(alpha = 0.7f))
                )

                // 3B. TIMELINE-ONLY VERTICALLY SCROLLABLE MULTI-TRACK LAYERS VIEWPORT
                // Vertical scroll is strictly contained inside this fixed 154dp box!
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(TIMELINE_LAYERS_VIEWPORT_HEIGHT)
                        .verticalScroll(verticalLayerScrollState)
                        .padding(top = 6.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    // Left Track Rail (scrolls vertically in lockstep with layers, stays fixed horizontally)
                    Column(
                        modifier = Modifier.width(RAIL_WIDTH_DP),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(LANE_SPACING)
                    ) {
                        // Video Clip rail label
                        Box(
                            modifier = Modifier
                                .width(RAIL_WIDTH_DP)
                                .height(VIDEO_LANE_HEIGHT)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isVideoSelected) ChampagneContainer.copy(alpha = 0.8f) else Color.Transparent)
                                .clickable { onSelectVideoClip(!isVideoSelected) },
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = Icons.Rounded.Videocam,
                                    contentDescription = "Select video clip",
                                    tint = if (isVideoSelected) ChampagneGold else MutedMauve,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "Clip",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isVideoSelected) ChampagneGold else MutedMauve
                                )
                            }
                        }

                        if (masks.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .width(RAIL_WIDTH_DP)
                                    .height(TEXT_LANE_HEIGHT),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(
                                        imageVector = Icons.Rounded.TextFields,
                                        contentDescription = null,
                                        tint = SubtleMauve,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text("Text", style = MaterialTheme.typography.labelSmall, color = SubtleMauve)
                                }
                            }
                        } else {
                            masks.forEachIndexed { index, mask ->
                                val isSelected = mask.id == selectedMaskId
                                Box(
                                    modifier = Modifier
                                        .width(RAIL_WIDTH_DP)
                                        .height(TEXT_LANE_HEIGHT)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isSelected) CrimsonContainer.copy(alpha = 0.85f) else Color.Transparent)
                                        .clickable { onSelectMask(if (isSelected) null else mask.id) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "T${index + 1}",
                                        style = MonoBadgeStyle,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSelected) WarmPorcelain else if (mask.isEnabled) RoseBlush else SubtleMauve
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.width(4.dp))

                    // Right Horizontally Scrollable Layers Area
                    // Finger drag anywhere on tracks or empty space glides smoothly left/right!
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(horizontalScrollState)
                    ) {
                        Box(
                            modifier = Modifier.width(totalContentWidthDp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = LEAD_PADDING_DP, end = TRAIL_PADDING_DP),
                                verticalArrangement = Arrangement.spacedBy(LANE_SPACING)
                            ) {
                                // Layer 0: Editable & Trimmable Video Clip Filmstrip
                                val videoSnapTargets = remember(markers, playheadMs, masks, safeDuration) {
                                    buildSet {
                                        add(0L)
                                        add(safeDuration)
                                        add(playheadMs)
                                        addAll(markers)
                                        masks.forEach {
                                            add(it.startMs)
                                            add(it.endMs)
                                        }
                                    }
                                }
                                EditableVideoClipTrack(
                                    filmstrip = filmstrip,
                                    durationMs = safeDuration,
                                    trimStartMs = safeTrimStart,
                                    trimEndMs = safeTrimEnd,
                                    trackWidthPx = zoomedTrackPx,
                                    isSelected = isVideoSelected,
                                    isSnapEnabled = isSnapEnabled,
                                    snapTargets = videoSnapTargets,
                                    snapThresholdMs = snapThresholdMs,
                                    onSelect = { onSelectVideoClip(!isVideoSelected) },
                                    onUpdateTrim = onUpdateVideoTrim,
                                    onSnapGuideChange = onSnapGuideChange
                                )

                                // Layers 1..N: Editable, Trimmable & Draggable Text Box Layers
                                if (masks.isEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(TEXT_LANE_HEIGHT)
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(ObsidianNoir.copy(alpha = 0.42f))
                                            .border(0.8.dp, MaroonHairline.copy(alpha = 0.55f), RoundedCornerShape(9.dp)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "Detect text or tap Mask to add layers",
                                            style = MonoBadgeStyle,
                                            color = SubtleMauve
                                        )
                                    }
                                } else {
                                    masks.forEach { mask ->
                                        val maskSnapTargets = remember(baseSnapTargets, masks, mask.id) {
                                            buildSet {
                                                addAll(baseSnapTargets)
                                                masks.forEach { other ->
                                                    if (other.id != mask.id) {
                                                        add(other.startMs)
                                                        add(other.endMs)
                                                    }
                                                }
                                            }
                                        }
                                        EditableTextBoxTrack(
                                            mask = mask,
                                            durationMs = safeDuration,
                                            trackWidthPx = zoomedTrackPx,
                                            isSelected = mask.id == selectedMaskId,
                                            isSnapEnabled = isSnapEnabled,
                                            snapTargets = maskSnapTargets,
                                            snapThresholdMs = snapThresholdMs,
                                            onSelect = {
                                                onSelectMask(if (mask.id == selectedMaskId) null else mask.id)
                                            },
                                            onUpdateTiming = { s, e -> onUpdateMaskTiming(mask, s, e) },
                                            onSnapGuideChange = onSnapGuideChange
                                        )
                                    }
                                }
                            }

                            // Passive Non-Intercepting Overlay: Marker Vertical Lines + Snap Guide + Playhead Laser
                            Canvas(modifier = Modifier.matchParentSize()) {
                                // 1. Subtle Golden Marker Lines across all layers
                                val dashEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                                markers.forEach { markerMs ->
                                    val mx = leadPadPx + ((markerMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f) * zoomedTrackPx)
                                    drawLine(
                                        color = ChampagneGold.copy(alpha = 0.45f),
                                        start = Offset(mx, 0f),
                                        end = Offset(mx, size.height),
                                        strokeWidth = 1.6f,
                                        pathEffect = dashEffect
                                    )
                                }

                                // 2. Bright Magnetic Snap Guide Flash when a clip or playhead snaps
                                activeSnapGuideMs?.let { snapMs ->
                                    val sx = leadPadPx + ((snapMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f) * zoomedTrackPx)
                                    drawLine(
                                        color = ChampagneGold.copy(alpha = 0.30f),
                                        start = Offset(sx, 0f),
                                        end = Offset(sx, size.height),
                                        strokeWidth = 7f
                                    )
                                    drawLine(
                                        color = ChampagneGold,
                                        start = Offset(sx, 0f),
                                        end = Offset(sx, size.height),
                                        strokeWidth = 2.4f
                                    )
                                }

                                // 3. Passive Playhead Laser (NEVER steals finger scroll over layers!)
                                val needleX = leadPadPx + (playheadFraction * zoomedTrackPx)
                                drawLine(
                                    brush = Brush.verticalGradient(listOf(WarmPorcelain, RoseBlush, LiquidCrimson)),
                                    start = Offset(needleX, 0f),
                                    end = Offset(needleX, size.height),
                                    strokeWidth = 2.6f
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Top Seconds Ruler Bar — the ONLY touch region that moves the Playhead!
 * Renders adaptive time ticks, golden diamond markers (tap to jump, long-press to remove),
 * and the playhead cap pill, synced 1:1 with the horizontal scroll offset of the layers below.
 */
@Composable
private fun SecondsRulerPlayheadBar(
    durationMs: Long,
    playheadMs: Long,
    markers: List<Long>,
    isSnapEnabled: Boolean,
    snapThresholdMs: Long,
    scrollOffsetPx: Float,
    leadPadPx: Float,
    zoomedTrackPx: Float,
    viewportWidthPx: Float,
    onSeekTo: (Long) -> Unit,
    onRemoveMarker: (Long) -> Unit,
    onSnapGuideChange: (Long?) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val durationSec = (durationMs / 1000f).coerceAtLeast(1f)
    val pxPerSec = zoomedTrackPx / durationSec

    val latestScroll by rememberUpdatedState(scrollOffsetPx)
    val latestMarkers by rememberUpdatedState(markers)
    val latestSnapEnabled by rememberUpdatedState(isSnapEnabled)
    val latestThreshold by rememberUpdatedState(snapThresholdMs)
    val latestSeek by rememberUpdatedState(onSeekTo)
    val latestRemoveMarker by rememberUpdatedState(onRemoveMarker)
    val latestSnapGuide by rememberUpdatedState(onSnapGuideChange)

    val majorStepSec = remember(pxPerSec) { TimelineTimeScale.computeMajorStepSec(pxPerSec) }
    val minorDivs = remember(majorStepSec) { TimelineTimeScale.minorSubdivisions(majorStepSec) }
    val minorStepSec = majorStepSec / minorDivs.toFloat()

    // Compute visible time window so even 10-minute clips at 360dp/s frame-zoom stay 60fps
    val visibleStartSec = (((scrollOffsetPx - leadPadPx) / zoomedTrackPx) * durationSec - majorStepSec)
        .coerceIn(0f, durationSec)
    val visibleEndSec = (((scrollOffsetPx + viewportWidthPx - leadPadPx) / zoomedTrackPx) * durationSec + majorStepSec)
        .coerceIn(0f, durationSec)
    val firstMajorIdx = floor((visibleStartSec / majorStepSec).toDouble()).toInt().coerceAtLeast(0)
    val lastMajorIdx = (floor((visibleEndSec / majorStepSec).toDouble()).toInt() + 1)
        .coerceAtMost(floor((durationSec / majorStepSec).toDouble()).toInt() + 1)

    Box(
        modifier = modifier
            .clipToBounds()
            .background(ObsidianNoir.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
            .pointerInput(durationMs, leadPadPx, zoomedTrackPx) {
                detectTapGestures(
                    onTap = { offset ->
                        val contentX = offset.x + latestScroll
                        val rawMs = (((contentX - leadPadPx) / zoomedTrackPx).coerceIn(0f, 1f) * durationMs).toLong()
                        val hitMarker = TimelineSnapEngine.findNearestMarker(rawMs, latestMarkers, toleranceMs = latestThreshold * 2)
                        latestSeek(hitMarker ?: rawMs)
                    },
                    onLongPress = { offset ->
                        val contentX = offset.x + latestScroll
                        val rawMs = (((contentX - leadPadPx) / zoomedTrackPx).coerceIn(0f, 1f) * durationMs).toLong()
                        val hitMarker = TimelineSnapEngine.findNearestMarker(rawMs, latestMarkers, toleranceMs = latestThreshold * 2)
                        if (hitMarker != null) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            latestRemoveMarker(hitMarker)
                        }
                    }
                )
            }
            .pointerInput(durationMs, leadPadPx, zoomedTrackPx) {
                var lastGuide: Long? = null
                detectHorizontalDragGestures(
                    onDragEnd = {
                        lastGuide = null
                        latestSnapGuide(null)
                    },
                    onDragCancel = {
                        lastGuide = null
                        latestSnapGuide(null)
                    }
                ) { change, _ ->
                    change.consume()
                    val contentX = change.position.x + latestScroll
                    val rawMs = (((contentX - leadPadPx) / zoomedTrackPx).coerceIn(0f, 1f) * durationMs).toLong()
                    val snap = TimelineSnapEngine.snapPoint(
                        rawMs = rawMs,
                        targets = latestMarkers + listOf(0L, durationMs),
                        thresholdMs = latestThreshold,
                        minMs = 0L,
                        maxMs = durationMs,
                        isSnapEnabled = latestSnapEnabled
                    )
                    if (snap.guideMs != null && snap.guideMs != lastGuide) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    lastGuide = snap.guideMs
                    latestSnapGuide(snap.guideMs)
                    latestSeek(snap.snappedMs)
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val h = size.height
            val startMinor = floor((visibleStartSec / minorStepSec).toDouble()).toInt().coerceAtLeast(0)
            val endMinor = (floor((visibleEndSec / minorStepSec).toDouble()).toInt() + 1)
                .coerceAtMost(floor((durationSec / minorStepSec).toDouble()).toInt() + 1)

            for (mIdx in startMinor..endMinor) {
                val t = mIdx * minorStepSec
                if (t > durationSec + 0.002f) break
                val x = leadPadPx + (t / durationSec) * zoomedTrackPx - scrollOffsetPx
                if (x in -10f..(size.width + 10f)) {
                    val isMajor = (mIdx % minorDivs == 0)
                    drawLine(
                        color = if (isMajor) SubtleMauve else MaroonHairline.copy(alpha = 0.72f),
                        start = Offset(x, if (isMajor) h * 0.56f else h * 0.76f),
                        end = Offset(x, h),
                        strokeWidth = if (isMajor) 2.2f else 1.25f
                    )
                }
            }

            // Golden Diamond Markers on the Seconds Ruler
            markers.forEach { markerMs ->
                val mx = leadPadPx + ((markerMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) * zoomedTrackPx) - scrollOffsetPx
                if (mx in -14f..(size.width + 14f)) {
                    val r = 6.5f
                    val cy = h * 0.62f
                    val diamond = Path().apply {
                        moveTo(mx, cy - r)
                        lineTo(mx + r, cy)
                        lineTo(mx, cy + r)
                        lineTo(mx - r, cy)
                        close()
                    }
                    drawPath(diamond, color = ChampagneGold)
                    drawPath(diamond, color = ObsidianNoir, style = Stroke(width = 1.4f))
                }
            }

            // Playhead Scrubber Cap on the Seconds Ruler
            val needleX = leadPadPx + ((playheadMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) * zoomedTrackPx) - scrollOffsetPx
            if (needleX in -16f..(size.width + 16f)) {
                val capW = 14f
                val capH = 11f
                val capPath = Path().apply {
                    moveTo(needleX - capW / 2f, h - capH - 3f)
                    lineTo(needleX + capW / 2f, h - capH - 3f)
                    lineTo(needleX + capW / 2f, h - 5f)
                    lineTo(needleX, h)
                    lineTo(needleX - capW / 2f, h - 5f)
                    close()
                }
                drawPath(capPath, color = WarmPorcelain)
            }
        }

        // Visible Major Second / Sub-Second Labels translated by -scrollOffsetPx
        for (i in firstMajorIdx..lastMajorIdx) {
            val sec = i * majorStepSec
            if (sec > durationSec + 0.01f) break
            val xPx = (leadPadPx + (sec / durationSec) * zoomedTrackPx - scrollOffsetPx).roundToInt()
            if (xPx < -44 || xPx > (viewportWidthPx + 44f).roundToInt()) continue
            Text(
                text = TimelineTimeScale.formatRulerLabel(sec, majorStepSec),
                style = MaterialTheme.typography.labelSmall,
                color = if (majorStepSec <= 0.21f) RoseBlush.copy(alpha = 0.85f) else SubtleMauve,
                modifier = Modifier.offset { IntOffset(xPx - 6, 1) }
            )
        }
    }
}

/**
 * Layer 0: Editable & Trimmable Video Clip Filmstrip Track.
 * - Tapping selects/deselects to reveal left/right white CapCut trim handles.
 * - Dragging the filmstrip body NEVER intercepts horizontal scroll — finger drag glides layers smoothly!
 * - Dragging left/right trim handles adjusts video clip duration with magnetic snapping!
 */
@Composable
private fun EditableVideoClipTrack(
    filmstrip: List<Bitmap>,
    durationMs: Long,
    trimStartMs: Long,
    trimEndMs: Long,
    trackWidthPx: Float,
    isSelected: Boolean,
    isSnapEnabled: Boolean,
    snapTargets: Set<Long>,
    snapThresholdMs: Long,
    onSelect: () -> Unit,
    onUpdateTrim: (Long, Long) -> Unit,
    onSnapGuideChange: (Long?) -> Unit
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val startFrac = (trimStartMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 0.94f)
    val endFrac = (trimEndMs.toFloat() / durationMs.toFloat()).coerceIn(startFrac + 0.04f, 1f)
    val trimStartPx = (startFrac * trackWidthPx).roundToInt()
    val trimWidthPx = ((endFrac - startFrac) * trackWidthPx).coerceAtLeast(48f)
    val trimWidthDp = with(density) { trimWidthPx.toDp() }

    val latestStart by rememberUpdatedState(trimStartMs)
    val latestEnd by rememberUpdatedState(trimEndMs)
    val latestSnapEnabled by rememberUpdatedState(isSnapEnabled)
    val latestTargets by rememberUpdatedState(snapTargets)
    val latestThreshold by rememberUpdatedState(snapThresholdMs)
    val latestUpdateTrim by rememberUpdatedState(onUpdateTrim)
    val latestSnapGuide by rememberUpdatedState(onSnapGuideChange)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(VIDEO_LANE_HEIGHT)
            .clip(RoundedCornerShape(10.dp))
            .background(ObsidianNoir.copy(alpha = 0.7f))
            .clickable(onClick = onSelect)
            .testTag("timeline_video_clip_track")
    ) {
        // Full Adaptive Filmstrip Backdrop — tiles crisp aspect-preserved frames as time expands
        if (filmstrip.isNotEmpty()) {
            val tileTargetPx = with(density) { 42.dp.toPx().coerceAtLeast(24f) }
            val tileCount = (trackWidthPx / tileTargetPx).roundToInt().coerceIn(filmstrip.size.coerceAtMost(8), 96)
            Row(modifier = Modifier.fillMaxSize()) {
                for (tIdx in 0 until tileCount) {
                    val frameIdx = ((tIdx.toFloat() / tileCount.toFloat()) * filmstrip.size)
                        .toInt()
                        .coerceIn(0, filmstrip.lastIndex)
                    Image(
                        bitmap = filmstrip[frameIdx].asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            }
        } else {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("LOADING FRAMES", style = MonoBadgeStyle, color = MutedMauve)
            }
        }

        // Dark Scrim Over Trimmed-Out Leading & Trailing Ends
        Canvas(modifier = Modifier.fillMaxSize()) {
            val leftW = startFrac * size.width
            val rightX = endFrac * size.width
            if (leftW > 1f) {
                drawRect(
                    color = ObsidianNoir.copy(alpha = 0.76f),
                    topLeft = Offset.Zero,
                    size = Size(leftW, size.height)
                )
            }
            if (rightX < size.width - 1f) {
                drawRect(
                    color = ObsidianNoir.copy(alpha = 0.76f),
                    topLeft = Offset(rightX, 0f),
                    size = Size(size.width - rightX, size.height)
                )
            }
        }

        // Active Trimmed Window Frame + CapCut Left/Right Trim Handles (when selected)
        Box(
            modifier = Modifier
                .offset { IntOffset(trimStartPx, 0) }
                .width(trimWidthDp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(10.dp))
                .border(
                    width = if (isSelected) 2.2.dp else 1.dp,
                    color = if (isSelected) WarmPorcelain else Color.White.copy(alpha = 0.25f),
                    shape = RoundedCornerShape(10.dp)
                )
        ) {
            if (isSelected) {
                // Left Video Trim Handle
                TrimHandleEar(
                    isLeft = true,
                    color = WarmPorcelain,
                    width = 20.dp,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .testTag("video_trim_left_handle")
                        .pointerInput(durationMs, trackWidthPx) {
                            var anchorStartMs = 0L
                            var accumDx = 0f
                            var lastGuide: Long? = null
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    anchorStartMs = latestStart
                                    accumDx = 0f
                                    lastGuide = null
                                },
                                onDragEnd = {
                                    lastGuide = null
                                    latestSnapGuide(null)
                                },
                                onDragCancel = {
                                    lastGuide = null
                                    latestSnapGuide(null)
                                }
                            ) { change, dragAmount ->
                                change.consume()
                                accumDx += dragAmount
                                val rawStart = anchorStartMs + ((accumDx / trackWidthPx) * durationMs).toLong()
                                val maxStart = (latestEnd - 400L).coerceAtLeast(0L)
                                val snap = TimelineSnapEngine.snapPoint(
                                    rawMs = rawStart,
                                    targets = latestTargets,
                                    thresholdMs = latestThreshold,
                                    minMs = 0L,
                                    maxMs = maxStart,
                                    isSnapEnabled = latestSnapEnabled
                                )
                                if (snap.guideMs != null && snap.guideMs != lastGuide) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                lastGuide = snap.guideMs
                                latestSnapGuide(snap.guideMs)
                                latestUpdateTrim(snap.snappedMs, latestEnd)
                            }
                        }
                )

                // Right Video Trim Handle
                TrimHandleEar(
                    isLeft = false,
                    color = WarmPorcelain,
                    width = 20.dp,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .testTag("video_trim_right_handle")
                        .pointerInput(durationMs, trackWidthPx) {
                            var anchorEndMs = durationMs
                            var accumDx = 0f
                            var lastGuide: Long? = null
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    anchorEndMs = latestEnd
                                    accumDx = 0f
                                    lastGuide = null
                                },
                                onDragEnd = {
                                    lastGuide = null
                                    latestSnapGuide(null)
                                },
                                onDragCancel = {
                                    lastGuide = null
                                    latestSnapGuide(null)
                                }
                            ) { change, dragAmount ->
                                change.consume()
                                accumDx += dragAmount
                                val rawEnd = anchorEndMs + ((accumDx / trackWidthPx) * durationMs).toLong()
                                val minEnd = (latestStart + 400L).coerceAtMost(durationMs)
                                val snap = TimelineSnapEngine.snapPoint(
                                    rawMs = rawEnd,
                                    targets = latestTargets,
                                    thresholdMs = latestThreshold,
                                    minMs = minEnd,
                                    maxMs = durationMs,
                                    isSnapEnabled = latestSnapEnabled
                                )
                                if (snap.guideMs != null && snap.guideMs != lastGuide) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                lastGuide = snap.guideMs
                                latestSnapGuide(snap.guideMs)
                                latestUpdateTrim(latestStart, snap.snappedMs)
                            }
                        }
                )
            }
        }
    }
}

/**
 * Editable, Trimmable & Draggable Text Box Layer.
 * - When UNSELECTED: zero horizontal drag modifier -> finger drag scrolls all layers smoothly!
 * - When SELECTED:
 *     - Left/Right trim ears expand or shrink text box duration with magnetic snapping.
 *     - Center body slides the text box along the timeline with magnetic snapping on both edges.
 */
@Composable
private fun EditableTextBoxTrack(
    mask: TextMaskRegionEntity,
    durationMs: Long,
    trackWidthPx: Float,
    isSelected: Boolean,
    isSnapEnabled: Boolean,
    snapTargets: Set<Long>,
    snapThresholdMs: Long,
    onSelect: () -> Unit,
    onUpdateTiming: (Long, Long) -> Unit,
    onSnapGuideChange: (Long?) -> Unit
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val accent = if (mask.isAutoDetected) RoseBlush else ChampagneGold
    val fill = when {
        !mask.isEnabled -> VelvetOxblood.copy(alpha = 0.5f)
        mask.isAutoDetected -> CrimsonContainer.copy(alpha = 0.94f)
        else -> ChampagneContainer.copy(alpha = 0.94f)
    }

    val startFrac = (mask.startMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 0.96f)
    val endFrac = (mask.endMs.toFloat() / durationMs.toFloat()).coerceIn(startFrac + 0.03f, 1f)
    val barStartPx = (startFrac * trackWidthPx).roundToInt()
    val barWidthDp = with(density) { ((endFrac - startFrac) * trackWidthPx).coerceAtLeast(66f).toDp() }

    val latestStart by rememberUpdatedState(mask.startMs)
    val latestEnd by rememberUpdatedState(mask.endMs)
    val latestSnapEnabled by rememberUpdatedState(isSnapEnabled)
    val latestTargets by rememberUpdatedState(snapTargets)
    val latestThreshold by rememberUpdatedState(snapThresholdMs)
    val latestUpdateTiming by rememberUpdatedState(onUpdateTiming)
    val latestSnapGuide by rememberUpdatedState(onSnapGuideChange)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(TEXT_LANE_HEIGHT)
            .clip(RoundedCornerShape(9.dp))
            .background(ObsidianNoir.copy(alpha = 0.48f))
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset(barStartPx, 0) }
                .width(barWidthDp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(9.dp))
                .background(fill)
                .border(
                    width = if (isSelected) 2.dp else 1.dp,
                    color = if (!mask.isEnabled) MaroonHairline else if (isSelected) WarmPorcelain else accent.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(9.dp)
                )
                .clickable(onClick = onSelect)
                .then(
                    // Slide entire selected text box horizontally with magnetic edge snapping
                    if (isSelected) {
                        Modifier.pointerInput(mask.id, durationMs, trackWidthPx) {
                            var anchorStartMs = 0L
                            var anchorSpanMs = 500L
                            var accumDx = 0f
                            var lastGuide: Long? = null
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    anchorStartMs = latestStart
                                    anchorSpanMs = (latestEnd - latestStart).coerceAtLeast(250L)
                                    accumDx = 0f
                                    lastGuide = null
                                },
                                onDragEnd = {
                                    lastGuide = null
                                    latestSnapGuide(null)
                                },
                                onDragCancel = {
                                    lastGuide = null
                                    latestSnapGuide(null)
                                }
                            ) { change, dragAmount ->
                                change.consume()
                                accumDx += dragAmount
                                val rawStart = anchorStartMs + ((accumDx / trackWidthPx) * durationMs).toLong()
                                val snap = TimelineSnapEngine.snapRange(
                                    rawStartMs = rawStart,
                                    spanMs = anchorSpanMs,
                                    targets = latestTargets,
                                    thresholdMs = latestThreshold,
                                    durationMs = durationMs,
                                    isSnapEnabled = latestSnapEnabled
                                )
                                if (snap.guideMs != null && snap.guideMs != lastGuide) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                lastGuide = snap.guideMs
                                latestSnapGuide(snap.guideMs)
                                latestUpdateTiming(snap.startMs, snap.endMs)
                            }
                        }
                    } else {
                        Modifier
                    }
                )
        ) {
            if (isSelected) {
                // Left Text Trim Handle
                TrimHandleEar(
                    isLeft = true,
                    color = WarmPorcelain,
                    width = 18.dp,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .pointerInput(mask.id, durationMs, trackWidthPx) {
                            var anchorStartMs = 0L
                            var accumDx = 0f
                            var lastGuide: Long? = null
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    anchorStartMs = latestStart
                                    accumDx = 0f
                                    lastGuide = null
                                },
                                onDragEnd = {
                                    lastGuide = null
                                    latestSnapGuide(null)
                                },
                                onDragCancel = {
                                    lastGuide = null
                                    latestSnapGuide(null)
                                }
                            ) { change, dragAmount ->
                                change.consume()
                                accumDx += dragAmount
                                val rawStart = anchorStartMs + ((accumDx / trackWidthPx) * durationMs).toLong()
                                val maxStart = (latestEnd - 250L).coerceAtLeast(0L)
                                val snap = TimelineSnapEngine.snapPoint(
                                    rawMs = rawStart,
                                    targets = latestTargets,
                                    thresholdMs = latestThreshold,
                                    minMs = 0L,
                                    maxMs = maxStart,
                                    isSnapEnabled = latestSnapEnabled
                                )
                                if (snap.guideMs != null && snap.guideMs != lastGuide) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                lastGuide = snap.guideMs
                                latestSnapGuide(snap.guideMs)
                                latestUpdateTiming(snap.snappedMs, latestEnd)
                            }
                        }
                )
            }

            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = if (isSelected) 22.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Rounded.OpenWith,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(12.dp)
                    )
                } else {
                    Text(
                        text = "T",
                        style = MonoBadgeStyle,
                        fontWeight = FontWeight.Bold,
                        color = if (mask.isEnabled) accent else MutedMauve
                    )
                }
                Text(
                    text = mask.label,
                    style = MonoBadgeStyle,
                    color = if (mask.isEnabled) WarmPorcelain else MutedMauve,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isSelected) {
                // Right Text Trim Handle
                TrimHandleEar(
                    isLeft = false,
                    color = WarmPorcelain,
                    width = 18.dp,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .pointerInput(mask.id, durationMs, trackWidthPx) {
                            var anchorEndMs = durationMs
                            var accumDx = 0f
                            var lastGuide: Long? = null
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    anchorEndMs = latestEnd
                                    accumDx = 0f
                                    lastGuide = null
                                },
                                onDragEnd = {
                                    lastGuide = null
                                    latestSnapGuide(null)
                                },
                                onDragCancel = {
                                    lastGuide = null
                                    latestSnapGuide(null)
                                }
                            ) { change, dragAmount ->
                                change.consume()
                                accumDx += dragAmount
                                val rawEnd = anchorEndMs + ((accumDx / trackWidthPx) * durationMs).toLong()
                                val minEnd = (latestStart + 250L).coerceAtMost(durationMs)
                                val snap = TimelineSnapEngine.snapPoint(
                                    rawMs = rawEnd,
                                    targets = latestTargets,
                                    thresholdMs = latestThreshold,
                                    minMs = minEnd,
                                    maxMs = durationMs,
                                    isSnapEnabled = latestSnapEnabled
                                )
                                if (snap.guideMs != null && snap.guideMs != lastGuide) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                lastGuide = snap.guideMs
                                latestSnapGuide(snap.guideMs)
                                latestUpdateTiming(latestStart, snap.snappedMs)
                            }
                        }
                )
            }
        }
    }
}

@Composable
private fun TrimHandleEar(
    isLeft: Boolean,
    color: Color,
    width: Dp,
    modifier: Modifier = Modifier
) {
    val shape = if (isLeft) {
        RoundedCornerShape(topStart = 9.dp, bottomStart = 9.dp)
    } else {
        RoundedCornerShape(topEnd = 9.dp, bottomEnd = 9.dp)
    }
    Box(
        modifier = modifier
            .width(width)
            .fillMaxHeight()
            .clip(shape)
            .background(color),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(2.5.dp)
                .height(14.dp)
                .clip(CircleShape)
                .background(ObsidianNoir)
        )
    }
}

/**
 * Crisp custom U-magnet icon for the Magnetic Snap On/Off toggle button.
 */
@Composable
private fun MagnetSnapIcon(
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    val activeColor = if (enabled) ChampagneGold else MutedMauve.copy(alpha = 0.55f)
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.14f, cap = StrokeCap.Round)
        val pad = w * 0.18f
        val topY = h * 0.16f
        val midY = h * 0.52f

        // U-shaped magnet arc + legs
        val path = Path().apply {
            moveTo(pad, topY)
            lineTo(pad, midY)
            cubicTo(pad, h * 0.92f, w - pad, h * 0.92f, w - pad, midY)
            lineTo(w - pad, topY)
        }
        drawPath(path, color = activeColor, style = stroke)

        // Pole tips
        drawLine(
            color = if (enabled) WarmPorcelain else activeColor,
            start = Offset(pad, topY),
            end = Offset(pad, topY + h * 0.14f),
            strokeWidth = w * 0.17f,
            cap = StrokeCap.Butt
        )
        drawLine(
            color = if (enabled) WarmPorcelain else activeColor,
            start = Offset(w - pad, topY),
            end = Offset(w - pad, topY + h * 0.14f),
            strokeWidth = w * 0.17f,
            cap = StrokeCap.Butt
        )

        // Diagonal slash when snapping is turned OFF
        if (!enabled) {
            drawLine(
                color = AlertCoral.copy(alpha = 0.85f),
                start = Offset(w * 0.12f, h * 0.88f),
                end = Offset(w * 0.88f, h * 0.12f),
                strokeWidth = w * 0.11f,
                cap = StrokeCap.Round
            )
        }
    }
}
