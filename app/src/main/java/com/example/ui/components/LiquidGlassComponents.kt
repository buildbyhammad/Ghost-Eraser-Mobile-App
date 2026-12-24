package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.DeepMaroonVoid
import com.example.ui.theme.DeepRuby
import com.example.ui.theme.LiquidCrimson
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.MutedMauve
import com.example.ui.theme.ObsidianNoir
import com.example.ui.theme.OnCrimson
import com.example.ui.theme.RoseBlush
import com.example.ui.theme.SmokedMaroon
import com.example.ui.theme.VelvetOxblood
import com.example.ui.theme.WarmPorcelain

/**
 * Full-bleed obsidian dark maroon atmospheric backdrop with soft volumetric ruby-burgundy light blooms.
 */
@Composable
fun ObsidianMaroonBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianNoir)
            .drawBehind {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF4A1026).copy(alpha = 0.42f),
                            Color(0xFF220913).copy(alpha = 0.22f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.85f, size.height * 0.08f),
                        radius = size.maxDimension * 0.65f
                    )
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF3B0D1E).copy(alpha = 0.34f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.12f, size.height * 0.78f),
                        radius = size.maxDimension * 0.58f
                    )
                )
            },
        content = content
    )
}

/**
 * Apple-inspired Liquid Glass card/panel with translucent dark maroon body,
 * diagonal specular white/rose rim border, and spring tactile scale on press.
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    elevated: Boolean = false,
    accentTint: Color? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable BoxScope.() -> Unit
) {
    val shape: Shape = RoundedCornerShape(cornerRadius)
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && onClick != null && enabled) 0.972f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 480f),
        label = "glassScale"
    )

    val topFill = when {
        accentTint != null -> accentTint.copy(alpha = 0.20f)
        elevated -> VelvetOxblood.copy(alpha = 0.78f)
        else -> SmokedMaroon.copy(alpha = 0.76f)
    }
    val bottomFill = if (elevated) DeepMaroonVoid.copy(alpha = 0.90f) else ObsidianNoir.copy(alpha = 0.86f)

    val specularRim = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = if (elevated) 0.24f else 0.18f),
            (accentTint ?: RoseBlush).copy(alpha = 0.18f),
            Color.White.copy(alpha = 0.04f)
        )
    )

    val clickModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = ripple(color = RoseBlush.copy(alpha = 0.25f)),
            enabled = enabled,
            onClick = onClick
        )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(Brush.verticalGradient(listOf(topFill, bottomFill)))
            .border(width = 1.dp, brush = specularRim, shape = shape)
            .then(clickModifier)
            .padding(contentPadding),
        content = content
    )
}

/**
 * Luminous Liquid Crimson-Rose primary CTA capsule button with Apple spring press feel.
 */
@Composable
fun LiquidGlassPrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 52.dp,
    content: @Composable RowScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.965f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 480f),
        label = "primaryBtnScale"
    )

    val bgBrush = if (enabled) {
        Brush.linearGradient(listOf(LiquidCrimson, DeepRuby))
    } else {
        Brush.linearGradient(listOf(VelvetOxblood, SmokedMaroon))
    }

    val rimBrush = Brush.linearGradient(
        listOf(
            Color.White.copy(alpha = if (enabled) 0.34f else 0.08f),
            RoseBlush.copy(alpha = if (enabled) 0.22f else 0.04f),
            Color.Transparent
        )
    )

    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .height(height)
            .clip(CircleShape)
            .background(bgBrush)
            .border(1.dp, rimBrush, CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = Color.White.copy(alpha = 0.28f)),
                enabled = enabled,
                onClick = onClick
            )
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

data class GlassNavDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val badgeCount: Int = 0
)

/**
 * Floating Apple-style Liquid Glass capsule bottom navigation dock.
 */
@Composable
fun LiquidGlassFloatingNavBar(
    destinations: List<GlassNavDestination>,
    currentRoute: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            color = SmokedMaroon.copy(alpha = 0.88f),
            border = BorderStroke(
                width = 1.dp,
                brush = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 0.24f),
                        RoseBlush.copy(alpha = 0.16f),
                        Color.White.copy(alpha = 0.05f)
                    )
                )
            ),
            shadowElevation = 18.dp,
            modifier = Modifier.widthIn(max = 420.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                destinations.forEach { dest ->
                    val selected = dest.route == currentRoute
                    val pillColor by animateColorAsState(
                        targetValue = if (selected) LiquidCrimson.copy(alpha = 0.26f) else Color.Transparent,
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        label = "navPillColor"
                    )
                    val contentColor by animateColorAsState(
                        targetValue = if (selected) WarmPorcelain else MutedMauve,
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        label = "navContentColor"
                    )

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(pillColor)
                            .then(
                                if (selected) {
                                    Modifier.border(
                                        1.dp,
                                        Brush.linearGradient(
                                            listOf(
                                                RoseBlush.copy(alpha = 0.45f),
                                                LiquidCrimson.copy(alpha = 0.20f)
                                            )
                                        ),
                                        CircleShape
                                    )
                                } else {
                                    Modifier
                                }
                            )
                            .clickable { onSelect(dest.route) }
                            .testTag("nav_tab_${dest.route}"),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = dest.icon,
                            contentDescription = dest.label,
                            tint = if (selected) RoseBlush else contentColor,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = dest.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = contentColor,
                            modifier = Modifier.padding(start = 6.dp)
                        )
                        if (dest.badgeCount > 0) {
                            Box(
                                modifier = Modifier
                                    .padding(start = 5.dp)
                                    .clip(CircleShape)
                                    .background(LiquidCrimson)
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = dest.badgeCount.toString(),
                                    style = MonoBadgeStyle,
                                    color = OnCrimson
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
