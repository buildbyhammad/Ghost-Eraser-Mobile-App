package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.LiquidCrimson
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.ObsidianNoir
import com.example.ui.theme.RoseBlush
import com.example.ui.theme.SmokedMaroon
import com.example.ui.theme.WarmPorcelain
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Luminous animated video-frame perimeter progress outline, scanning light veil,
 * and drifting energy particles shown while Colab T4 detects text or cleans the clip.
 */
@Composable
fun VideoProcessingAuraOverlay(
    progress: Float,
    stageText: String,
    cornerRadius: Dp = 22.dp,
    modifier: Modifier = Modifier
) {
    val smoothProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0.03f, 1f),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 220f),
        label = "videoAuraProgress"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "processingAura")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "auraPhase"
    )
    val sweepY by infiniteTransition.animateFloat(
        initialValue = -0.15f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2100, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "scanSweepY"
    )

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 4f || h <= 4f) return@Canvas

            val rPx = cornerRadius.toPx().coerceAtMost(minOf(w, h) / 4f)
            val strokePx = 3.2.dp.toPx()
            val inset = strokePx / 2f

            // 1. Subtle dark obsidian glass tint over video
            drawRoundRect(
                color = ObsidianNoir.copy(alpha = 0.28f),
                cornerRadius = CornerRadius(rPx, rPx)
            )

            // 2. Smooth vertical luminous scanning ribbon
            val bandHeight = h * 0.24f
            val bandTop = sweepY * h - bandHeight / 2f
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        LiquidCrimson.copy(alpha = 0.14f),
                        RoseBlush.copy(alpha = 0.22f),
                        ChampagneGold.copy(alpha = 0.12f),
                        Color.Transparent
                    ),
                    startY = bandTop,
                    endY = bandTop + bandHeight
                )
            )

            // 3. Drifting soft luminous micro-particles
            val particleCount = 22
            for (i in 0 until particleCount) {
                val seed = i * 1.6180339f
                val xFrac = ((sin(seed * 7.3f + phase * 2f * PI.toFloat()) * 0.42f) + 0.5f).coerceIn(0.05f, 0.95f)
                val yFrac = (1f - ((phase + (i.toFloat() / particleCount)) % 1f))
                val alphaPulse = sin(yFrac * PI.toFloat()).coerceIn(0f, 1f)
                val radius = (1.6.dp.toPx() + (i % 4) * 0.9.dp.toPx())
                val color = when (i % 3) {
                    0 -> RoseBlush
                    1 -> ChampagneGold
                    else -> LiquidCrimson
                }
                val cx = xFrac * w
                val cy = yFrac * h
                // Outer soft halo
                drawCircle(
                    color = color.copy(alpha = 0.22f * alphaPulse),
                    radius = radius * 2.8f,
                    center = Offset(cx, cy)
                )
                // Crisp luminous core
                drawCircle(
                    color = WarmPorcelain.copy(alpha = 0.78f * alphaPulse),
                    radius = radius,
                    center = Offset(cx, cy)
                )
            }

            // 4. Video perimeter track & animated gradient progress outline
            val borderPath = Path().apply {
                addRoundRect(
                    RoundRect(
                        rect = Rect(inset, inset, w - inset, h - inset),
                        cornerRadius = CornerRadius(rPx, rPx)
                    )
                )
            }

            // Subtle base track
            drawPath(
                path = borderPath,
                color = Color.White.copy(alpha = 0.12f),
                style = Stroke(width = strokePx)
            )

            val measure = PathMeasure()
            measure.setPath(borderPath, false)
            val totalLen = measure.length
            val activePath = Path()
            measure.getSegment(0f, totalLen * smoothProgress, activePath, true)

            val angle = phase * 2f * PI.toFloat()
            val gradStart = Offset(w * (0.5f + 0.5f * cos(angle)), h * (0.5f + 0.5f * sin(angle)))
            val gradEnd = Offset(w - gradStart.x, h - gradStart.y)
            val auroraBrush = Brush.linearGradient(
                colors = listOf(LiquidCrimson, RoseBlush, ChampagneGold, LiquidCrimson),
                start = gradStart,
                end = gradEnd
            )

            // Outer glowing halo stroke
            drawPath(
                path = activePath,
                brush = auroraBrush,
                alpha = 0.34f,
                style = Stroke(width = strokePx * 3.1f, cap = StrokeCap.Round)
            )
            // Razor-crisp luminous progress outline
            drawPath(
                path = activePath,
                brush = auroraBrush,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )

            // Glowing leading spark at the tip of the progress outline
            val tipPos = measure.getPosition(totalLen * smoothProgress)
            if (tipPos != Offset.Unspecified) {
                drawCircle(
                    color = ChampagneGold.copy(alpha = 0.45f),
                    radius = 9.dp.toPx(),
                    center = tipPos
                )
                drawCircle(
                    color = WarmPorcelain,
                    radius = 3.2.dp.toPx(),
                    center = tipPos
                )
            }
        }

        // Minimal Floating Progress Capsule inside the video frame
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 14.dp, vertical = 14.dp)
                .clip(CircleShape)
                .background(SmokedMaroon.copy(alpha = 0.86f))
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(listOf(RoseBlush.copy(alpha = 0.55f), ChampagneGold.copy(alpha = 0.45f))),
                    shape = CircleShape
                )
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                color = RoseBlush,
                strokeWidth = 2.dp
            )
            Text(
                text = stageText.ifBlank { "Processing..." },
                style = MonoBadgeStyle,
                color = WarmPorcelain,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Text(
                text = "${(smoothProgress * 100).toInt()}%",
                style = MonoBadgeStyle,
                color = ChampagneGold
            )
        }
    }
}
