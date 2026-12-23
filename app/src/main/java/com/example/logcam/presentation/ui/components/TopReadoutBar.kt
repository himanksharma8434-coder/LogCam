package com.example.logcam.presentation.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.logcam.domain.model.ExposureMode
import com.example.logcam.domain.model.FocusMode
import com.example.logcam.presentation.ui.theme.LogCamColors
import com.example.logcam.presentation.viewmodel.ActiveControlDial
import com.example.logcam.presentation.viewmodel.CameraUiState
import com.example.logcam.presentation.viewmodel.ManualStopUtils
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun TopReadoutBar(
    uiState: CameraUiState,
    backdrop: LiquidBackdrop,
    onSelectDial: (ActiveControlDial) -> Unit,
    onToggleHudHidden: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val caps = uiState.activeCapabilities
    val settings = uiState.settings
    val manual = settings.manualControls
    val telemetry = uiState.telemetry
    val recStatus = uiState.recordingStatus
    val activeProfile = uiState.activeVideoProfile

    val profileText = activeProfile?.label ?: "${settings.preferredVideoProfile.label}!"

    val expValue = if (manual.aeMode == ExposureMode.MANUAL) {
        val iso = manual.iso ?: telemetry.iso ?: 400
        val sht = ManualStopUtils.formatShutterNs(manual.exposureTimeNs)
        "$iso·$sht"
    } else {
        "AE"
    }

    val focusValue = when {
        manual.afMode == FocusMode.MANUAL -> ManualStopUtils.formatFocusDistance(manual.focusDistance)
        uiState.isTapFocusLocked -> "AF LOCK"
        else -> "AF"
    }

    val curveValue = when {
        !uiState.isLogCurveActive && caps?.supportsToneCurve == false -> "STD"
        uiState.isLogCurveActive -> "LOG ${(settings.logStrength * 100f).roundToInt()}%"
        else -> "LOG OFF"
    }

    Row(
        modifier = modifier
            .blockPreviewPassThrough()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (recStatus.isRecording) {
            RecordingTimeBadge(
                elapsedMs = recStatus.elapsedMs,
                droppedFrames = recStatus.droppedFrames,
            )
        }

        ProfileBadge(
            text = if (uiState.isLogCurveActive) "8-BIT LOG" else "8-BIT STD",
            active = uiState.isLogCurveActive,
        )

        TopLiquidChip(
            text = uiState.activeAspectRatio.label,
            backdrop = backdrop,
            selected = uiState.activeDial == ActiveControlDial.ASPECT_RATIO,
            highlighted = false,
            onClick = { onSelectDial(ActiveControlDial.ASPECT_RATIO) },
        )

        TopLiquidChip(
            text = profileText,
            backdrop = backdrop,
            selected = uiState.activeDial == ActiveControlDial.VIDEO_PROFILE,
            highlighted = activeProfile == null,
            onClick = { onSelectDial(ActiveControlDial.VIDEO_PROFILE) },
        )

        if (caps?.supportsManualExposure != false) {
            TopLiquidChip(
                text = expValue,
                backdrop = backdrop,
                selected = uiState.activeDial == ActiveControlDial.EXPOSURE,
                highlighted = manual.aeMode == ExposureMode.MANUAL,
                onClick = { onSelectDial(ActiveControlDial.EXPOSURE) },
            )
        }

        if (caps?.supportsManualFocus == true) {
            TopLiquidChip(
                text = focusValue,
                backdrop = backdrop,
                selected = uiState.activeDial == ActiveControlDial.FOCUS,
                highlighted = manual.afMode == FocusMode.MANUAL || uiState.isTapFocusLocked,
                onClick = { onSelectDial(ActiveControlDial.FOCUS) },
            )
        }

        if (caps?.supportsManualZoom == true) {
            TopLiquidChip(
                text = String.format(Locale.US, "%.1fx", uiState.appliedZoomRatio),
                backdrop = backdrop,
                selected = uiState.activeDial == ActiveControlDial.ZOOM,
                highlighted = uiState.appliedZoomRatio > 1.05f,
                onClick = { onSelectDial(ActiveControlDial.ZOOM) },
            )
        }

        TopLiquidChip(
            text = curveValue,
            backdrop = backdrop,
            selected = uiState.activeDial == ActiveControlDial.LOG_STRENGTH,
            highlighted = settings.logEnabled,
            onClick = { onSelectDial(ActiveControlDial.LOG_STRENGTH) },
        )

        TopLiquidChip(
            text = "HIDE",
            backdrop = backdrop,
            selected = false,
            highlighted = false,
            onClick = onToggleHudHidden,
        )
    }
}

@Composable
fun RecordingTimeBadge(
    elapsedMs: Long,
    droppedFrames: Int,
    modifier: Modifier = Modifier,
) {
    val totalSec = (elapsedMs / 1000L).toInt()
    val min = totalSec / 60
    val sec = totalSec % 60
    val timeText = String.format(Locale.US, "%02d:%02d", min, sec)

    Row(
        modifier = modifier
            .height(27.dp)
            .clip(RoundedCornerShape(50))
            .background(Color(0x883A0D0E))
            .border(0.7.dp, LogCamColors.RecordRed.copy(alpha = 0.85f), RoundedCornerShape(50))
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(5.5.dp)
                .clip(CircleShape)
                .background(LogCamColors.RecordRed),
        )
        Text(
            text = if (droppedFrames > 0) "$timeText · DROP $droppedFrames" else timeText,
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun ProfileBadge(text: String, active: Boolean) {
    val accent = if (active) LogCamColors.AmberBright else LogCamColors.TextMuted
    Box(
        modifier = Modifier
            .height(27.dp)
            .clip(RoundedCornerShape(50))
            .background(if (active) Color(0x662B1D06) else Color(0x5512151B))
            .border(0.7.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(50))
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = accent,
            fontSize = 9.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.25.sp,
        )
    }
}

@Composable
private fun TopLiquidChip(
    text: String,
    backdrop: LiquidBackdrop,
    selected: Boolean,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val pillWidth = liquidPillWidth(text)
    val accentTint = when {
        selected -> LogCamColors.AmberBright
        highlighted -> LogCamColors.Amber
        else -> null
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        LiquidGlassButton(
            text = text,
            backdrop = backdrop,
            onClick = onClick,
            modifier = Modifier.size(width = pillWidth, height = 27.dp),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.25.sp,
            accentTint = accentTint,
            rimStrokeDp = 0.75f,
            textShadowAlpha = 0.22f,
        )
        Box(
            modifier = Modifier
                .width(if (selected) 14.dp else 0.dp)
                .height(2.dp)
                .clip(RoundedCornerShape(50))
                .background(if (selected) LogCamColors.AmberBright else Color.Transparent),
        )
    }
}

fun liquidPillWidth(text: String, minWidth: Dp = 42.dp): Dp {
    var content = 0f
    for (ch in text) {
        content += when (ch) {
            '.', '·', ' ', ':', '/' -> 4.2f
            '1', 'I', '!' -> 5.2f
            '%', 'M', 'W' -> 9.0f
            else -> 6.8f
        }
    }
    return (content + 20f).coerceAtLeast(minWidth.value).dp
}
