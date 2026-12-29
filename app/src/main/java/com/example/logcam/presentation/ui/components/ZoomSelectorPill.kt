package com.example.logcam.presentation.ui.components

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.logcam.data.camera.ZoomHelper
import com.example.logcam.data.camera.ZoomWheelTick
import com.example.logcam.presentation.ui.theme.LogCamColors
import com.example.logcam.presentation.viewmodel.ActiveControlDial
import com.example.logcam.presentation.viewmodel.CameraUiState
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs

private const val HOLD_TO_WHEEL_MS = 240L
private const val ZOOM_WHEEL_AUTO_HIDE_MS = 4_000L

@Composable
fun ZoomSelectorPill(
    uiState: CameraUiState,
    backdrop: LiquidBackdrop,
    onSelectZoom: (Float) -> Unit,
    onOpenManualZoom: () -> Unit = {},
    onOpenZoomWheel: () -> Unit = {},
    onCloseZoomWheel: () -> Unit = {},
    onScrubZoomBy: (dragDeltaPx: Float, wheelSpanPx: Float) -> Unit = { _, _ -> },
    onScrubZoomFinished: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val caps = uiState.activeCapabilities ?: return
    if (!caps.supportsZoom2x && !caps.supportsManualZoom) return

    val selected1x = uiState.isZoom1xSelected
    val selected2x = uiState.isZoom2xSelected
    val isAnimating = abs(uiState.appliedZoomRatio - uiState.settings.zoomRatio) > 0.02f
    val showLiveBadge = !uiState.isZoomWheelOpen &&
        (isAnimating || !selected1x || uiState.activeDial == ActiveControlDial.ZOOM)

    val maxAllowedZoom = if (uiState.isRecording && caps.opticalTelephotoCameraId != null) {
        minOf(caps.maxManualZoomRatio, caps.maxZoomRatio)
    } else {
        caps.maxManualZoomRatio
    }
    val wheelEnabled = caps.supportsManualZoom
    val density = LocalDensity.current
    val scrubSpanPx = remember(density) { with(density) { 170.dp.toPx() } }

    var interactionNonce by remember { mutableIntStateOf(0) }
    var activeFingerScrubbing by remember { mutableStateOf(false) }

    val ticks = remember(caps.minZoomRatio, maxAllowedZoom) {
        ZoomHelper.buildZoomWheelTicks(caps.minZoomRatio, maxAllowedZoom)
    }

    // Subtle haptic detents whenever the wheel rolls past tick marks during active scrubbing.
    val haptics = LocalHapticFeedback.current
    val nearestTickIdx = remember(uiState.appliedZoomRatio, ticks) {
        if (ticks.isEmpty()) {
            -1
        } else {
            ticks.indices.minByOrNull { idx -> abs(ticks[idx].ratio - uiState.appliedZoomRatio) } ?: -1
        }
    }
    var lastHapticTickIdx by remember(uiState.isZoomWheelOpen) { mutableIntStateOf(nearestTickIdx) }
    LaunchedEffect(nearestTickIdx, uiState.isZoomWheelOpen, activeFingerScrubbing) {
        if (!uiState.isZoomWheelOpen || !activeFingerScrubbing || nearestTickIdx < 0) {
            lastHapticTickIdx = nearestTickIdx
            return@LaunchedEffect
        }
        if (nearestTickIdx != lastHapticTickIdx) {
            lastHapticTickIdx = nearestTickIdx
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    // Auto-close zoom wheel after inactivity once finger is lifted.
    LaunchedEffect(uiState.isZoomWheelOpen, interactionNonce, activeFingerScrubbing) {
        if (uiState.isZoomWheelOpen && !activeFingerScrubbing) {
            delay(ZOOM_WHEEL_AUTO_HIDE_MS)
            onCloseZoomWheel()
        }
    }

    Row(
        modifier = modifier.blockPreviewPassThrough(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedVisibility(
            visible = uiState.isZoomWheelOpen && wheelEnabled,
            enter = fadeIn(tween(170)) +
                expandHorizontally(expandFrom = Alignment.End, animationSpec = tween(210, easing = FastOutSlowInEasing)) +
                scaleIn(
                    initialScale = 0.90f,
                    transformOrigin = TransformOrigin(1f, 0.5f),
                    animationSpec = spring(dampingRatio = 0.74f, stiffness = 500f),
                ),
            exit = fadeOut(tween(140)) +
                shrinkHorizontally(shrinkTowards = Alignment.End, animationSpec = tween(160)) +
                scaleOut(
                    targetScale = 0.92f,
                    transformOrigin = TransformOrigin(1f, 0.5f),
                ),
        ) {
            ZoomWheelDrum(
                appliedZoomRatio = uiState.appliedZoomRatio,
                minZoom = caps.minZoomRatio,
                maxZoom = maxAllowedZoom,
                usingOpticalTele = uiState.usingOpticalTelephotoLens,
                hasAccessibleOptical2x = caps.hasAccessibleOptical2x,
                backdrop = backdrop,
                ticks = ticks,
                scrubSpanPx = scrubSpanPx,
                onScrubZoomBy = onScrubZoomBy,
                onSelectZoom = { ratio ->
                    onSelectZoom(ratio)
                    interactionNonce++
                },
                onDragActiveChange = { dragging ->
                    activeFingerScrubbing = dragging
                    if (dragging) interactionNonce++ else onScrubZoomFinished()
                },
                onInteractionTick = { interactionNonce++ },
                onClose = onCloseZoomWheel,
                modifier = Modifier.padding(end = 8.dp),
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Fixed badge slot avoids shifting 2X/1X buttons vertically under the user's thumb
            // when the live ratio badge appears past 1.05x.
            Box(
                modifier = Modifier.height(26.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (showLiveBadge) {
                    val badgeLabel = buildString {
                        append(String.format(Locale.US, "%.1fx", uiState.appliedZoomRatio))
                        when {
                            uiState.usingOpticalTelephotoLens -> append(" OPT")
                            uiState.appliedZoomRatio > 1.05f && !caps.hasAccessibleOptical2x -> append(" DIG")
                        }
                    }
                    Text(
                        text = badgeLabel,
                        color = LogCamColors.AmberBright,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.25.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0x9E0E1116))
                            .border(0.6.dp, Color.White.copy(alpha = 0.20f), RoundedCornerShape(50))
                            .smoothPressClickable(onClick = onOpenManualZoom)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                ZoomCircleButton(
                    label = "2X",
                    description = "Zoom 2x, hold for zoom wheel",
                    selected = selected2x,
                    backdrop = backdrop,
                    wheelEnabled = wheelEnabled,
                    scrubSpanPx = scrubSpanPx,
                    onTap = {
                        onSelectZoom(ZoomHelper.ZOOM_2X)
                        if (uiState.isZoomWheelOpen) interactionNonce++
                    },
                    onHoldOpenWheel = onOpenZoomWheel,
                    onScrubZoomBy = onScrubZoomBy,
                    onDragActiveChange = { dragging ->
                        activeFingerScrubbing = dragging
                        if (dragging) interactionNonce++ else onScrubZoomFinished()
                    },
                    onInteractionTick = { interactionNonce++ },
                )
                ZoomCircleButton(
                    label = "1X",
                    description = "Zoom 1x, hold for zoom wheel",
                    selected = selected1x,
                    backdrop = backdrop,
                    wheelEnabled = wheelEnabled,
                    scrubSpanPx = scrubSpanPx,
                    onTap = {
                        onSelectZoom(ZoomHelper.ZOOM_1X)
                        if (uiState.isZoomWheelOpen) interactionNonce++
                    },
                    onHoldOpenWheel = onOpenZoomWheel,
                    onScrubZoomBy = onScrubZoomBy,
                    onDragActiveChange = { dragging ->
                        activeFingerScrubbing = dragging
                        if (dragging) interactionNonce++ else onScrubZoomFinished()
                    },
                    onInteractionTick = { interactionNonce++ },
                )
            }
        }
    }
}

@Composable
private fun ZoomWheelDrum(
    appliedZoomRatio: Float,
    minZoom: Float,
    maxZoom: Float,
    usingOpticalTele: Boolean,
    hasAccessibleOptical2x: Boolean,
    backdrop: LiquidBackdrop,
    ticks: List<ZoomWheelTick>,
    scrubSpanPx: Float,
    onScrubZoomBy: (Float, Float) -> Unit,
    onSelectZoom: (Float) -> Unit,
    onDragActiveChange: (Boolean) -> Unit,
    onInteractionTick: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val haptics = LocalHapticFeedback.current
    val currentOnScrubZoomBy by rememberUpdatedState(onScrubZoomBy)
    val currentOnSelectZoom by rememberUpdatedState(onSelectZoom)
    val currentOnDragActiveChange by rememberUpdatedState(onDragActiveChange)
    val currentOnInteractionTick by rememberUpdatedState(onInteractionTick)
    val currentAppliedZoom by rememberUpdatedState(appliedZoomRatio)
    val currentTicks by rememberUpdatedState(ticks)

    val labelLayouts = remember(ticks, textMeasurer) {
        ticks.mapIndexedNotNull { idx, tick ->
            val label = tick.label ?: return@mapIndexedNotNull null
            val normal = textMeasurer.measure(
                text = label,
                style = TextStyle(
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            )
            val near = textMeasurer.measure(
                text = label,
                style = TextStyle(
                    color = LogCamColors.AmberBright,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                ),
            )
            idx to (normal to near)
        }.toMap()
    }

    Column(
        modifier = modifier
            .width(100.dp)
            .height(210.dp)
            .liquidGlassPanel(
                backdrop = backdrop,
                cornerRadiusDp = 20f,
                accentTint = LogCamColors.Amber.copy(alpha = 0.40f),
                darkScrimAlpha = 0.34f,
                rimStrokeDp = 0.7f,
            )
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .semantics { contentDescription = "Zoom wheel" },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val tag = when {
                usingOpticalTele -> "OPT"
                appliedZoomRatio > 1.05f && !hasAccessibleOptical2x -> "DIG"
                else -> ""
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = String.format(Locale.US, "%.1fx", appliedZoomRatio),
                    color = LogCamColors.AmberBright,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
                if (tag.isNotEmpty()) {
                    Text(
                        text = tag,
                        color = if (usingOpticalTele) LogCamColors.Amber else LogCamColors.TextMuted,
                        fontSize = 7.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
                    .border(0.6.dp, Color.White.copy(alpha = 0.32f), CircleShape)
                    .smoothPressClickable(pressedScale = 0.86f, onClick = onClose)
                    .semantics { contentDescription = "Close zoom wheel" },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "×",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black.copy(alpha = 0.22f))
                .border(0.6.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                .clipToBounds()
                .pointerInput(minZoom, maxZoom, scrubSpanPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val touchSlop = viewConfiguration.touchSlop
                        var lastY = down.position.y
                        var totalMoved = 0f
                        var isDragging = false

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: event.changes.firstOrNull()
                                if (change == null || !change.pressed) {
                                    change?.consume()
                                    if (!isDragging) {
                                        // Short tap inside the wheel snaps smoothly to the tapped stop.
                                        val centerY = size.height * 0.5f
                                        val currentFrac = ZoomHelper.zoomRatioToSliderFraction(
                                            currentAppliedZoom,
                                            minZoom,
                                            maxZoom,
                                        )
                                        val hitMaxPx = 22.dp.toPx()
                                        val tappedTick = currentTicks.minByOrNull { tick ->
                                            val tickFrac = ZoomHelper.zoomRatioToSliderFraction(
                                                tick.ratio,
                                                minZoom,
                                                maxZoom,
                                            )
                                            val tickY = centerY - (tickFrac - currentFrac) * scrubSpanPx
                                            abs(tickY - down.position.y)
                                        }
                                        if (tappedTick != null) {
                                            val tickFrac = ZoomHelper.zoomRatioToSliderFraction(
                                                tappedTick.ratio,
                                                minZoom,
                                                maxZoom,
                                            )
                                            val tickY = centerY - (tickFrac - currentFrac) * scrubSpanPx
                                            if (abs(tickY - down.position.y) <= hitMaxPx) {
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                currentOnSelectZoom(tappedTick.ratio)
                                            }
                                        }
                                    }
                                    break
                                }

                                val dy = change.position.y - lastY
                                lastY = change.position.y
                                totalMoved += abs(dy)
                                if (!isDragging && totalMoved >= touchSlop) {
                                    isDragging = true
                                    currentOnDragActiveChange(true)
                                }
                                if (isDragging && dy != 0f) {
                                    change.consume()
                                    currentOnScrubZoomBy(dy, scrubSpanPx)
                                    currentOnInteractionTick()
                                }
                            }
                        } finally {
                            if (isDragging) {
                                currentOnDragActiveChange(false)
                            }
                        }
                    }
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val centerY = size.height * 0.5f
                val currentFraction = ZoomHelper.zoomRatioToSliderFraction(
                    appliedZoomRatio,
                    minZoom,
                    maxZoom,
                )

                // Glowing amber center needle highlight band.
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        listOf(
                            Color.Transparent,
                            LogCamColors.Amber.copy(alpha = 0.22f),
                            LogCamColors.Amber.copy(alpha = 0.12f),
                        ),
                    ),
                    topLeft = Offset(0f, centerY - 10.dp.toPx()),
                    size = Size(size.width, 20.dp.toPx()),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                )

                val tickRightX = size.width - 8.dp.toPx()
                val majorTickWidth = 22.dp.toPx()
                val minorTickWidth = 11.dp.toPx()

                for ((idx, tick) in ticks.withIndex()) {
                    val tickFraction = ZoomHelper.zoomRatioToSliderFraction(
                        tick.ratio,
                        minZoom,
                        maxZoom,
                    )
                    val y = centerY - (tickFraction - currentFraction) * scrubSpanPx
                    val normDist = abs(y - centerY) / (size.height * 0.5f)
                    if (normDist > 1.05f) continue

                    val alpha = (1f - (normDist * normDist)).coerceIn(0.08f, 1f)
                    val isNearNeedle = abs(y - centerY) <= 10.dp.toPx()
                    val tickColor = when {
                        isNearNeedle -> LogCamColors.AmberBright.copy(alpha = alpha)
                        tick.isMajor -> Color.White.copy(alpha = 0.88f * alpha)
                        else -> Color.White.copy(alpha = 0.42f * alpha)
                    }
                    val tickW = if (tick.isMajor) majorTickWidth else minorTickWidth
                    val strokeW = if (tick.isMajor) 2.2.dp.toPx() else 1.2.dp.toPx()

                    drawLine(
                        color = tickColor,
                        start = Offset(tickRightX - tickW, y),
                        end = Offset(tickRightX, y),
                        strokeWidth = strokeW,
                        cap = StrokeCap.Round,
                    )

                    val pair = labelLayouts[idx]
                    if (pair != null) {
                        val measured = if (isNearNeedle) pair.second else pair.first
                        val labelY = y - measured.size.height * 0.5f
                        if (labelY >= -measured.size.height && labelY <= size.height) {
                            drawText(
                                textLayoutResult = measured,
                                topLeft = Offset(10.dp.toPx(), labelY),
                                alpha = if (isNearNeedle) alpha else 0.90f * alpha,
                            )
                        }
                    }
                }

                // Fixed horizontal amber needle on the right edge facing the 1X/2X capsule.
                drawLine(
                    color = LogCamColors.AmberBright,
                    start = Offset(size.width - 34.dp.toPx(), centerY),
                    end = Offset(size.width - 4.dp.toPx(), centerY),
                    strokeWidth = 2.6.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
private fun ZoomCircleButton(
    label: String,
    description: String,
    selected: Boolean,
    backdrop: LiquidBackdrop,
    wheelEnabled: Boolean,
    scrubSpanPx: Float,
    onTap: () -> Unit,
    onHoldOpenWheel: () -> Unit,
    onScrubZoomBy: (Float, Float) -> Unit,
    onDragActiveChange: (Boolean) -> Unit,
    onInteractionTick: () -> Unit,
) {
    var isPressed by remember { mutableStateOf(false) }
    var touchPos by remember { mutableStateOf(Offset.Unspecified) }
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnHoldOpenWheel by rememberUpdatedState(onHoldOpenWheel)
    val currentOnScrubZoomBy by rememberUpdatedState(onScrubZoomBy)
    val currentOnDragActiveChange by rememberUpdatedState(onDragActiveChange)
    val currentOnInteractionTick by rememberUpdatedState(onInteractionTick)
    val haptics = LocalHapticFeedback.current

    val selectedScale by animateFloatAsState(
        targetValue = if (selected) 1.06f else 0.96f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "zoomSelectScale",
    )

    Box(
        modifier = Modifier
            .size(36.dp)
            .graphicsLayer {
                scaleX = selectedScale
                scaleY = selectedScale
            }
            .liquidGlassSurface(
                backdrop = backdrop,
                pressed = isPressed,
                touch = touchPos,
                shape = CircleShape,
                accentTint = if (selected) LogCamColors.Amber else null,
                rimStrokeDp = 0.75f,
            )
            .semantics { contentDescription = description }
            .pointerInput(wheelEnabled, scrubSpanPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    touchPos = down.position
                    isPressed = true
                    var wheelTriggered = false
                    val touchSlop = viewConfiguration.touchSlop
                    var lastY = down.position.y

                    try {
                        if (wheelEnabled) {
                            var totalDy = 0f
                            var resolved = false
                            val startMs = SystemClock.uptimeMillis()

                            while (!resolved) {
                                val elapsed = SystemClock.uptimeMillis() - startMs
                                val remaining = (HOLD_TO_WHEEL_MS - elapsed).coerceAtLeast(1L)
                                val event = withTimeoutOrNull(remaining) { awaitPointerEvent() }
                                if (event == null) {
                                    wheelTriggered = true
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    currentOnHoldOpenWheel()
                                    currentOnDragActiveChange(true)
                                    currentOnInteractionTick()
                                    resolved = true
                                } else {
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                        ?: event.changes.firstOrNull()
                                    if (change == null || !change.pressed) {
                                        change?.consume()
                                        resolved = true
                                    } else {
                                        val dy = change.position.y - lastY
                                        totalDy += dy
                                        lastY = change.position.y
                                        if (abs(totalDy) >= touchSlop) {
                                            change.consume()
                                            wheelTriggered = true
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            currentOnHoldOpenWheel()
                                            currentOnDragActiveChange(true)
                                            currentOnScrubZoomBy(totalDy, scrubSpanPx)
                                            currentOnInteractionTick()
                                            resolved = true
                                        }
                                    }
                                }
                            }

                            if (wheelTriggered) {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                        ?: event.changes.firstOrNull()
                                    if (change == null || !change.pressed) {
                                        change?.consume()
                                        break
                                    }
                                    val dy = change.position.y - lastY
                                    lastY = change.position.y
                                    if (dy != 0f) {
                                        change.consume()
                                        currentOnScrubZoomBy(dy, scrubSpanPx)
                                        currentOnInteractionTick()
                                    }
                                }
                            } else {
                                currentOnTap()
                            }
                        } else {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: event.changes.firstOrNull()
                                if (change == null) break
                                if (!change.pressed) {
                                    change.consume()
                                    val dist = (change.position - down.position).getDistance()
                                    if (dist <= touchSlop * 2f) {
                                        currentOnTap()
                                    }
                                    break
                                }
                            }
                        }
                    } finally {
                        isPressed = false
                        if (wheelTriggered) {
                            currentOnDragActiveChange(false)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            style = TextStyle(
                color = if (selected) LogCamColors.AmberBright else Color.White,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.2.sp,
                shadow = Shadow(Color.Black.copy(alpha = 0.22f), Offset(0f, 1f), 2f),
            ),
        )
    }
}
