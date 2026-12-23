package com.example.logcam.presentation.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.logcam.presentation.ui.theme.LogCamColors
import com.example.logcam.presentation.viewmodel.CameraUiState

@Composable
fun RightControlRail(
    uiState: CameraUiState,
    backdrop: LiquidBackdrop,
    onToggleRecord: () -> Unit,
    onToggleLog: () -> Unit,
    onSwitchCamera: () -> Unit,
    modifier: Modifier = Modifier,
    minimalShutterOnly: Boolean = false,
) {
    val locked = uiState.isRecording || uiState.isRecordTransitionBusy

    Column(
        modifier = modifier
            .width(74.dp)
            .blockPreviewPassThrough(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AnimatedVisibility(
            visible = !minimalShutterOnly && uiState.canSwitchCamera,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            LiquidGlassButton(
                text = uiState.settings.facing.wireValue.uppercase(),
                backdrop = backdrop,
                onClick = { if (!locked) onSwitchCamera() },
                modifier = Modifier.size(width = 64.dp, height = 28.dp),
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.25.sp,
                rimStrokeDp = 0.75f,
                textShadowAlpha = 0.22f,
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .clip(CircleShape)
                .smoothPressClickable(
                    enabled = !uiState.isRecordTransitionBusy,
                    pressedScale = 0.90f,
                    onClick = onToggleRecord,
                )
                .padding(3.dp),
        ) {
            val ringColor = if (uiState.isRecording) LogCamColors.RecordRed else Color.White
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(Color(0x660B0D11))
                    .border(
                        2.2.dp,
                        if (uiState.isRecordTransitionBusy) ringColor.copy(alpha = 0.4f) else ringColor,
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (uiState.isRecording) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(RoundedCornerShape(4.5.dp))
                            .background(LogCamColors.RecordRed),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(
                                if (uiState.isRecordTransitionBusy) {
                                    LogCamColors.RecordRed.copy(alpha = 0.4f)
                                } else {
                                    LogCamColors.RecordRed
                                },
                            ),
                    )
                }
            }
            if (!minimalShutterOnly) {
                Text(
                    text = when {
                        uiState.isRecordTransitionBusy -> "..."
                        uiState.isRecording -> "STOP"
                        else -> "REC"
                    },
                    color = if (uiState.isRecording) LogCamColors.RecordRed else Color.White,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.2.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }

        AnimatedVisibility(
            visible = !minimalShutterOnly,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            val curveSupported = uiState.activeCapabilities?.supportsToneCurve != false
            val logLabel = when {
                !curveSupported -> "STD"
                uiState.isLogCurveActive -> "LOG ON"
                else -> "LOG OFF"
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                LiquidGlassButton(
                    text = logLabel,
                    backdrop = backdrop,
                    onClick = { if (!locked) onToggleLog() },
                    modifier = Modifier.size(width = 70.dp, height = 28.dp),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.25.sp,
                    accentTint = if (uiState.isLogCurveActive) LogCamColors.Amber else null,
                    rimStrokeDp = 0.75f,
                    textShadowAlpha = 0.22f,
                )
                if (locked) {
                    Text(
                        text = "LOCKED",
                        color = LogCamColors.AmberBright,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}
