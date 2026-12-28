package com.example.logcam.data.repository

import android.graphics.SurfaceTexture
import com.example.logcam.core.error.AppFailure
import com.example.logcam.data.camera.Camera2Engine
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
import com.example.logcam.domain.repository.CameraRepository
import kotlinx.coroutines.flow.StateFlow

class CameraRepositoryImpl(
    private val engine: Camera2Engine,
) : CameraRepository {
    override val lifecycleState: StateFlow<CameraLifecycleState> = engine.lifecycleState
    override val availableCameras: StateFlow<List<CameraCapabilities>> = engine.availableCameras
    override val activeCapabilities: StateFlow<CameraCapabilities?> = engine.activeCapabilities
    override val telemetry: StateFlow<CaptureTelemetry> = engine.telemetry
    override val failure: StateFlow<AppFailure?> = engine.failure
    override val appliedManualControls: StateFlow<ManualControls> = engine.appliedManualControls
    override val recordingStatus: StateFlow<RecordingStatus> = engine.recordingStatus
    override val appliedZoomRatio: StateFlow<Float> = engine.appliedZoomRatio
    override val usingOpticalTelephotoLens: StateFlow<Boolean> = engine.usingOpticalTelephotoLens
    override val effectiveLogEnabled: StateFlow<Boolean> = engine.effectiveLogEnabled
    override val isTapFocusLocked: StateFlow<Boolean> = engine.isTapFocusLocked
    override val perfMetrics: StateFlow<DebugPerfMetrics> = engine.perfMetrics
    override val thermalState: StateFlow<ThermalState> = engine.thermalState

    override fun attachSurfaceAndOpen(surfaceTexture: SurfaceTexture, settings: CameraSettings) {
        engine.attachSurfaceAndOpen(surfaceTexture, settings)
    }

    override fun detachSurface() = engine.detachSurface()

    override fun switchCamera(facing: CameraFacing) = engine.switchCamera(facing)

    override fun updateLogSettings(enabled: Boolean, strength: Float) =
        engine.updateLogSettings(enabled, strength)

    override fun updateCompatibilityFallback(enabled: Boolean) =
        engine.updateCompatibilityFallback(enabled)

    override fun setZoomRatio(zoomRatio: Float, animate: Boolean) =
        engine.setZoomRatio(zoomRatio, animate)

    override fun updateManualControls(controls: ManualControls) =
        engine.updateManualControls(controls)

    override fun triggerTapToFocus(normX: Float, normY: Float, displayRotationDegrees: Int) =
        engine.triggerTapToFocus(normX, normY, displayRotationDegrees)

    override fun clearTapToFocusLock() = engine.clearTapToFocusLock()

    override fun updateVideoProfile(profile: VideoProfileKey) =
        engine.updateVideoProfile(profile)

    override fun startRecording(displayRotationDegrees: Int, allowCompatibilityRetry: Boolean) =
        engine.startRecording(displayRotationDegrees, allowCompatibilityRetry)

    override fun stopRecording() = engine.stopRecording()

    override fun clearFailure() = engine.clearFailure()

    override fun pause() = engine.pause()

    override fun resume(settings: CameraSettings) = engine.resume(settings)

    override fun release() = engine.release()
}
