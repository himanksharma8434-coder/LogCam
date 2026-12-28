package com.example.logcam.domain.repository

import android.graphics.SurfaceTexture
import com.example.logcam.core.error.AppFailure
import com.example.logcam.domain.model.CameraCapabilities
import com.example.logcam.domain.model.CameraFacing
import com.example.logcam.domain.model.CameraLifecycleState
import com.example.logcam.domain.model.CameraSettings
import com.example.logcam.domain.model.CaptureTelemetry
import com.example.logcam.domain.model.DebugPerfMetrics
import com.example.logcam.domain.model.ManualControls
import com.example.logcam.domain.model.RecordingStatus
import com.example.logcam.domain.model.ThermalState
import com.example.logcam.domain.model.VideoProfileKey
import kotlinx.coroutines.flow.StateFlow

interface CameraRepository {
    val lifecycleState: StateFlow<CameraLifecycleState>
    val availableCameras: StateFlow<List<CameraCapabilities>>
    val activeCapabilities: StateFlow<CameraCapabilities?>
    val telemetry: StateFlow<CaptureTelemetry>
    val failure: StateFlow<AppFailure?>
    val appliedManualControls: StateFlow<ManualControls>
    val recordingStatus: StateFlow<RecordingStatus>
    val appliedZoomRatio: StateFlow<Float>
    val usingOpticalTelephotoLens: StateFlow<Boolean>
    val effectiveLogEnabled: StateFlow<Boolean>
    val isTapFocusLocked: StateFlow<Boolean>
    val perfMetrics: StateFlow<DebugPerfMetrics>
    val thermalState: StateFlow<ThermalState>

    fun attachSurfaceAndOpen(surfaceTexture: SurfaceTexture, settings: CameraSettings)
    fun detachSurface()
    fun switchCamera(facing: CameraFacing)
    fun updateLogSettings(enabled: Boolean, strength: Float)
    fun updateCompatibilityFallback(enabled: Boolean)
    fun setZoomRatio(zoomRatio: Float, animate: Boolean = true)
    fun updateManualControls(controls: ManualControls)
    fun triggerTapToFocus(normX: Float, normY: Float, displayRotationDegrees: Int)
    fun clearTapToFocusLock()
    fun updateVideoProfile(profile: VideoProfileKey)
    fun startRecording(displayRotationDegrees: Int, allowCompatibilityRetry: Boolean = false)
    fun stopRecording()
    fun clearFailure()
    fun pause()
    fun resume(settings: CameraSettings)
    fun release()
}
