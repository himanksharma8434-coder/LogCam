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

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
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

fun Modifier.liquidBackdrop(backdrop: LiquidBackdrop): Modifier =
    onGloballyPositioned { backdrop.position = it.positionInRoot() }
        .drawWithContent {
            backdrop.layer.record { this@drawWithContent.drawContent() }
            drawLayer(backdrop.layer)
        }

private const val LENS_SHADER = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float bezel;
uniform float bend;

half4 main(float2 p) {
    float2 c = p - size * 0.5;
    float2 q = abs(c) - (size * 0.5 - radius);
    float2 o = max(q, 0.0);
    float len = length(o);
    float dist = radius - len - min(max(q.x, q.y), 0.0);
    float2 n = len > 0.0 ? o / len : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
    n *= sign(c);
    float t = clamp(1.0 - dist / bezel, 0.0, 1.0);
    half4 col = content.eval(p - n * t * t * bend);
    half luma = dot(col.rgb, half3(0.2126, 0.7152, 0.0722));
    col.rgb = clamp(mix(half3(luma), col.rgb, half(1.7)), half3(0.0), half3(col.a));
    return col;
}
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun lensEffect(
    width: Float,
    height: Float,
    density: Float
): androidx.compose.ui.graphics.RenderEffect {
    val shader = RuntimeShader(LENS_SHADER).apply {
        setFloatUniform("size", width, height)
        setFloatUniform("radius", height / 2f)
        setFloatUniform("bezel", 22f * density)
        setFloatUniform("bend", 24f * density)
    }
    val blur = AndroidRenderEffect.createBlurEffect(
        1.8f * density, 1.8f * density, Shader.TileMode.CLAMP
    )
    val lens = AndroidRenderEffect.createRuntimeShaderEffect(shader, "content")
    return AndroidRenderEffect.createChainEffect(lens, blur).asComposeRenderEffect()
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun panelLensEffect(
    width: Float,
    height: Float,
    cornerRadiusPx: Float,
    density: Float,
): androidx.compose.ui.graphics.RenderEffect {
    val safeRadius = cornerRadiusPx.coerceIn(1f, min(width, height) / 2f)
    val shader = RuntimeShader(LENS_SHADER).apply {
        setFloatUniform("size", width, height)
        setFloatUniform("radius", safeRadius)
        setFloatUniform("bezel", 18f * density)
        setFloatUniform("bend", 16f * density)
    }
    val blur = AndroidRenderEffect.createBlurEffect(
        2.6f * density, 2.6f * density, Shader.TileMode.CLAMP,
    )
    val lens = AndroidRenderEffect.createRuntimeShaderEffect(shader, "content")
    return AndroidRenderEffect.createChainEffect(lens, blur).asComposeRenderEffect()
}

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
    val lens = rememberGraphicsLayer()
    var position by remember { mutableStateOf(Offset.Zero) }
    val shape = RoundedCornerShape(cornerRadiusDp.dp)

    this
        .onGloballyPositioned { position = it.positionInRoot() }
        .shadow(12.dp, shape, clip = false)
        .clip(shape)
        .drawWithCache {
            val radiusPx = cornerRadiusDp.dp.toPx().coerceAtMost(min(size.width, size.height) / 2f)
            lens.renderEffect = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                    panelLensEffect(size.width, size.height, radiusPx, density)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                    BlurEffect(10.dp.toPx(), 10.dp.toPx(), TileMode.Clamp)
                else -> null
            }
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

            onDrawWithContent {
                lens.record {
                    val shift = backdrop.position - position
                    translate(shift.x, shift.y) { drawLayer(backdrop.layer) }
                }
                drawLayer(lens)

                drawRect(Color(0xFF0A0C11).copy(alpha = darkScrimAlpha))
                drawRect(sheen)

                drawRoundRect(
                    color = Color.White.copy(alpha = 0.025f),
                    cornerRadius = CornerRadius(radiusPx),
                    style = Stroke(width = 10.dp.toPx()),
                )

                val stroke = rimStrokeDp.dp.toPx()
                drawRoundRect(
                    brush = rim,
                    topLeft = Offset(stroke / 2f, stroke / 2f),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius((radiusPx - stroke / 2f).coerceAtLeast(1f)),
                    style = Stroke(stroke),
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
    val lens = rememberGraphicsLayer()
    var position by remember { mutableStateOf(Offset.Zero) }

    val scale by animateFloatAsState(
        targetValue = if (pressed) 1.14f else 1f,
        animationSpec = spring(dampingRatio = 0.39f, stiffness = 420f),
        label = "scale"
    )
    val glow by animateFloatAsState(if (pressed) 1f else 0f, tween(350), label = "glow")
    val elevation by animateDpAsState(if (pressed) 22.dp else 10.dp, tween(250), label = "elevation")

    this
        .onGloballyPositioned { position = it.positionInRoot() }
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .shadow(elevation, shape, clip = false)
        .clip(shape)
        .drawWithCache {
            lens.renderEffect = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                    lensEffect(size.width, size.height, density)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                    BlurEffect(8.dp.toPx(), 8.dp.toPx(), TileMode.Clamp)
                else -> null
            }
            val rimColorTop = accentTint?.copy(alpha = 0.95f) ?: Color.White.copy(alpha = 0.95f)
            val rimColorBottom = accentTint?.copy(alpha = 0.85f) ?: Color.White.copy(alpha = 0.80f)
            val rim = Brush.linearGradient(
                0f to rimColorTop,
                0.30f to Color.White.copy(alpha = 0.12f),
                0.68f to Color.White.copy(alpha = 0.05f),
                1f to rimColorBottom,
                start = Offset.Zero,
                end = Offset(size.width, size.height)
            )

            onDrawWithContent {
                lens.record {
                    val shift = backdrop.position - position
                    translate(shift.x, shift.y) { drawLayer(backdrop.layer) }
                }
                drawLayer(lens)

                drawRect(Color.White.copy(alpha = if (pressed) 0.04f else 0.08f))
                if (accentTint != null) {
                    drawRect(accentTint.copy(alpha = 0.16f))
                }

                // inner light
                val inner = if (pressed) 0.05f else 0.03f
                for (i in 1..4) {
                    drawRoundRect(
                        color = Color.White.copy(alpha = inner),
                        cornerRadius = CornerRadius(size.height / 2f),
                        style = Stroke(width = (i * 7).dp.toPx())
                    )
                }

                // touch glow
                if (glow > 0f) {
                    val center =
                        if (touch == Offset.Unspecified) Offset(size.width / 2f, size.height / 2f)
                        else touch
                    drawRect(
                        Brush.radialGradient(
                            listOf(Color.White.copy(alpha = 0.5f), Color.Transparent),
                            center = center,
                            radius = 77.dp.toPx()
                        ),
                        alpha = glow
                    )
                }

                // specular rim
                val stroke = rimStrokeDp.dp.toPx()
                drawRoundRect(
                    brush = rim,
                    topLeft = Offset(stroke / 2f, stroke / 2f),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius((size.height - stroke) / 2f),
                    style = Stroke(stroke)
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
