package com.example.logcam.presentation.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.logcam.core.error.AppFailure
import com.example.logcam.presentation.ui.theme.LogCamColors
import com.example.logcam.presentation.viewmodel.PermissionState

@Composable
fun PermissionErrorOverlay(
    permissionState: PermissionState,
    audioPermissionState: PermissionState,
    failure: AppFailure?,
    onGrantCameraPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onRetryOrDismiss: () -> Unit,
    onApplyFallback: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val isCameraPermIssue = permissionState != PermissionState.GRANTED
    val isAudioPermFailure = failure?.code == "AUDIO_PERMISSION_DENIED"
    val isPermDenied =
        (isCameraPermIssue && permissionState == PermissionState.PERMANENTLY_DENIED) ||
            (isAudioPermFailure && audioPermissionState == PermissionState.PERMANENTLY_DENIED)

    val title = when {
        isCameraPermIssue -> "Camera permission required"
        isAudioPermFailure -> "Microphone permission required"
        else -> "Camera error (${failure?.code ?: "UNKNOWN"})"
    }

    val message = when {
        isCameraPermIssue -> if (isPermDenied) {
            "Camera access was permanently denied. Enable Camera permission for LogCam in Android App Settings."
        } else {
            "LogCam requires Camera access to open the Camera2 preview and apply the 8-bit log-style curve."
        }
        else -> failure?.message ?: "An unexpected camera error occurred."
    }

    val primaryActionLabel = when {
        isPermDenied -> "Open Settings"
        isCameraPermIssue -> "Grant Permission"
        failure?.code == "STORAGE_LOW" || failure?.code == "LOW_STORAGE" -> "OK"
        else -> "Retry"
    }

    val backdrop = rememberLiquidBackdrop()
    val buttonHeight = 38.dp

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        // Opaque backdrop layer behind LiquidGlassButtons (sibling of the button layer below).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .liquidBackdrop(backdrop)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF281D0A), LogCamColors.Background),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .padding(24.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF1D222B), Color(0xFF12151B)),
                        ),
                    )
                    .border(1.dp, LogCamColors.PanelBorder, RoundedCornerShape(18.dp))
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = message,
                    color = Color(0xFFD1D5DB),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(buttonHeight))
            }
        }

        // Foreground sibling hosting interactive LiquidGlassButtons over matching spacer geometry.
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .padding(24.dp)
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.alpha(0f),
            )
            Text(
                text = message,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.alpha(0f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (isPermDenied) {
                    val secondaryLabel = if (isAudioPermFailure) "Dismiss" else "Retry"
                    LiquidGlassButton(
                        text = "Open Settings",
                        backdrop = backdrop,
                        onClick = onOpenSettings,
                        modifier = Modifier.size(pillWidthForLabel("Open Settings"), buttonHeight),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.15.sp,
                        rimStrokeDp = 0.85f,
                        textShadowAlpha = 0.25f,
                    )
                    LiquidGlassButton(
                        text = secondaryLabel,
                        backdrop = backdrop,
                        onClick = onRetryOrDismiss,
                        modifier = Modifier.size(pillWidthForLabel(secondaryLabel), buttonHeight),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.15.sp,
                        rimStrokeDp = 0.85f,
                        textShadowAlpha = 0.25f,
                    )
                } else if (!isCameraPermIssue &&
                    failure?.fallbackAction != null &&
                    failure.fallbackActionLabel != null
                ) {
                    LiquidGlassButton(
                        text = failure.fallbackActionLabel,
                        backdrop = backdrop,
                        onClick = onApplyFallback,
                        modifier = Modifier.size(pillWidthForLabel(failure.fallbackActionLabel), buttonHeight),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.15.sp,
                        rimStrokeDp = 0.85f,
                        textShadowAlpha = 0.25f,
                    )
                    LiquidGlassButton(
                        text = "Dismiss",
                        backdrop = backdrop,
                        onClick = onRetryOrDismiss,
                        modifier = Modifier.size(pillWidthForLabel("Dismiss"), buttonHeight),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.15.sp,
                        rimStrokeDp = 0.85f,
                        textShadowAlpha = 0.25f,
                    )
                } else {
                    LiquidGlassButton(
                        text = primaryActionLabel,
                        backdrop = backdrop,
                        onClick = if (isCameraPermIssue) onGrantCameraPermission else onRetryOrDismiss,
                        modifier = Modifier.size(pillWidthForLabel(primaryActionLabel), buttonHeight),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.15.sp,
                        rimStrokeDp = 0.85f,
                        textShadowAlpha = 0.25f,
                    )
                }
            }
        }
    }
}

private fun pillWidthForLabel(label: String): Dp =
    (label.length * 7.5f + 36f).coerceIn(96f, 230f).dp
