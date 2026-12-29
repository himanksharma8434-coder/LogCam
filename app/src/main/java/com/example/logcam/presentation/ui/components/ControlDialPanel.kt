package com.example.logcam.presentation.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.logcam.data.camera.CameraTimingHelper
import com.example.logcam.data.camera.ZoomHelper
import com.example.logcam.domain.model.ExposureMode
import com.example.logcam.domain.model.FocusMode
import com.example.logcam.domain.model.ManualControls
import com.example.logcam.domain.model.RecordingAspectRatio
import com.example.logcam.domain.model.VideoProfileKey
import com.example.logcam.presentation.ui.theme.LogCamColors
import com.example.logcam.presentation.viewmodel.ActiveControlDial
import com.example.logcam.presentation.viewmodel.CameraUiState
import com.example.logcam.presentation.viewmodel.ManualStopUtils
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun ControlDialPanel(
    uiState: CameraUiState,
    backdrop: LiquidBackdrop,
    dial: ActiveControlDial = uiState.activeDial,
    onClose: () -> Unit,
    onAspectRatioSelect: (RecordingAspectRatio) -> Unit,
    onVideoProfileSelect: (VideoProfileKey) -> Unit,
    onLogStrengthChange: (Float) -> Unit,
    onLogStrengthFinished: () -> Unit = {},
    onResetLogStrength: () -> Unit,
    onExposureModeChange: (ExposureMode) -> Unit,
    onIsoChange: (Int) -> Unit,
    onShutterNsChange: (Long) -> Unit,
    onFocusModeChange: (FocusMode) -> Unit,
    onFocusDistanceChange: (Float) -> Unit,
    onManualControlsFinished: () -> Unit = {},
    onUnlockTapFocus: () -> Unit,
    onZoomPresetSelect: (Float) -> Unit,
    onManualZoomChange: (Float) -> Unit,
    onManualZoomFinished: () -> Unit = {},
    onToggleCompatibilityFallback: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (dial == ActiveControlDial.NONE) return

    Column(
        modifier = modifier
            .widthIn(max = 490.dp)
            .fillMaxWidth()
            .liquidGlassPanel(
                backdrop = backdrop,
                cornerRadiusDp = 22f,
                darkScrimAlpha = 0.36f,
                rimStrokeDp = 0.75f,
            )
            .blockPreviewPassThrough()
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        AnimatedContent(
            targetState = dial,
            transitionSpec = {
                (fadeIn(tween(170)) + scaleIn(initialScale = 0.97f, animationSpec = tween(190)))
                    .togetherWith(fadeOut(tween(110)))
            },
            label = "dialContentSwap",
        ) { targetDial ->
            Column(modifier = Modifier.fillMaxWidth()) {
                when (targetDial) {
                    ActiveControlDial.ASPECT_RATIO -> AspectRatioDial(
                        uiState = uiState,
                        onSelectRatio = onAspectRatioSelect,
                        onClose = onClose,
                    )

                    ActiveControlDial.VIDEO_PROFILE -> VideoProfileDial(
                        uiState = uiState,
                        onSelectProfile = onVideoProfileSelect,
                        onToggleCompatibilityFallback = onToggleCompatibilityFallback,
                        onClose = onClose,
                    )

                    ActiveControlDial.LOG_STRENGTH -> LogStrengthDial(
                        strength = uiState.settings.logStrength,
                        logEnabled = uiState.settings.logEnabled,
                        locked = uiState.isRecording,
                        onChanged = onLogStrengthChange,
                        onFinished = onLogStrengthFinished,
                        onReset = onResetLogStrength,
                        onClose = onClose,
                    )

                    ActiveControlDial.EXPOSURE -> ExposureDial(
                        uiState = uiState,
                        onModeChange = onExposureModeChange,
                        onIsoChange = onIsoChange,
                        onShutterNsChange = onShutterNsChange,
                        onSliderFinished = onManualControlsFinished,
                        onClose = onClose,
                    )

                    ActiveControlDial.FOCUS -> FocusDial(
                        uiState = uiState,
                        onFocusModeChange = onFocusModeChange,
                        onFocusDistanceChange = onFocusDistanceChange,
                        onSliderFinished = onManualControlsFinished,
                        onUnlockTapFocus = onUnlockTapFocus,
                        onClose = onClose,
                    )

                    ActiveControlDial.ZOOM -> ZoomDial(
                        uiState = uiState,
                        onZoomPresetSelect = onZoomPresetSelect,
                        onManualZoomChange = onManualZoomChange,
                        onManualZoomFinished = onManualZoomFinished,
                        onClose = onClose,
                    )

                    ActiveControlDial.NONE -> Unit
                }
            }
        }
    }
}

