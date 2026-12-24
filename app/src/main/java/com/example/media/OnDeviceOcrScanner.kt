package com.example.media

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.example.data.local.TextMaskRegionEntity
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class OnDeviceOcrScanner {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private data class MutableTrack(
        var label: String,
        var left: Float,
        var top: Float,
        var right: Float,
        var bottom: Float,
        var startMs: Long,
        var endMs: Long,
        var lastSeenMs: Long
    )

    suspend fun scanVideoForTextMasks(
        projectId: Long,
        videoPath: String,
        durationMs: Long,
        onProgress: (Float, String) -> Unit
    ): List<TextMaskRegionEntity> = withContext(Dispatchers.Default) {
        val safeDuration = durationMs.coerceAtLeast(1000L)
        val sampleCount = ((safeDuration / 750L).toInt() + 1).coerceIn(4, 16)
        val stepMs = safeDuration / sampleCount

        val retriever = MediaMetadataRetriever()
        val tracks = mutableListOf<MutableTrack>()

        try {
            retriever.setDataSource(videoPath)
            for (i in 0 until sampleCount) {
                val sampleTimeMs = (i * stepMs + stepMs / 3).coerceIn(0L, safeDuration - 50L)
                onProgress(
                    (i.toFloat() / sampleCount.toFloat()).coerceIn(0.05f, 0.95f),
                    "Scanning frame ${i + 1} of $sampleCount..."
                )

                val frame = retriever.getFrameAtTime(
                    sampleTimeMs * 1000L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                ) ?: continue

                try {
                    val result = recognizeBitmap(frame)
                    val w = frame.width.coerceAtLeast(1).toFloat()
                    val h = frame.height.coerceAtLeast(1).toFloat()

                    for (block in result.textBlocks) {
                        val lines = if (block.lines.isNotEmpty()) block.lines else emptyList()
                        if (lines.isEmpty()) {
                            val box = block.boundingBox ?: continue
                            mergeBoxIntoTracks(
                                tracks = tracks,
                                label = block.text.trim(),
                                left = (box.left / w - 0.02f).coerceIn(0f, 1f),
                                top = (box.top / h - 0.015f).coerceIn(0f, 1f),
                                right = (box.right / w + 0.02f).coerceIn(0f, 1f),
                                bottom = (box.bottom / h + 0.015f).coerceIn(0f, 1f),
                                timeMs = sampleTimeMs,
                                stepMs = stepMs,
                                durationMs = safeDuration
                            )
                        } else {
                            for (line in lines) {
                                val box = line.boundingBox ?: continue
                                mergeBoxIntoTracks(
                                    tracks = tracks,
                                    label = line.text.trim(),
                                    left = (box.left / w - 0.02f).coerceIn(0f, 1f),
                                    top = (box.top / h - 0.015f).coerceIn(0f, 1f),
                                    right = (box.right / w + 0.02f).coerceIn(0f, 1f),
                                    bottom = (box.bottom / h + 0.015f).coerceIn(0f, 1f),
                                    timeMs = sampleTimeMs,
                                    stepMs = stepMs,
                                    durationMs = safeDuration
                                )
                            }
                        }
                    }
                } finally {
                    frame.recycle()
                }
            }
        } finally {
            runCatching { retriever.release() }
        }

        onProgress(1f, "Finalizing ${tracks.size} text tracks...")
        tracks.mapIndexed { index, t ->
            val cleanLabel = t.label.replace("\n", " ").take(26).ifBlank { "Text ${index + 1}" }
            TextMaskRegionEntity(
                projectId = projectId,
                label = cleanLabel,
                left = t.left,
                top = t.top,
                right = t.right,
                bottom = t.bottom,
                startMs = t.startMs,
                endMs = t.endMs,
                isEnabled = true,
                isAutoDetected = true
            )
        }
    }

    private fun mergeBoxIntoTracks(
        tracks: MutableList<MutableTrack>,
        label: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        timeMs: Long,
        stepMs: Long,
        durationMs: Long
    ) {
        if (right - left < 0.02f || bottom - top < 0.012f) return

        val halfStep = (stepMs * 0.65f).toLong().coerceAtLeast(350L)
        val candStart = (timeMs - halfStep).coerceAtLeast(0L)
        val candEnd = (timeMs + halfStep).coerceAtMost(durationMs)

        val existing = tracks.firstOrNull { track ->
            val timeClose = (timeMs - track.lastSeenMs) <= (stepMs * 2L + 400L)
            val overlap = computeIoU(track.left, track.top, track.right, track.bottom, left, top, right, bottom)
            val sameVerticalBand = abs(((track.top + track.bottom) * 0.5f) - ((top + bottom) * 0.5f)) < 0.055f &&
                abs(((track.left + track.right) * 0.5f) - ((left + right) * 0.5f)) < 0.14f
            timeClose && (overlap > 0.25f || sameVerticalBand)
        }

        if (existing != null) {
            existing.left = min(existing.left, left)
            existing.top = min(existing.top, top)
            existing.right = max(existing.right, right)
            existing.bottom = max(existing.bottom, bottom)
            existing.endMs = max(existing.endMs, candEnd)
            existing.lastSeenMs = timeMs
            if (label.length > existing.label.length) {
                existing.label = label
            }
        } else {
            tracks.add(
                MutableTrack(
                    label = label,
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    startMs = candStart,
                    endMs = candEnd,
                    lastSeenMs = timeMs
                )
            )
        }
    }

    private fun computeIoU(
        l1: Float, t1: Float, r1: Float, b1: Float,
        l2: Float, t2: Float, r2: Float, b2: Float
    ): Float {
        val interL = max(l1, l2)
        val interT = max(t1, t2)
        val interR = min(r1, r2)
        val interB = min(b1, b2)
        val interArea = max(0f, interR - interL) * max(0f, interB - interT)
        if (interArea <= 0f) return 0f
        val area1 = max(0f, r1 - l1) * max(0f, b1 - t1)
        val area2 = max(0f, r2 - l2) * max(0f, b2 - t2)
        return interArea / max(area1 + area2 - interArea, 0.0001f)
    }

    private suspend fun recognizeBitmap(bitmap: Bitmap): Text = suspendCancellableCoroutine { cont ->
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result)
            }
            .addOnFailureListener { error ->
                if (cont.isActive) cont.resumeWithException(error)
            }
    }
}
