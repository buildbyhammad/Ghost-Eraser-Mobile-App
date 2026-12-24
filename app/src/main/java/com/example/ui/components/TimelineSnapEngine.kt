package com.example.ui.components

import kotlin.math.abs

data class SnapResult(
    val snappedMs: Long,
    val guideMs: Long? = null
)

data class RangeSnapResult(
    val startMs: Long,
    val endMs: Long,
    val guideMs: Long? = null
)

/**
 * Pure magnetic snapping engine for the CapCut-style multi-track timeline.
 * Snaps clip edges, video trim handles, and dragged text boxes to markers,
 * playhead, other layer boundaries, and timeline bounds when snapping is enabled.
 */
object TimelineSnapEngine {

    /**
     * Snap a single timestamp (e.g., trim handle or playhead) against candidate targets.
     */
    fun snapPoint(
        rawMs: Long,
        targets: Collection<Long>,
        thresholdMs: Long,
        minMs: Long,
        maxMs: Long,
        isSnapEnabled: Boolean
    ): SnapResult {
        val clamped = rawMs.coerceIn(minMs, maxMs.coerceAtLeast(minMs))
        if (!isSnapEnabled || thresholdMs <= 0L || targets.isEmpty()) {
            return SnapResult(snappedMs = clamped, guideMs = null)
        }

        var bestTarget: Long? = null
        var bestDist = Long.MAX_VALUE
        for (target in targets) {
            if (target < minMs || target > maxMs) continue
            val dist = abs(target - clamped)
            if (dist <= thresholdMs && dist < bestDist) {
                bestDist = dist
                bestTarget = target
            }
        }
        return if (bestTarget != null) {
            SnapResult(snappedMs = bestTarget, guideMs = bestTarget)
        } else {
            SnapResult(snappedMs = clamped, guideMs = null)
        }
    }

    /**
     * Snap a fixed-length clip range [rawStartMs, rawStartMs + spanMs] while dragging.
     * Checks both the leading edge (start) and trailing edge (end) and picks the closest snap target.
     */
    fun snapRange(
        rawStartMs: Long,
        spanMs: Long,
        targets: Collection<Long>,
        thresholdMs: Long,
        durationMs: Long,
        isSnapEnabled: Boolean
    ): RangeSnapResult {
        val safeDuration = durationMs.coerceAtLeast(1L)
        val safeSpan = spanMs.coerceIn(1L, safeDuration)
        val maxStart = (safeDuration - safeSpan).coerceAtLeast(0L)
        val clampedStart = rawStartMs.coerceIn(0L, maxStart)
        val clampedEnd = clampedStart + safeSpan

        if (!isSnapEnabled || thresholdMs <= 0L || targets.isEmpty()) {
            return RangeSnapResult(clampedStart, clampedEnd, guideMs = null)
        }

        var bestDelta = 0L
        var bestDist = Long.MAX_VALUE
        var bestGuide: Long? = null

        for (target in targets) {
            // Check leading edge
            val startDist = abs(target - clampedStart)
            if (startDist <= thresholdMs && startDist < bestDist && target in 0L..maxStart) {
                bestDist = startDist
                bestDelta = target - clampedStart
                bestGuide = target
            }
            // Check trailing edge
            val endDist = abs(target - clampedEnd)
            val candidateStart = target - safeSpan
            if (endDist <= thresholdMs && endDist < bestDist && candidateStart in 0L..maxStart) {
                bestDist = endDist
                bestDelta = candidateStart - clampedStart
                bestGuide = target
            }
        }

        val finalStart = (clampedStart + bestDelta).coerceIn(0L, maxStart)
        return RangeSnapResult(
            startMs = finalStart,
            endMs = finalStart + safeSpan,
            guideMs = bestGuide
        )
    }

    /**
     * Compute adaptive snap threshold in milliseconds based on current zoom pixels-per-second
     * so magnetic snapping always feels ~10dp crisp regardless of zoom level (down to 1-frame precision).
     */
    fun computeThresholdMs(durationMs: Long, trackWidthPx: Float, snapRadiusPx: Float = 26f): Long {
        if (trackWidthPx <= 1f || durationMs <= 0L) return 120L
        return ((snapRadiusPx / trackWidthPx) * durationMs).toLong().coerceIn(24L, 450L)
    }