@Composable
private fun AspectRatioDial(
    uiState: CameraUiState,
    onSelectRatio: (RecordingAspectRatio) -> Unit,
    onClose: () -> Unit,
) {
    val caps = uiState.activeCapabilities
    val ratios = caps?.supportedAspectRatios ?: listOf(RecordingAspectRatio.RATIO_16_9)
    val active = uiState.activeVideoProfile
    val locked = uiState.isRecording || uiState.isRecordTransitionBusy

    val headerValue = if (active != null) {
        "${uiState.activeAspectRatio.label} · ${active.width}x${active.height}"
    } else {
        uiState.activeAspectRatio.label
    }

    DialHeader(
        title = "RATIO",
        value = headerValue,
        onClose = onClose,
        trailing = {
            if (locked) {
                Text(
                    text = "LOCKED",
                    color = LogCamColors.AmberBright,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        },
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(top = 6.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (ratio in ratios) {
            SmallPillButton(
                text = ratio.label,
                active = uiState.activeAspectRatio == ratio,
                enabled = !locked,
                onClick = { onSelectRatio(ratio) },
            )
        }
    }
}

@Composable
private fun VideoProfileDial(
    uiState: CameraUiState,
    onSelectProfile: (VideoProfileKey) -> Unit,
    onToggleCompatibilityFallback: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val caps = uiState.activeCapabilities
    val activeRatio = uiState.activeAspectRatio
    val profilesForRatio = caps?.profilesForRatio(activeRatio).orEmpty()
    val profiles = if (profilesForRatio.isNotEmpty()) {
        profilesForRatio
    } else {
        caps?.supportedVideoProfiles.orEmpty()
    }
    val active = uiState.activeVideoProfile
    val locked = uiState.isRecording || uiState.isRecordTransitionBusy
    val fallbackOn = uiState.settings.allowCompatibilityFallback

    val headerValue = if (active != null) {
        val mbps = (active.targetBitrateBps / 1_000_000.0).roundToInt()
        "${active.label} · ${active.codec.label} ${mbps}M"
    } else {
        "${uiState.settings.preferredVideoProfile.label} unsupported"
    }

    DialHeader(
        title = "FORMAT",
        value = headerValue,
        onClose = onClose,
        trailing = {
            SmallPillButton(
                text = if (fallbackOn) "FALLBACK ON" else "FALLBACK OFF",
                active = fallbackOn,
                enabled = !locked,
                onClick = { onToggleCompatibilityFallback(!fallbackOn) },
            )
        },
    )

    if (!uiState.isExactProfileSupported) {
        Text(
            text = if (fallbackOn && active != null) {
                "Auto-fallback active: using ${active.label} instead of ${uiState.settings.preferredVideoProfile.label}."
            } else {
                "Preferred ${uiState.settings.preferredVideoProfile.label} unsupported here. Pick a format below or enable FALLBACK."
            },
            color = LogCamColors.AmberBright,
            fontSize = 10.sp,
            modifier = Modifier.padding(top = 4.dp),
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(top = 6.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (profile in profiles) {
            val mbps = (profile.targetBitrateBps / 1_000_000.0).roundToInt()
            SmallPillButton(
                text = "${profile.label} (${mbps}M)",
                active = active?.key == profile.key,
                enabled = !locked,
                onClick = { onSelectProfile(profile.key) },
            )
        }
    }
}

@Composable
private fun LogStrengthDial(
    strength: Float,
    logEnabled: Boolean,
    locked: Boolean,
    onChanged: (Float) -> Unit,
    onFinished: () -> Unit,
    onReset: () -> Unit,
    onClose: () -> Unit,
) {
    val pct = (strength * 100f).roundToInt()
    val readout = String.format(Locale.US, "%.2f (%d%%)", strength, pct)

    DialHeader(
        title = if (logEnabled) "LOG STRENGTH" else "LOG STRENGTH (OFF)",
        value = readout,
        onClose = onClose,
        trailing = {
            SmallPillButton(text = "0.50", active = false, enabled = !locked, onClick = onReset)
        },
    )
    DialSlider(
        value = strength.coerceIn(0f, 1f),
        valueRange = 0f..1f,
        steps = 99,
        enabled = !locked,
        onValueChange = onChanged,
        onValueChangeFinished = onFinished,
    )
}

@Composable
private fun ExposureDial(
    uiState: CameraUiState,
    onModeChange: (ExposureMode) -> Unit,
    onIsoChange: (Int) -> Unit,
    onShutterNsChange: (Long) -> Unit,
    onSliderFinished: () -> Unit,
    onClose: () -> Unit,
) {
    val caps = uiState.activeCapabilities
    val manual = uiState.settings.manualControls
    val isoRange = caps?.isoRange
    val expRange = caps?.exposureTimeRangeNs
    val targetFps = uiState.activeVideoProfile?.fps ?: uiState.settings.preferredVideoProfile.fps
    val maxShutterNs = CameraTimingHelper.maxExposureNsForFps(targetFps)
    val isoStops = remember(isoRange) {
        if (isoRange != null) ManualStopUtils.buildIsoStops(isoRange) else emptyList()
    }
    val shutterStops = remember(expRange, maxShutterNs) {
        if (expRange != null) {
            val cappedMax = maxOf(expRange.first, minOf(expRange.last, maxShutterNs))
            ManualStopUtils.buildShutterStops(expRange.first..cappedMax)
        } else {
            emptyList()
        }
    }

    val activeIso = manual.iso ?: uiState.telemetry.iso ?: ManualControls.DEFAULT_ISO
    val activeShutterNs = if (manual.aeMode == ExposureMode.MANUAL) {
        manual.exposureTimeNs
    } else {
        uiState.telemetry.exposureTimeNs ?: manual.exposureTimeNs
    }

    val headerValue = if (manual.aeMode == ExposureMode.MANUAL) {
        "ISO $activeIso · ${ManualStopUtils.formatShutterNs(activeShutterNs)}"
    } else {
        val liveIso = uiState.telemetry.iso?.toString() ?: "--"
        val liveSht = ManualStopUtils.formatShutterNs(uiState.telemetry.exposureTimeNs)
        "AUTO ($liveIso · $liveSht)"
    }

    DialHeader(
        title = "EXPOSURE",
        value = headerValue,
        onClose = onClose,
        trailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                SmallPillButton(
                    text = "AUTO",
                    active = manual.aeMode != ExposureMode.MANUAL,
                    enabled = true,
                    onClick = { onModeChange(ExposureMode.AUTO) },
                )
                SmallPillButton(
                    text = "MANUAL",
                    active = manual.aeMode == ExposureMode.MANUAL,
                    enabled = caps?.supportsManualExposure == true,
                    onClick = { onModeChange(ExposureMode.MANUAL) },
                )
            }
        },
    )

    if (manual.aeMode != ExposureMode.MANUAL) {
        Text(
            text = "Auto exposure active. Tap MANUAL to adjust ISO and shutter.",
            color = LogCamColors.TextMuted,
            fontSize = 10.sp,
            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
        )
        return
    }

    if (isoStops.size >= 2) {
        val isoIdx = ManualStopUtils.nearestIndexInt(isoStops, activeIso)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "ISO",
                color = LogCamColors.TextMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
            Box(modifier = Modifier.weight(1f)) {
                DialSlider(
                    value = isoIdx.toFloat(),
                    valueRange = 0f..(isoStops.size - 1).toFloat(),
                    steps = (isoStops.size - 2).coerceAtLeast(0),
                    enabled = true,
                    onValueChange = { idx ->
                        onIsoChange(isoStops[idx.roundToInt().coerceIn(0, isoStops.lastIndex)])
                    },
                    onValueChangeFinished = onSliderFinished,
                )
            }
        }
    }

    if (shutterStops.size >= 2) {
        val shtIdx = ManualStopUtils.nearestIndexLong(shutterStops, activeShutterNs)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "SHT",
                color = LogCamColors.TextMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
            Box(modifier = Modifier.weight(1f)) {
                DialSlider(
                    value = shtIdx.toFloat(),
                    valueRange = 0f..(shutterStops.size - 1).toFloat(),
                    steps = (shutterStops.size - 2).coerceAtLeast(0),
                    enabled = true,
                    onValueChange = { idx ->
                        onShutterNsChange(shutterStops[idx.roundToInt().coerceIn(0, shutterStops.lastIndex)])
                    },
                    onValueChangeFinished = onSliderFinished,
                )
            }
        }
    }
}

@Composable
private fun FocusDial(
    uiState: CameraUiState,
    onFocusModeChange: (FocusMode) -> Unit,
    onFocusDistanceChange: (Float) -> Unit,
    onSliderFinished: () -> Unit,
    onUnlockTapFocus: () -> Unit,
    onClose: () -> Unit,
) {
    val caps = uiState.activeCapabilities
    val maxDist = caps?.minimumFocusDistance ?: 0f
    val manual = uiState.settings.manualControls
    val currentDist = if (manual.afMode == FocusMode.MANUAL) {
        manual.focusDistance
    } else {
        uiState.telemetry.focusDistance ?: manual.focusDistance
    }

    val valueText = when {
        manual.afMode == FocusMode.MANUAL -> ManualStopUtils.formatFocusDistance(currentDist)
        uiState.isTapFocusLocked -> "TAP LOCK"
        else -> "AUTO"
    }

    DialHeader(
        title = "FOCUS",
        value = valueText,
        onClose = onClose,
        trailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (manual.afMode != FocusMode.MANUAL && uiState.isTapFocusLocked) {
                    SmallPillButton(
                        text = "UNLOCK AF",
                        active = true,
                        enabled = true,
                        onClick = onUnlockTapFocus,
                    )
                }
                SmallPillButton(
                    text = "AUTO",
                    active = manual.afMode != FocusMode.MANUAL && !uiState.isTapFocusLocked,
                    enabled = true,
                    onClick = { onFocusModeChange(FocusMode.AUTO) },
                )
                SmallPillButton(
                    text = "MANUAL",
                    active = manual.afMode == FocusMode.MANUAL,
                    enabled = caps?.supportsManualFocus == true,
                    onClick = { onFocusModeChange(FocusMode.MANUAL) },
                )
            }
        },
    )

    if (manual.afMode != FocusMode.MANUAL) {
        Text(
            text = if (uiState.isTapFocusLocked) {
                "Focus locked at tap spot. Tap frame to move, or UNLOCK AF for continuous AF."
            } else {
                "Continuous AF active. Tap preview frame to focus & lock, or tap MANUAL."
            },
            color = LogCamColors.TextMuted,
            fontSize = 10.sp,
            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
        )
        return
    }

    if (caps?.supportsManualFocus == true && maxDist > 0f) {
        // Left = FAR (0.0 diopters / infinity), Right = CLOSE (maxDist diopters).
        val sliderPos = (currentDist.coerceIn(0f, maxDist) / maxDist).coerceIn(0f, 1f)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "FAR (∞)",
                color = LogCamColors.TextMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
            Box(modifier = Modifier.weight(1f)) {
                DialSlider(
                    value = sliderPos,
                    valueRange = 0f..1f,
                    steps = 0,
                    enabled = true,
                    onValueChange = { pos ->
                        onFocusDistanceChange((pos.coerceIn(0f, 1f) * maxDist).coerceIn(0f, maxDist))
                    },
                    onValueChangeFinished = onSliderFinished,
                )
            }
            Text(
                text = "CLOSE",
                color = LogCamColors.TextMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun ZoomDial(
    uiState: CameraUiState,
    onZoomPresetSelect: (Float) -> Unit,
    onManualZoomChange: (Float) -> Unit,
    onManualZoomFinished: () -> Unit,
    onClose: () -> Unit,
) {
    val caps = uiState.activeCapabilities ?: return
    val minZoom = caps.minZoomRatio
    val maxZoom = caps.maxManualZoomRatio
    val stops = remember(minZoom, maxZoom) {
        ZoomHelper.quickZoomStops(maxManualZoom = maxZoom, minZoom = minZoom)
    }
    val sliderFraction = ZoomHelper.zoomRatioToSliderFraction(
        zoomRatio = uiState.settings.zoomRatio,
        minZoom = minZoom,
        maxZoom = maxZoom,
    )
    val lensTag = if (uiState.usingOpticalTelephotoLens) "OPTICAL" else "DIGITAL"
    val headerValue = String.format(
        Locale.US,
        "%.2fx · %s (MAX %.0fx)",
        uiState.appliedZoomRatio,
        lensTag,
        maxZoom,
    )

    DialHeader(
        title = "ZOOM",
        value = headerValue,
        onClose = onClose,
        trailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (stop in stops) {
                    val active = kotlin.math.abs(uiState.settings.zoomRatio - stop) < 0.08f
                    val stopText = if (stop < 1f) {
                        String.format(Locale.US, "%.1fX", stop)
                    } else {
                        "${stop.roundToInt()}X"
                    }
                    SmallPillButton(
                        text = stopText,
                        active = active,
                        enabled = true,
                        onClick = { onZoomPresetSelect(stop) },
                    )
                }
            }
        },
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = if (minZoom < 1f) {
                String.format(Locale.US, "%.1fx", minZoom)
            } else {
                String.format(Locale.US, "%.0fx", minZoom)
            },
            color = LogCamColors.TextMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
        )
        Box(modifier = Modifier.weight(1f)) {
            DialSlider(
                value = sliderFraction,
                valueRange = 0f..1f,
                steps = 0,
                enabled = true,
                onValueChange = { fraction ->
                    val ratio = ZoomHelper.sliderFractionToZoomRatio(
                        fraction = fraction,
                        minZoom = minZoom,
                        maxZoom = maxZoom,
                    )
                    onManualZoomChange(ratio)
                },
                onValueChangeFinished = onManualZoomFinished,
            )
        }
        Text(
            text = String.format(Locale.US, "%.0fx", maxZoom),
            color = LogCamColors.TextMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun DialHeader(
    title: String,
    value: String,
    onClose: () -> Unit,
    trailing: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = Color(0xFFD1D5DB),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
        )
        Text(
            text = "  $value",
            color = LogCamColors.AmberBright,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.weight(1f))
        trailing()
        GlassyInnerPill(
            text = "✕",
            active = false,
            enabled = true,
            onClick = onClose,
            modifier = Modifier.padding(start = 7.dp),
            horizontalPaddingDp = 9,
            verticalPaddingDp = 4,
        )
    }
}

