package com.example.logcam.presentation.viewmodel

import com.example.logcam.core.error.AppFailure
import com.example.logcam.domain.model.CameraCapabilities
import com.example.logcam.domain.model.CameraLifecycleState
import com.example.logcam.domain.model.CameraSettings
import com.example.logcam.domain.model.CaptureTelemetry
import com.example.logcam.domain.model.RecordingAspectRatio
import com.example.logcam.domain.model.RecordingStatus
import com.example.logcam.domain.model.ThermalState
import com.example.logcam.domain.model.VideoProfileCapability

enum class ActiveControlDial {
    NONE,
    ASPECT_RATIO,
    VIDEO_PROFILE,
    LOG_STRENGTH,
    EXPOSURE,
    FOCUS,
    ZOOM,
}

enum class PermissionState {
    UNKNOWN,
    GRANTED,
    DENIED,
    PERMANENTLY_DENIED,
}

data class CameraUiState(
    val permissionState: PermissionState = PermissionState.UNKNOWN,
    val audioPermissionState: PermissionState = PermissionState.UNKNOWN,
    val lifecycleState: CameraLifecycleState = CameraLifecycleState.IDLE,
    val settings: CameraSettings = CameraSettings(),
    val availableCameras: List<CameraCapabilities> = emptyList(),
    val activeCapabilities: CameraCapabilities? = null,
    val telemetry: CaptureTelemetry = CaptureTelemetry(),
    val recordingStatus: RecordingStatus = RecordingStatus(),
    val appliedZoomRatio: Float = CameraSettings.DEFAULT_ZOOM_RATIO,
    val usingOpticalTelephotoLens: Boolean = false,
    val effectiveLogEnabled: Boolean = true,
    val activeDial: ActiveControlDial = ActiveControlDial.NONE,
    val isZoomWheelOpen: Boolean = false,
    val isHudHidden: Boolean = false,
    val displayRotationDegrees: Int = 90,
    val tapFocusNormalized: Pair<Float, Float>? = null,
    val isTapFocusLocked: Boolean = false,
    val thermalState: ThermalState = ThermalState.NORMAL,
    val savedBannerText: String? = null,
    val failure: AppFailure? = null,
) {
    val canSwitchCamera: Boolean
        get() = availableCameras.size > 1

    val isRecording: Boolean
        get() = recordingStatus.isRecording

    val isRecordTransitionBusy: Boolean
        get() = recordingStatus.isBusy

    val activeVideoProfile: VideoProfileCapability?
        get() = activeCapabilities?.resolveVideoProfile(
            preferred = settings.preferredVideoProfile,
            allowFallback = settings.allowCompatibilityFallback,
        )

    val activeAspectRatio: RecordingAspectRatio
        get() = (activeVideoProfile?.aspectRatio ?: settings.preferredVideoProfile.aspectRatio)

    val isExactProfileSupported: Boolean
        get() = activeCapabilities?.profileFor(settings.preferredVideoProfile) != null

    val isLogCurveActive: Boolean
        get() = settings.logEnabled && effectiveLogEnabled && (activeCapabilities?.supportsToneCurve != false)

    val supportsZoom2x: Boolean
        get() = activeCapabilities?.supportsZoom2x == true

    val supportsManualZoom: Boolean
        get() = activeCapabilities?.supportsManualZoom == true

    val isZoom1xSelected: Boolean
        get() = settings.zoomRatio in 0.95f..1.05f

    val isZoom2xSelected: Boolean
        get() = settings.zoomRatio in 1.95f..2.05f
}