    /**
     * Find an existing marker near a timestamp (used for toggling/deleting marker at playhead).
     */
    fun findNearestMarker(positionMs: Long, markers: List<Long>, toleranceMs: Long = 220L): Long? {
        return markers
            .filter { abs(it - positionMs) <= toleranceMs }
            .minByOrNull { abs(it - positionMs) }
    }
}

/**
 * CapCut / NLE-grade horizontal time-scale engine.
 * Keeps video duration strictly constant while expanding horizontal dpPerSecond
 * from "Fit full video" all the way up to 360 dp/sec (12dp per 30fps frame).
 */
object TimelineTimeScale {
    const val MAX_DP_PER_SEC = 360f
    const val FRAME_MS_30FPS = 33L

    fun minDpPerSec(viewportWidthDp: Float, durationMs: Long): Float {
        val safeSec = (durationMs / 1000f).coerceAtLeast(1f)
        val fitDpPerSec = (viewportWidthDp - 12f).coerceAtLeast(120f) / safeSec
        return fitDpPerSec.coerceIn(6f, MAX_DP_PER_SEC)
    }

    fun trackWidthDp(durationMs: Long, dpPerSec: Float, minWidthDp: Float = 140f): Float {
        val safeSec = (durationMs / 1000f).coerceAtLeast(1f)
        return (safeSec * dpPerSec).coerceAtLeast(minWidthDp)
    }

    fun computeMajorStepSec(pxPerSec: Float): Float {
        return when {
            pxPerSec >= 680f -> 0.1f
            pxPerSec >= 360f -> 0.2f
            pxPerSec >= 180f -> 0.5f
            pxPerSec >= 92f -> 1f
            pxPerSec >= 46f -> 2f
            pxPerSec >= 20f -> 5f
            pxPerSec >= 10f -> 10f
            pxPerSec >= 5f -> 15f
            else -> 30f
        }
    }

    fun minorSubdivisions(majorStepSec: Float): Int {
        return when {
            majorStepSec <= 0.11f -> 3   // 30fps frame ticks (~33ms each!)
            majorStepSec <= 0.21f -> 6   // 30fps frame ticks
            majorStepSec <= 0.51f -> 5   // 0.1s ticks
            else -> 4
        }
    }

    fun formatRulerLabel(sec: Float, majorStepSec: Float): String {
        val wholeSec = sec.toInt()
        val mins = wholeSec / 60
        val remSec = wholeSec % 60
        return when {
            majorStepSec < 1f -> {
                val tenths = (((sec - wholeSec) * 10f) + 0.05f).toInt().coerceIn(0, 9)
                if (mins > 0) "%d:%02d.%d".format(mins, remSec, tenths)
                else if (tenths == 0) "${wholeSec}s"
                else "${wholeSec}.${tenths}s"
            }
            mins > 0 -> "%d:%02d".format(mins, remSec)
            else -> "${wholeSec}s"
        }
    }

    /**
     * Keeps the playhead anchored at its exact screen X pixel when pinching to zoom,
     * so expanding into frames feels silky and never jumps away from the current frame.
     */
    fun anchoredScrollForZoom(
        playheadMs: Long,
        durationMs: Long,
        leadPadPx: Float,
        oldTrackPx: Float,
        newTrackPx: Float,
        currentScrollPx: Float,
        viewportWidthPx: Float,
        trailPadPx: Float
    ): Int {
        val frac = (playheadMs.toFloat() / durationMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
        val oldNeedleScreenX = (leadPadPx + frac * oldTrackPx) - currentScrollPx
        val anchorScreenX = if (oldNeedleScreenX in 16f..(viewportWidthPx - 16f)) {
            oldNeedleScreenX
        } else {
            viewportWidthPx * 0.42f
        }
        val newNeedleContentX = leadPadPx + frac * newTrackPx
        val maxScroll = (leadPadPx + newTrackPx + trailPadPx - viewportWidthPx).coerceAtLeast(0f)
        return (newNeedleContentX - anchorScreenX).coerceIn(0f, maxScroll).toInt()
    }
}

