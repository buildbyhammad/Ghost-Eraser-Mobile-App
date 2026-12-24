package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.ObsidianNoir
import com.example.ui.theme.RoseBlush
import com.example.ui.theme.SmokedMaroon
import com.example.ui.theme.WarmPorcelain

/**
 * Ultra-minimal subtle up-and-down light veil across the entire video frame while
 * Colab T4 detects text or cleans the clip — zero perimeter bar, zero particles.
 */
@Composable
fun VideoProcessingAuraOverlay(
    progress: Float,
    stageText: String,
    cornerRadius: Dp = 20.dp,
    modifier: Modifier = Modifier
) {
    val smoothProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0.03f, 1f),
        animationSpec = spring(dampingRatio = 0.88f, stiffness = 200f),
        label = "videoProcessingProgress"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "minimalScanVeil")
    val sweepY by infiniteTransition.animateFloat(
        initialValue = 0.04f,
        targetValue = 0.96f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "subtleVerticalSweep"
    )

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 4f || h <= 4f) return@Canvas

            val rPx = cornerRadius.toPx().coerceAtMost(minOf(w, h) / 4f)

            // 1. Soft translucent obsidian tint across the entire video
            drawRoundRect(
                color = ObsidianNoir.copy(alpha = 0.18f),
                cornerRadius = CornerRadius(rPx, rPx)
            )

            // 2. Subtle full-width up-and-down silk light veil (minimal & calm)
            val centerY = sweepY * h
            val bandHeight = h * 0.44f
            val bandTop = centerY - bandHeight / 2f
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        RoseBlush.copy(alpha = 0.055f),
                        WarmPorcelain.copy(alpha = 0.105f),
                        RoseBlush.copy(alpha = 0.055f),
                        Color.Transparent
                    ),
                    startY = bandTop,
                    endY = bandTop + bandHeight
                )
            )

            // 3. Whisper-thin horizontal luminance crest fading softly at the left/right edges
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.Transparent,
                        WarmPorcelain.copy(alpha = 0.22f),
                        RoseBlush.copy(alpha = 0.24f),
                        WarmPorcelain.copy(alpha = 0.22f),
                        Color.Transparent
                    )
                ),
                start = Offset(0f, centerY),
                end = Offset(w, centerY),
                strokeWidth = 1.dp.toPx()
            )
        }

        // Minimal Floating Status Capsule inside the video frame
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 14.dp, vertical = 14.dp)
                .clip(CircleShape)
                .background(SmokedMaroon.copy(alpha = 0.80f))
                .border(
                    width = 0.8.dp,
                    color = Color.White.copy(alpha = 0.14f),
                    shape = CircleShape
                )
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(13.dp),
                color = RoseBlush,
                strokeWidth = 1.8.dp
            )
            Text(
                text = stageText.ifBlank { "Processing on Colab..." },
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
