package com.example.logcam.presentation.ui

import android.graphics.SurfaceTexture
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.logcam.domain.model.CameraLifecycleState
import com.example.logcam.domain.model.FocusMode
import com.example.logcam.presentation.ui.components.CameraPreviewSurface
import com.example.logcam.presentation.ui.components.ControlDialPanel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.logcam.BuildConfig
import com.example.logcam.presentation.ui.components.DebugPerfPanel
import com.example.logcam.presentation.ui.components.LiquidGlassButton
import com.example.logcam.presentation.ui.components.PermissionErrorOverlay
import com.example.logcam.presentation.ui.components.RecordingTimeBadge
import com.example.logcam.presentation.ui.components.RightControlRail
import com.example.logcam.presentation.ui.components.TopReadoutBar
import com.example.logcam.presentation.ui.components.ZoomSelectorPill
import com.example.logcam.presentation.ui.components.blockPreviewPassThrough
import com.example.logcam.presentation.ui.components.liquidBackdrop
import com.example.logcam.presentation.ui.components.liquidPillWidth
import com.example.logcam.presentation.ui.components.rememberLiquidBackdrop
import com.example.logcam.presentation.ui.theme.LogCamColors
import com.example.logcam.presentation.viewmodel.ActiveControlDial
import com.example.logcam.presentation.viewmodel.CameraUiState
import com.example.logcam.presentation.viewmodel.CameraViewModel
import com.example.logcam.presentation.viewmodel.PermissionState

