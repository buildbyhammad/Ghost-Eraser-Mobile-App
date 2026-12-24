package com.example.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.ui.components.LiquidGlassCard
import com.example.ui.components.LiquidGlassPrimaryButton
import com.example.ui.components.LocalVideoPreviewDialog
import com.example.ui.theme.AlertCoral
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
import com.example.ui.theme.VelvetOxblood
import com.example.ui.theme.WarmPorcelain
import com.example.ui.viewmodel.HubViewModel
import java.io.File

@Composable
fun IdmQueueScreen(
    viewModel: HubViewModel,
    onOpenEditor: (Long) -> Unit,
    onGoToGrabber: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val hasCompleted = downloads.any { it.status == DownloadStatus.COMPLETED }
    var previewingTask by remember { mutableStateOf<DownloadTaskEntity?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
        ) {
            item(key = "vault_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Clip Vault", style = MaterialTheme.typography.headlineSmall, color = WarmPorcelain)
                    if (hasCompleted) {
                        TextButton(
                            onClick = viewModel::clearCompletedDownloads,
                            modifier = Modifier.testTag("queue_clear_done_button")
                        ) {
                            Text("Clear", color = RoseBlush)
                        }
                    }
                }
            }

            if (downloads.isEmpty()) {
                item(key = "vault_empty") {
                    LiquidGlassCard(
                        cornerRadius = 26.dp,
                        contentPadding = PaddingValues(26.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(CrimsonContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.CloudDownload, contentDescription = null, tint = RoseBlush, modifier = Modifier.size(26.dp))
                            }
                            Text(stringResource(R.string.queue_empty_title), style = MaterialTheme.typography.titleMedium, color = WarmPorcelain)
                            Text(stringResource(R.string.queue_empty_body), style = MaterialTheme.typography.bodySmall, color = MutedMauve)
                            Spacer(Modifier.height(6.dp))
                            LiquidGlassPrimaryButton(
                                onClick = onGoToGrabber,
                                modifier = Modifier.testTag("queue_open_grabber_button")
                            ) {
                                Text("Capture Video", color = OnCrimson, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            } else {
                items(downloads, key = { it.id }) { task ->
                    VaultDownloadCard(
                        task = task,
                        onPreview = { previewingTask = task },
                        onPause = { viewModel.pauseDownload(task.id) },
                        onResume = { viewModel.resumeDownload(task.id) },
                        onDelete = { viewModel.deleteDownload(task.id) },
                        onOpenEditor = { task.projectId?.let(onOpenEditor) }
                    )
                }
            }
        }
    }

    previewingTask?.let { task ->
        if (File(task.localFilePath).exists()) {
            LocalVideoPreviewDialog(
                task = task,
                onOpenInEditor = onOpenEditor,
                onShareFile = { file ->
                    val uri = viewModel.getShareUri(file)
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "video/mp4"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(share, "Share Clip"))
                },
                onDismiss = { previewingTask = null }
            )
        } else {
            previewingTask = null
        }
    }
}

