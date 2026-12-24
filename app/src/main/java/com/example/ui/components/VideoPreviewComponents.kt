package com.example.ui.components

import android.net.Uri
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.data.local.DownloadTaskEntity
import com.example.media.MediaSnifferParser
import com.example.media.SniffedMediaCandidate
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.LiquidCrimson
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.MutedMauve
import com.example.ui.theme.ObsidianNoir
import com.example.ui.theme.OnCrimson
import com.example.ui.theme.RoseBlush
import com.example.ui.theme.SmokedMaroon
import com.example.ui.theme.SoftEmerald
import com.example.ui.theme.WarmPorcelain
import coil.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.delay
import java.io.File

/**
 * TikTok / Instagram Reels / YouTube Shorts-style full-screen vertical video preview overlay.
 * Plays direct streams or shows crisp HD poster for Colab-muxed streams (e.g. YouTube 1080p DASH),
 * lets the user switch between detected resolutions/sizes/formats, and downloads
 * directly to Clip Vault + Gallery (Movies/Ghosteraser).
 */
@OptIn(UnstableApi::class)
@Composable
fun FullScreenStreamPreviewDialog(
    candidates: List<SniffedMediaCandidate>,
    selectedCandidate: SniffedMediaCandidate,
    isPreparingDownload: Boolean = false,
    onSelectCandidate: (SniffedMediaCandidate) -> Unit,
    onDownloadSelected: (SniffedMediaCandidate) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val canStreamDirectly = !selectedCandidate.requiresColabDownload && selectedCandidate.url.startsWith("http")
    var isPlaying by remember { mutableStateOf(canStreamDirectly) }
    var isBuffering by remember { mutableStateOf(canStreamDirectly) }
    var isMuted by remember { mutableStateOf(false) }

    val exoPlayer = remember(selectedCandidate.url, canStreamDirectly) {
        if (!canStreamDirectly) {
            null
        } else {
            val headers = buildMap {
                if (selectedCandidate.referer.isNotBlank()) put("Referer", selectedCandidate.referer)
                if (selectedCandidate.cookieHeader.isNotBlank()) put("Cookie", selectedCandidate.cookieHeader)
            }
            val httpFactory = DefaultHttpDataSource.Factory()
                .setUserAgent(selectedCandidate.userAgent.ifBlank { MediaSnifferParser.MOBILE_CHROME_UA })
                .setAllowCrossProtocolRedirects(true)
                .setDefaultRequestProperties(headers)

            ExoPlayer.Builder(context)
                .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
                .build()
                .apply {
                    repeatMode = Player.REPEAT_MODE_ONE
                    setMediaItem(MediaItem.fromUri(selectedCandidate.url))
                    prepare()
                    playWhenReady = true
                }
        }
    }

    DisposableEffect(exoPlayer) {
        if (exoPlayer == null) {
            onDispose { }
        } else {
            val listener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    isBuffering = playbackState == Player.STATE_BUFFERING
                }

                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }
            }
            exoPlayer.addListener(listener)
            onDispose {
                exoPlayer.removeListener(listener)
                exoPlayer.release()
            }
        }
    }

    LaunchedEffect(isMuted, exoPlayer) {
        exoPlayer?.volume = if (isMuted) 0f else 1f
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianNoir)
        ) {
            if (exoPlayer != null) {
                // Edge-to-edge Media3 Player
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            setShutterBackgroundColor(android.graphics.Color.parseColor("#070506"))
                            player = exoPlayer
                        }
                    },
                    update = { view ->
                        if (view.player !== exoPlayer) {
                            view.player = exoPlayer
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (exoPlayer.isPlaying) {
                                exoPlayer.pause()
                            } else {
                                exoPlayer.play()
                            }
                        }
                )
            } else {
                // Crisp HD Poster Preview for Colab-muxed streams (YouTube Shorts 1080p, DASH video+audio)
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    if (selectedCandidate.thumbnailUrl.isNotBlank()) {
                        AsyncImage(
                            model = selectedCandidate.thumbnailUrl,
                            contentDescription = selectedCandidate.title,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    LiquidGlassCard(
                        cornerRadius = 24.dp,
                        elevated = true,
                        accentTint = SoftEmerald,
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = SoftEmerald, modifier = Modifier.size(18.dp))
                            Text(
                                text = "Colab HD Video + Audio Ready",
                                style = MonoBadgeStyle,
                                color = WarmPorcelain
                            )
                        }
                    }
                }
            }

            // Subtle top & bottom obsidian gradients for crisp readability
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(ObsidianNoir.copy(alpha = 0.82f), Color.Transparent)
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, ObsidianNoir.copy(alpha = 0.94f))
                        )
                    )
            )

            // Center Buffering or Play/Pause Indicator
            if (exoPlayer != null) {
                if (isBuffering) {
                    CircularProgressIndicator(
                        color = RoseBlush,
                        strokeWidth = 3.dp,
                        modifier = Modifier
                            .size(44.dp)
                            .align(Alignment.Center)
                    )
                } else {
                    AnimatedVisibility(
                        visible = !isPlaying,
                        enter = fadeIn() + scaleIn(initialScale = 0.85f),
                        exit = fadeOut() + scaleOut(targetScale = 0.85f),
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(CircleShape)
                                .background(SmokedMaroon.copy(alpha = 0.78f))
                                .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Resume preview",
                                tint = WarmPorcelain,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                    }
                }
            }

            // Top Glass Header Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .align(Alignment.TopCenter),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(SmokedMaroon.copy(alpha = 0.72f))
                        .testTag("fullscreen_preview_close")
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close fullscreen preview", tint = WarmPorcelain)
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = selectedCandidate.platform.uppercase(),
                            style = MonoBadgeStyle,
                            color = RoseBlush,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(CrimsonContainer)
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                        Text(
                            text = "${selectedCandidate.qualityLabel} · ${selectedCandidate.formatLabel}",
                            style = MonoBadgeStyle,
                            color = ChampagneGold
                        )
                    }
                    Text(
                        text = selectedCandidate.title.ifBlank { "Captured Stream Preview" },
                        style = MaterialTheme.typography.titleSmall,
                        color = WarmPorcelain,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = { isMuted = !isMuted },
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(SmokedMaroon.copy(alpha = 0.72f))
                        .testTag("fullscreen_preview_mute")
                ) {
                    Icon(
                        imageVector = if (isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = if (isMuted) "Unmute video" else "Mute video",
                        tint = WarmPorcelain
                    )
                }
            }

            // Bottom TikTok/Reels-style Quality Picker + Download Deck
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (candidates.size > 1) {
                    Text(
                        text = "CHOOSE SIZE / FORMAT (${candidates.size} OPTIONS)",
                        style = MonoBadgeStyle,
                        color = RoseBlush
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    candidates.forEachIndexed { idx, option ->
                        val isSelected = option.url == selectedCandidate.url
                        val sizeText = if (option.estimatedBytes > 0L) {
                            " · ${formatPreviewSize(option.estimatedBytes)}"
                        } else {
                            ""
                        }
                        LiquidGlassCard(
                            cornerRadius = 50.dp,
                            elevated = isSelected,
                            accentTint = if (isSelected) LiquidCrimson else null,
                            onClick = { onSelectCandidate(option) },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("preview_quality_option_$idx")
                        ) {
                            Row(
                                modifier = Modifier
                                    .padding(horizontal = 14.dp)
                                    .align(Alignment.Center),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "${option.qualityLabel} ${option.formatLabel}$sizeText",
                                    style = MonoBadgeStyle,
                                    color = if (isSelected) WarmPorcelain else MutedMauve
                                )
                            }
                        }
                    }
                }

                LiquidGlassPrimaryButton(
                    onClick = { onDownloadSelected(selectedCandidate) },
                    enabled = !isPreparingDownload,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("fullscreen_download_button")
                ) {
                    if (isPreparingDownload) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = OnCrimson, strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Preparing ${selectedCandidate.qualityLabel} MP4 on Colab...",
                            style = MaterialTheme.typography.titleSmall,
                            color = OnCrimson,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Icon(Icons.Rounded.Download, contentDescription = null, tint = OnCrimson, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = buildString {
                                append("Download ")
                                append(selectedCandidate.qualityLabel)
                                if (selectedCandidate.estimatedBytes > 0L) {
                                    append(" (${formatPreviewSize(selectedCandidate.estimatedBytes)})")
                                }
                                append(" to Ghosteraser")
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = OnCrimson,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * Full-screen preview player for any downloaded clip inside Clip Vault.
 * Features tap-to-play/pause, smooth scrub slider, Gallery folder indicator,
 * Share button, and 1-tap open into the GhostEraser text-erasing editor.
 */
@OptIn(UnstableApi::class)
@Composable
fun LocalVideoPreviewDialog(
    task: DownloadTaskEntity,
    onOpenInEditor: (Long) -> Unit,
    onShareFile: (File) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val file = remember(task.localFilePath) { File(task.localFilePath) }
    var isPlaying by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(1L) }

    val exoPlayer = remember(task.localFilePath) {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            prepare()
            playWhenReady = true
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(exoPlayer) {
        while (true) {
            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            durationMs = exoPlayer.duration.coerceAtLeast(1L)
            delay(180L)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianNoir)
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShutterBackgroundColor(android.graphics.Color.parseColor("#070506"))
                        player = exoPlayer
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                    }
            )

            // Center Play/Pause overlay when paused
            AnimatedVisibility(
                visible = !isPlaying,
                enter = fadeIn() + scaleIn(initialScale = 0.85f),
                exit = fadeOut() + scaleOut(targetScale = 0.85f),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(SmokedMaroon.copy(alpha = 0.78f))
                        .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Play video",
                        tint = WarmPorcelain,
                        modifier = Modifier.size(38.dp)
                    )
                }
            }

            // Top Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .align(Alignment.TopCenter),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(SmokedMaroon.copy(alpha = 0.75f))
                        .testTag("vault_preview_close")
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close preview", tint = WarmPorcelain)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = WarmPorcelain,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${task.qualityLabel} · ${task.formatLabel}", style = MonoBadgeStyle, color = RoseBlush)
                        if (task.savedToGallery) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = SoftEmerald, modifier = Modifier.size(13.dp))
                            Text("Gallery/Ghosteraser", style = MonoBadgeStyle, color = SoftEmerald)
                        }
                    }
                }
                IconButton(
                    onClick = { onShareFile(file) },
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(SmokedMaroon.copy(alpha = 0.75f))
                        .testTag("vault_preview_share")
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = "Share downloaded video", tint = WarmPorcelain)
                }
            }

            // Bottom Scrub + Actions
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(listOf(Color.Transparent, ObsidianNoir.copy(alpha = 0.94f)))
                    )
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() },
                        modifier = Modifier.testTag("vault_preview_play_pause")
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "Toggle playback",
                            tint = WarmPorcelain
                        )
                    }
                    Slider(
                        value = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f),
                        onValueChange = { frac ->
                            val target = (frac * durationMs).toLong()
                            positionMs = target
                            exoPlayer.seekTo(target)
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = RoseBlush,
                            activeTrackColor = LiquidCrimson,
                            inactiveTrackColor = SmokedMaroon
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${formatDurationShort(positionMs)} / ${formatDurationShort(durationMs)}",
                        style = MonoBadgeStyle,
                        color = WarmPorcelain
                    )
                }

                task.projectId?.let { pid ->
                    LiquidGlassPrimaryButton(
                        onClick = {
                            onDismiss()
                            onOpenInEditor(pid)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vault_preview_erase_button")
                    ) {
                        Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, tint = OnCrimson, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Erase Text in Studio", color = OnCrimson, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

private fun formatPreviewSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    return "%.1f MB".format(mb)
}

private fun formatDurationShort(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return "%02d:%02d".format(mins, secs)
}