@Composable
fun LogCamScreen(
    uiState: CameraUiState,
    viewModel: CameraViewModel,
    onRequestCameraPermission: () -> Unit,
    onRequestAudioPermissionForRecord: () -> Unit,
    onOpenSettings: () -> Unit,
    onSurfaceAvailable: (SurfaceTexture) -> Unit,
    onSurfaceDestroyed: () -> Unit,
) {
    val tapFocusEnabled =
        uiState.settings.manualControls.afMode == FocusMode.AUTO &&
            uiState.activeCapabilities?.supportsTapToFocus == true
    val backdrop = rememberLiquidBackdrop()

    Box(modifier = Modifier.fillMaxSize()) {
        // Backdrop layer with opaque background (sibling behind interactive LiquidGlassButtons).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .liquidBackdrop(backdrop)
                .background(LogCamColors.Background),
        ) {
            if (uiState.permissionState == PermissionState.GRANTED) {
                CameraPreviewSurface(
                    capabilities = uiState.activeCapabilities,
                    recordingRatio = uiState.activeAspectRatio,
                    displayRotationDegrees = uiState.displayRotationDegrees,
                    tapToFocusEnabled = tapFocusEnabled,
                    tapFocusNormalized = uiState.tapFocusNormalized,
                    isTapFocusLocked = uiState.isTapFocusLocked,
                    afState = if (uiState.tapFocusNormalized != null) uiState.telemetry.afState else "",
                    onTapToFocus = viewModel::onTapToFocus,
                    pinchToZoomEnabled = uiState.supportsManualZoom,
                    onPinchZoom = viewModel::onPinchZoomBy,
                    onSurfaceAvailable = onSurfaceAvailable,
                    onSurfaceDestroyed = onSurfaceDestroyed,
                )
            }
        }

        if (uiState.permissionState == PermissionState.GRANTED &&
            uiState.failure == null &&
            uiState.lifecycleState == CameraLifecycleState.OPENING
        ) {
            CircularProgressIndicator(
                color = LogCamColors.Amber,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        if (uiState.permissionState == PermissionState.GRANTED && uiState.failure == null) {
            if (uiState.isZoomWheelOpen) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { viewModel.closeZoomWheel() })
                        },
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                AnimatedVisibility(
                    visible = !uiState.isHudHidden,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.TopStart),
                ) {
                    TopReadoutBar(
                        uiState = uiState,
                        backdrop = backdrop,
                        onSelectDial = viewModel::toggleDial,
                        onToggleHudHidden = viewModel::toggleHudHidden,
                    )
                }

                AnimatedVisibility(
                    visible = uiState.isHudHidden,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.TopStart),
                ) {
                    Row(
                        modifier = Modifier.blockPreviewPassThrough(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (uiState.recordingStatus.isRecording) {
                            RecordingTimeBadge(
                                elapsedMs = uiState.recordingStatus.elapsedMs,
                                droppedFrames = uiState.recordingStatus.droppedFrames,
                            )
                        }
                        LiquidGlassButton(
                            text = "SHOW",
                            backdrop = backdrop,
                            onClick = viewModel::showHud,
                            modifier = Modifier.size(width = liquidPillWidth("SHOW"), height = 27.dp),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.25.sp,
                            rimStrokeDp = 0.75f,
                            textShadowAlpha = 0.22f,
                        )
                    }
                }

                if (!uiState.isHudHidden &&
                    uiState.isTapFocusLocked &&
                    uiState.settings.manualControls.afMode == FocusMode.AUTO
                ) {
                    val lockedStatus = if (uiState.telemetry.afState == "FOCUSED") {
                        "UNLOCK AF"
                    } else {
                        "FOCUSING"
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(top = 34.dp)
                            .blockPreviewPassThrough(),
                    ) {
                        LiquidGlassButton(
                            text = lockedStatus,
                            backdrop = backdrop,
                            onClick = viewModel::clearTapFocusLock,
                            modifier = Modifier.size(
                                width = liquidPillWidth(lockedStatus, minWidth = 70.dp),
                                height = 27.dp,
                            ),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.25.sp,
                            accentTint = LogCamColors.Amber,
                            rimStrokeDp = 0.75f,
                            textShadowAlpha = 0.22f,
                        )
                    }
                }

                RightControlRail(
                    uiState = uiState,
                    backdrop = backdrop,
                    onToggleRecord = { viewModel.toggleRecording(onRequestAudioPermissionForRecord) },
                    onToggleLog = viewModel::toggleLogEnabled,
                    onSwitchCamera = viewModel::switchCamera,
                    minimalShutterOnly = uiState.isHudHidden,
                    modifier = Modifier.align(Alignment.CenterEnd),
                )

                AnimatedVisibility(
                    visible = !uiState.isHudHidden,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 86.dp),
                ) {
                    ZoomSelectorPill(
                        uiState = uiState,
                        backdrop = backdrop,
                        onSelectZoom = viewModel::setZoomPreset,
                        onOpenManualZoom = { viewModel.toggleDial(ActiveControlDial.ZOOM) },
                        onOpenZoomWheel = viewModel::openZoomWheel,
                        onCloseZoomWheel = viewModel::closeZoomWheel,
                        onScrubZoomBy = viewModel::scrubZoomWheelBy,
                        onScrubZoomFinished = viewModel::commitManualZoom,
                    )
                }

                if (!uiState.isHudHidden &&
                    uiState.savedBannerText != null &&
                    uiState.activeDial == ActiveControlDial.NONE
                ) {
                    Text(
                        text = uiState.savedBannerText,
                        color = Color.White,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(end = 86.dp, bottom = 6.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xB80E1116))
                            .border(0.7.dp, LogCamColors.Amber.copy(alpha = 0.65f), RoundedCornerShape(50))
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }

                var lastVisibleDial by remember { mutableStateOf(ActiveControlDial.VIDEO_PROFILE) }
                if (uiState.activeDial != ActiveControlDial.NONE) {
                    lastVisibleDial = uiState.activeDial
                }
                AnimatedVisibility(
                    visible = !uiState.isHudHidden && uiState.activeDial != ActiveControlDial.NONE,
                    enter = fadeIn(tween(190)) +
                        slideInVertically(tween(230, easing = FastOutSlowInEasing)) { it / 3 } +
                        scaleIn(
                            initialScale = 0.94f,
                            transformOrigin = TransformOrigin(0.5f, 1f),
                            animationSpec = spring(dampingRatio = 0.78f, stiffness = 500f),
                        ),
                    exit = fadeOut(tween(140)) +
                        slideOutVertically(tween(150)) { it / 4 } +
                        scaleOut(
                            targetScale = 0.95f,
                            transformOrigin = TransformOrigin(0.5f, 1f),
                        ),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(end = 86.dp),
                ) {
                    ControlDialPanel(
                        uiState = uiState,
                        backdrop = backdrop,
                        dial = lastVisibleDial,
                        onClose = viewModel::closeDial,
                        onAspectRatioSelect = viewModel::selectAspectRatio,
                        onVideoProfileSelect = viewModel::selectVideoProfile,
                        onLogStrengthChange = viewModel::setLogStrength,
                        onLogStrengthFinished = viewModel::commitLogStrength,
                        onResetLogStrength = viewModel::resetLogStrength,
                        onExposureModeChange = viewModel::setExposureMode,
                        onIsoChange = viewModel::setManualIso,
                        onShutterNsChange = viewModel::setManualShutterNs,
                        onFocusModeChange = viewModel::setFocusMode,
                        onFocusDistanceChange = viewModel::setManualFocusDistance,
                        onManualControlsFinished = viewModel::commitManualControls,
                        onUnlockTapFocus = viewModel::clearTapFocusLock,
                        onZoomPresetSelect = viewModel::setZoomPreset,
                        onManualZoomChange = viewModel::setManualZoomRatio,
                        onManualZoomFinished = viewModel::commitManualZoom,
                        onToggleCompatibilityFallback = viewModel::setAllowCompatibilityFallback,
                    )
                }

                if (!uiState.isHudHidden && uiState.thermalState.shouldWarnUser) {
                    val activeProfile = uiState.activeVideoProfile
                    val canStepDown = !uiState.isRecording &&
                        !uiState.isRecordTransitionBusy &&
                        activeProfile != null &&
                        (activeProfile.width > 1920 || activeProfile.fps > 30)
                    val warnLabel = if (canStepDown) {
                        "HOT (${uiState.thermalState.label}) · TAP FOR 1080p30"
                    } else {
                        "THERMAL ${uiState.thermalState.label}"
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(bottom = 6.dp)
                            .blockPreviewPassThrough(),
                    ) {
                        LiquidGlassButton(
                            text = warnLabel,
                            backdrop = backdrop,
                            onClick = { if (canStepDown) viewModel.switchToCoolerProfile() },
                            modifier = Modifier.size(
                                width = liquidPillWidth(warnLabel, minWidth = 110.dp),
                                height = 27.dp,
                            ),
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.25.sp,
                            accentTint = LogCamColors.RecordRed,
                            rimStrokeDp = 0.75f,
                            textShadowAlpha = 0.22f,
                        )
                    }
                }

                if (BuildConfig.DEBUG) {
                    DebugPerfOverlayHost(
                        viewModel = viewModel,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 34.dp, end = 86.dp),
                    )
                }
            }
        }

        val showErrorOverlay =
            uiState.permissionState == PermissionState.DENIED ||
                uiState.permissionState == PermissionState.PERMANENTLY_DENIED ||
                uiState.failure != null

        if (showErrorOverlay) {
            PermissionErrorOverlay(
                permissionState = uiState.permissionState,
                audioPermissionState = uiState.audioPermissionState,
                failure = uiState.failure,
                onGrantCameraPermission = onRequestCameraPermission,
                onOpenSettings = onOpenSettings,
                onRetryOrDismiss = viewModel::retryOrDismissError,
                onApplyFallback = viewModel::applyFailureFallbackAction,
            )
        }
    }
}

@Composable
private fun DebugPerfOverlayHost(
    viewModel: CameraViewModel,
    modifier: Modifier = Modifier,
) {
    val perfMetrics by viewModel.debugPerfMetrics.collectAsStateWithLifecycle()
    DebugPerfPanel(
        metrics = perfMetrics,
        modifier = modifier,
    )
}