@Composable
private fun VaultDownloadCard(
    task: DownloadTaskEntity,
    onPreview: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
    onOpenEditor: () -> Unit
) {
    val isDownloading = task.status == DownloadStatus.DOWNLOADING
    val isCompleted = task.status == DownloadStatus.COMPLETED
    val isFailed = task.status == DownloadStatus.FAILED

    val statusColor = when (task.status) {
        DownloadStatus.COMPLETED -> SoftEmerald
        DownloadStatus.DOWNLOADING -> RoseBlush
        DownloadStatus.FAILED -> AlertCoral
        else -> ChampagneGold
    }

    LiquidGlassCard(
        cornerRadius = 24.dp,
        elevated = isDownloading || isCompleted,
        accentTint = if (isDownloading) LiquidCrimson else null,
        contentPadding = PaddingValues(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("download_task_${task.id}")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Video Thumbnail Preview with Centered Liquid Glass Play Button (for completed downloads)
            if (isCompleted && File(task.localFilePath).exists()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(VelvetOxblood)
                        .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(18.dp))
                        .clickable(onClick = onPreview)
                        .testTag("vault_preview_thumb_${task.id}")
                ) {
                    val thumbFile = task.thumbnailPath?.let { File(it) }
                    if (thumbFile != null && thumbFile.exists()) {
                        AsyncImage(
                            model = thumbFile,
                            contentDescription = "Preview ${task.title}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.MovieCreation,
                            contentDescription = null,
                            tint = MutedMauve,
                            modifier = Modifier
                                .size(38.dp)
                                .align(Alignment.Center)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(ObsidianNoir.copy(alpha = 0.2f), ObsidianNoir.copy(alpha = 0.65f))
                                )
                            )
                    )

                    // Centered Frosted Liquid Glass Play Button
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .align(Alignment.Center)
                            .clip(CircleShape)
                            .background(SmokedMaroon.copy(alpha = 0.78f))
                            .border(
                                1.5.dp,
                                Brush.linearGradient(listOf(Color.White.copy(alpha = 0.45f), RoseBlush.copy(alpha = 0.45f))),
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Play video preview",
                            tint = WarmPorcelain,
                            modifier = Modifier.size(32.dp)
                        )
                    }

                    // Top badges on thumbnail
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "${task.qualityLabel} · ${task.formatLabel}",
                            style = MonoBadgeStyle,
                            color = WarmPorcelain,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(ObsidianNoir.copy(alpha = 0.74f))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                        if (task.savedToGallery) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(EmeraldContainer.copy(alpha = 0.92f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = SoftEmerald, modifier = Modifier.size(12.dp))
                                Text("Ghosteraser", style = MonoBadgeStyle, color = SoftEmerald)
                            }
                        }
                    }

                    Text(
                        text = formatBytes(task.totalBytes),
                        style = MonoBadgeStyle,
                        color = WarmPorcelain,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp)
                            .clip(CircleShape)
                            .background(ObsidianNoir.copy(alpha = 0.74f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = task.platform.uppercase(),
                            style = MonoBadgeStyle,
                            color = RoseBlush,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(CrimsonContainer)
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                        Text(
                            text = "${task.qualityLabel} · ${if (task.isHls) "HLS" else "${task.threadCount}T"}",
                            style = MonoBadgeStyle,
                            color = ChampagneGold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(ObsidianNoir)
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }

                    Text(
                        text = task.status,
                        style = MonoBadgeStyle,
                        color = statusColor,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(ObsidianNoir.copy(alpha = 0.7f))
                            .padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
            }

            Text(
                text = task.title,
                style = MaterialTheme.typography.titleMedium,
                color = WarmPorcelain,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (!isCompleted) {
                LinearProgressIndicator(
                    progress = { task.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                    color = LiquidCrimson,
                    trackColor = ObsidianNoir
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = buildString {
                            append(formatBytes(task.downloadedBytes))
                            if (task.totalBytes > 0L) {
                                append(" / ")
                                append(formatBytes(task.totalBytes))
                            }
                        },
                        style = MonoBadgeStyle,
                        color = MutedMauve
                    )
                    Text(
                        text = when {
                            isDownloading && task.speedBytesPerSec > 0L -> "${formatBytes(task.speedBytesPerSec)}/s"
                            isDownloading -> "Connecting..."
                            else -> "${(task.progressFraction * 100).toInt()}%"
                        },
                        style = MonoBadgeStyle,
                        color = statusColor
                    )
                }
            }

            if (isFailed && !task.errorMessage.isNullOrBlank()) {
                Text(
                    text = task.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = AlertCoral
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                if (isCompleted && task.projectId != null) {
                    LiquidGlassPrimaryButton(
                        onClick = onOpenEditor,
                        height = 48.dp,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("queue_erase_text_${task.id}")
                    ) {
                        Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, tint = OnCrimson, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Erase Text in Studio", color = OnCrimson, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.width(8.dp))
                } else if (isDownloading) {
                    IconButton(onClick = onPause, modifier = Modifier.testTag("queue_pause_${task.id}")) {
                        Icon(Icons.Rounded.Pause, contentDescription = "Pause download", tint = WarmPorcelain)
                    }
                } else {
                    IconButton(onClick = onResume, modifier = Modifier.testTag("queue_resume_${task.id}")) {
                        Icon(
                            imageVector = if (isFailed) Icons.Rounded.Refresh else Icons.Rounded.PlayArrow,
                            contentDescription = "Resume download",
                            tint = RoseBlush
                        )
                    }
                }

                IconButton(onClick = onDelete, modifier = Modifier.testTag("queue_delete_${task.id}")) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete download", tint = MutedMauve)
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    return "%.1f MB".format(mb)
}
