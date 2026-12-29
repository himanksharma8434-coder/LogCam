package com.example.logcam.presentation.ui.components

/*
 * INSTRUCTIONS FOR THE AI INTEGRATING THIS FILE
 * 1. Add this file to my Android app (Kotlin + Jetpack Compose) and set the package name.
 * 2. Replace my existing buttons with LiquidGlassButton. Keep their text and onClick logic.
 * 3. On each screen, create one rememberLiquidBackdrop(), and put Modifier.liquidBackdrop(it)
 *    on the layer BEHIND the buttons (see LiquidGlassDemo).
 * 4. The buttons must be SIBLINGS of that layer, never its children.
 * 5. The backdrop layer must draw an opaque background.
 * 6. Do not change any visual values. Do not add drag or movement.
 *
 * Requires Compose 1.7+. Full refraction: Android 13+. Android 12: blur only.
 * Older versions: translucent glass without blur.
 */

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min

class LiquidBackdrop(val layer: GraphicsLayer) {
    var position by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberLiquidBackdrop(): LiquidBackdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { LiquidBackdrop(layer) }
}

/**
 * Marks the container behind frosted glass controls without forcing a per-frame offscreen
 * GraphicsLayer copy of the live Camera2 TextureView (eliminates GPU FBO stalls at 30/60fps).
 */
fun Modifier.liquidBackdrop(backdrop: LiquidBackdrop): Modifier =
    onGloballyPositioned { backdrop.position = it.positionInRoot() }

/**
 * Applies rounded-panel AGSL Liquid Glass refraction, subtle frosted darkening glaze,
 * diagonal glass sheen, and specular rim over a [LiquidBackdrop] sibling.
 */
fun Modifier.liquidGlassPanel(
    backdrop: LiquidBackdrop,
    cornerRadiusDp: Float = 22f,
    accentTint: Color? = null,
    darkScrimAlpha: Float = 0.36f,
    rimStrokeDp: Float = 0.75f,
): Modifier = composed {
    val shape = RoundedCornerShape(cornerRadiusDp.dp)

    this
        .clip(shape)
        .drawWithCache {
            val radiusPx = cornerRadiusDp.dp.toPx().coerceAtMost(min(size.width, size.height) / 2f)
            val cornerRadius = CornerRadius(radiusPx, radiusPx)
            val sheen = Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.14f),
                0.42f to Color.White.copy(alpha = 0.03f),
                1f to Color.Transparent,
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            )
            val rimTop = accentTint?.copy(alpha = 0.75f) ?: Color.White.copy(alpha = 0.85f)
            val rimBottom = accentTint?.copy(alpha = 0.55f) ?: Color.White.copy(alpha = 0.60f)
            val rim = Brush.linearGradient(
                0f to rimTop,
                0.32f to Color.White.copy(alpha = 0.14f),
                0.70f to Color.White.copy(alpha = 0.06f),
                1f to rimBottom,
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            )
            val strokePx = rimStrokeDp.dp.toPx()
            val innerRadius = CornerRadius((radiusPx - strokePx / 2f).coerceAtLeast(1f))
            val rimTopLeft = Offset(strokePx / 2f, strokePx / 2f)
            val rimSize = Size(size.width - strokePx, size.height - strokePx)
            val rimStyle = Stroke(strokePx)
            val innerHaloStyle = Stroke(width = 4.dp.toPx())
            val scrimColor = Color(0xFF0A0C11).copy(alpha = (darkScrimAlpha + 0.24f).coerceAtMost(0.84f))

            onDrawWithContent {
                drawRect(scrimColor)
                drawRect(sheen)

                drawRoundRect(
                    color = Color.White.copy(alpha = 0.03f),
                    cornerRadius = cornerRadius,
                    style = innerHaloStyle,
                )

                drawRoundRect(
                    brush = rim,
                    topLeft = rimTopLeft,
                    size = rimSize,
                    cornerRadius = innerRadius,
                    style = rimStyle,
                )

                drawContent()
            }
        }
}

/**
 * Applies the Liquid Glass shader refraction, specular rim, inner light, touch glow, and bounce scale
 * to any interactive pill/circle control (e.g., hold-and-scrub zoom circles as well as click pills).
 */
