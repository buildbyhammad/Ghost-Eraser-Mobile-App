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
     * so magnetic snapping always feels ~10dp crisp regardless of zoom level.
     */
    fun computeThresholdMs(durationMs: Long, trackWidthPx: Float, snapRadiusPx: Float = 26f): Long {
        if (trackWidthPx <= 1f || durationMs <= 0L) return 120L
        return ((snapRadiusPx / trackWidthPx) * durationMs).toLong().coerceIn(60L, 450L)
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