@Composable
private fun SmallPillButton(
    text: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    GlassyInnerPill(
        text = text,
        active = active,
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
private fun GlassyInnerPill(
    text: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    horizontalPaddingDp: Int = 11,
    verticalPaddingDp: Int = 5,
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

    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 1.07f else 1f,
        animationSpec = spring(dampingRatio = 0.44f, stiffness = 460f),
        label = "glassPillScale",
    )
    val bg by animateColorAsState(
        targetValue = when {
            active -> LogCamColors.Amber.copy(alpha = 0.24f)
            pressed && enabled -> Color.White.copy(alpha = 0.20f)
            else -> Color.White.copy(alpha = 0.11f)
        },
        animationSpec = tween(140),
        label = "pillBg",
    )
    val rimColorTop by animateColorAsState(
        targetValue = if (active) LogCamColors.AmberBright.copy(alpha = 0.90f) else Color.White.copy(alpha = 0.65f),
        animationSpec = tween(140),
        label = "pillRimTop",
    )
    val rimColorBottom by animateColorAsState(
        targetValue = if (active) LogCamColors.Amber.copy(alpha = 0.70f) else Color.White.copy(alpha = 0.28f),
        animationSpec = tween(140),
        label = "pillRimBottom",
    )
    val fg by animateColorAsState(
        targetValue = when {
            !enabled -> Color.White.copy(alpha = 0.35f)
            active -> LogCamColors.AmberBright
            else -> Color.White
        },
        animationSpec = tween(140),
        label = "pillFg",
    )

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(
                width = 0.7.dp,
                brush = Brush.linearGradient(listOf(rimColorTop, rimColorBottom)),
                shape = RoundedCornerShape(50),
            )
            .drawWithContent {
                drawContent()
                if (pressed && enabled) {
                    val center = if (touch == Offset.Unspecified) Offset(size.width / 2f, size.height / 2f) else touch
                    drawRect(
                        Brush.radialGradient(
                            colors = listOf(Color.White.copy(alpha = 0.35f), Color.Transparent),
                            center = center,
                            radius = size.width.coerceAtLeast(size.height) * 0.7f,
                        ),
                    )
                }
            }
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = horizontalPaddingDp.dp, vertical = verticalPaddingDp.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.15.sp,
        )
    }
}

@Composable
private fun DialSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    Slider(
        value = value,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp),
        colors = SliderDefaults.colors(
            thumbColor = LogCamColors.AmberBright,
            activeTrackColor = LogCamColors.Amber,
            inactiveTrackColor = Color.White.copy(alpha = 0.22f),
        ),
    )
}