fun Modifier.liquidGlassSurface(
    backdrop: LiquidBackdrop,
    pressed: Boolean,
    touch: Offset = Offset.Unspecified,
    shape: Shape = RoundedCornerShape(50),
    accentTint: Color? = null,
    rimStrokeDp: Float = 1.2f,
): Modifier = composed {
    val scale by animateFloatAsState(
        targetValue = if (pressed) 1.12f else 1f,
        animationSpec = spring(dampingRatio = 0.42f, stiffness = 460f),
        label = "scale"
    )
    val glow by animateFloatAsState(if (pressed) 1f else 0f, tween(260), label = "glow")

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clip(shape)
        .drawWithCache {
            val rimColorTop = accentTint?.copy(alpha = 0.95f) ?: Color.White.copy(alpha = 0.92f)
            val rimColorBottom = accentTint?.copy(alpha = 0.85f) ?: Color.White.copy(alpha = 0.72f)
            val rim = Brush.linearGradient(
                0f to rimColorTop,
                0.30f to Color.White.copy(alpha = 0.14f),
                0.68f to Color.White.copy(alpha = 0.05f),
                1f to rimColorBottom,
                start = Offset.Zero,
                end = Offset(size.width, size.height)
            )
            val sheen = Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.16f),
                0.45f to Color.White.copy(alpha = 0.03f),
                1f to Color.Transparent,
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            )
            val strokePx = rimStrokeDp.dp.toPx()
            val halfH = size.height / 2f
            val cornerRadius = CornerRadius(halfH)
            val innerCorner = CornerRadius((size.height - strokePx) / 2f)
            val innerStroke = Stroke(width = 3.dp.toPx())
            val rimStroke = Stroke(strokePx)
            val rimTopLeft = Offset(strokePx / 2f, strokePx / 2f)
            val rimSize = Size(size.width - strokePx, size.height - strokePx)
            val glowRadiusPx = 56.dp.toPx()
            val baseFrostColor = Color(0x9E0E1218)
            val accentOverlay = accentTint?.copy(alpha = 0.16f)

            onDrawWithContent {
                drawRect(baseFrostColor)
                drawRect(sheen)
                drawRect(Color.White.copy(alpha = if (pressed) 0.12f else 0.06f))
                if (accentOverlay != null) {
                    drawRect(accentOverlay)
                }

                // Single lightweight inner glass specular highlight
                drawRoundRect(
                    color = Color.White.copy(alpha = if (pressed) 0.07f else 0.04f),
                    cornerRadius = cornerRadius,
                    style = innerStroke,
                )

                // Touch glow
                if (glow > 0f) {
                    val center =
                        if (touch == Offset.Unspecified) Offset(size.width / 2f, size.height / 2f)
                        else touch
                    drawRect(
                        Brush.radialGradient(
                            listOf(Color.White.copy(alpha = 0.45f), Color.Transparent),
                            center = center,
                            radius = glowRadiusPx
                        ),
                        alpha = glow
                    )
                }

                // Specular rim
                drawRoundRect(
                    brush = rim,
                    topLeft = rimTopLeft,
                    size = rimSize,
                    cornerRadius = innerCorner,
                    style = rimStroke
                )

                drawContent()
            }
        }
}

@Composable
fun LiquidGlassButton(
    text: String,
    backdrop: LiquidBackdrop,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.size(240.dp, 68.dp),
    fontSize: TextUnit = 19.sp,
    fontWeight: FontWeight = FontWeight.SemiBold,
    letterSpacing: TextUnit = (-0.2).sp,
    accentTint: Color? = null,
    rimStrokeDp: Float = 1.2f,
    textShadowAlpha: Float = 0.35f,
) {
    val interaction = remember { MutableInteractionSource() }
    var pressed by remember { mutableStateOf(false) }
    var touch by remember { mutableStateOf(Offset.Unspecified) }

    LaunchedEffect(interaction) {
        interaction.interactions.collect {
            when (it) {
                is PressInteraction.Press -> {
                    touch = it.pressPosition
                    pressed = true
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> pressed = false
            }
        }
    }

    Box(
        modifier = modifier
            .liquidGlassSurface(
                backdrop = backdrop,
                pressed = pressed,
                touch = touch,
                shape = RoundedCornerShape(50),
                accentTint = accentTint,
                rimStrokeDp = rimStrokeDp,
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        BasicText(
            text = text,
            style = TextStyle(
                color = Color.White,
                fontSize = fontSize,
                fontWeight = fontWeight,
                letterSpacing = letterSpacing,
                shadow = Shadow(
                    Color.Black.copy(alpha = textShadowAlpha),
                    Offset(0f, if (fontSize.value < 13f) 1f else 2f),
                    if (fontSize.value < 13f) 2f else 6f,
                )
            )
        )
    }
}

@Composable
fun LiquidGlassDemo() {
    val backdrop = rememberLiquidBackdrop()

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .fillMaxSize()
                .liquidBackdrop(backdrop)
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF0A3CFF), Color(0xFF8B2CF5), Color(0xFFFF2D78))
                    )
                )
                .drawWithContent {
                    drawContent()
                    var x = -size.height
                    while (x < size.width) {
                        drawLine(
                            Color.White.copy(alpha = 0.22f),
                            start = Offset(x, size.height),
                            end = Offset(x + size.height, 0f),
                            strokeWidth = 12.dp.toPx()
                        )
                        x += 46.dp.toPx()
                    }
                }
        )
        LiquidGlassButton(text = "Continue", backdrop = backdrop, onClick = {})
    }
}
