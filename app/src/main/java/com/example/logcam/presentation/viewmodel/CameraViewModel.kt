package com.example.logcam.presentation.viewmodel

import android.graphics.SurfaceTexture
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.logcam.core.error.AppFailure
import com.example.logcam.core.error.FailureFallbackAction
import com.example.logcam.data.camera.CameraTimingHelper
import com.example.logcam.data.camera.ZoomHelper
import com.example.logcam.domain.model.CameraFacing
import com.example.logcam.domain.model.CameraSettings
import com.example.logcam.domain.model.DebugPerfMetrics
import com.example.logcam.domain.model.ExposureMode
import com.example.logcam.domain.model.FocusMode
import com.example.logcam.domain.model.ManualControls
import com.example.logcam.domain.model.RecordingAspectRatio
import com.example.logcam.domain.model.RecordingPhase
import com.example.logcam.domain.model.ThermalState
import com.example.logcam.domain.model.VideoProfileKey
import com.example.logcam.domain.repository.CameraRepository
import com.example.logcam.domain.repository.SettingsRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class CameraViewModel(
    private val cameraRepository: CameraRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        CameraUiState(settings = settingsRepository.load())
    )
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private val _debugPerfMetrics = MutableStateFlow(DebugPerfMetrics())
    val debugPerfMetrics: StateFlow<DebugPerfMetrics> = _debugPerfMetrics.asStateFlow()

    private var surfaceTextureRef: SurfaceTexture? = null
    private var lastShownSavedName: String? = null
    private var bannerClearJob: Job? = null
    private var tapReticleJob: Job? = null

    private var lastLogDispatchMs: Long = Long.MIN_VALUE / 2
    private var pendingLogJob: Job? = null
    private var pendingLogSettings: Pair<Boolean, Float>? = null

    private var lastManualDispatchMs: Long = Long.MIN_VALUE / 2
    private var pendingManualJob: Job? = null
    private var pendingManualControls: ManualControls? = null

    private var lastZoomDispatchMs: Long = Long.MIN_VALUE / 2
    private var pendingZoomJob: Job? = null
    private var pendingZoomRatio: Float? = null

    private val monotonicMs: () -> Long = { System.nanoTime() / 1_000_000L }

    init {
        cameraRepository.lifecycleState
            .onEach { lifecycle -> _uiState.update { it.copy(lifecycleState = lifecycle) } }
            .launchIn(viewModelScope)

        cameraRepository.availableCameras
            .onEach { cams -> _uiState.update { it.copy(availableCameras = cams) } }
            .launchIn(viewModelScope)

        cameraRepository.activeCapabilities
            .onEach { caps ->
                _uiState.update { current ->
                    val nextDial = if (
                        current.activeDial == ActiveControlDial.FOCUS &&
                        caps != null &&
                        !caps.supportsManualFocus
                    ) {
                        ActiveControlDial.NONE
                    } else {
                        current.activeDial
                    }
                    val updatedSettings = if (caps != null) {
                        val clampedZoom = ZoomHelper.clampZoomRatio(
                            current.settings.zoomRatio,
                            caps.minZoomRatio..caps.maxManualZoomRatio,
                        )
                        current.settings.copy(
                            facing = caps.facing,
                            zoomRatio = clampedZoom,
                        )
                    } else {
                        current.settings
                    }
                    current.copy(
                        activeCapabilities = caps,
                        activeDial = nextDial,
                        settings = updatedSettings,
                    )
                }
            }
            .launchIn(viewModelScope)

        cameraRepository.appliedZoomRatio
            .onEach { ratio -> _uiState.update { it.copy(appliedZoomRatio = ratio) } }
            .launchIn(viewModelScope)

        cameraRepository.usingOpticalTelephotoLens
            .onEach { usingTele -> _uiState.update { it.copy(usingOpticalTelephotoLens = usingTele) } }
            .launchIn(viewModelScope)

        cameraRepository.effectiveLogEnabled
            .onEach { effective -> _uiState.update { it.copy(effectiveLogEnabled = effective) } }
            .launchIn(viewModelScope)

        cameraRepository.isTapFocusLocked
            .onEach { locked ->
                _uiState.update {
                    it.copy(
                        isTapFocusLocked = locked,
                        tapFocusNormalized = if (!locked) null else it.tapFocusNormalized,
                    )
                }
            }
            .launchIn(viewModelScope)

        cameraRepository.telemetry
            .onEach { telemetry -> _uiState.update { it.copy(telemetry = telemetry) } }
            .launchIn(viewModelScope)

        cameraRepository.failure
            .onEach { failure -> _uiState.update { it.copy(failure = failure) } }
            .launchIn(viewModelScope)

        cameraRepository.appliedManualControls
            .onEach { applied ->
                _uiState.update { state ->
                    val nextSettings = state.settings.copy(manualControls = applied)
                    settingsRepository.save(nextSettings)
                    state.copy(settings = nextSettings)
                }
            }
            .launchIn(viewModelScope)

        cameraRepository.recordingStatus
            .onEach { status ->
                _uiState.update { it.copy(recordingStatus = status) }
                val savedName = status.lastSavedDisplayName
                if (status.phase == RecordingPhase.IDLE &&
                    savedName != null &&
                    savedName != lastShownSavedName
                ) {
                    lastShownSavedName = savedName
                    showSavedBanner("Saved Movies/LogCam/$savedName")
                }
            }
            .launchIn(viewModelScope)

        cameraRepository.perfMetrics
            .onEach { camPerf ->
                _debugPerfMetrics.update { current ->
                    camPerf.copy(
                        uiLastFrameMs = current.uiLastFrameMs,
                        uiAvgFrameMs = current.uiAvgFrameMs,
                        uiP95FrameMs = current.uiP95FrameMs,
                        uiSlowFramePct = current.uiSlowFramePct,
                        uiTotalFrames = current.uiTotalFrames,
                    )
                }
            }
            .launchIn(viewModelScope)

        cameraRepository.thermalState
            .onEach { thermal -> _uiState.update { it.copy(thermalState = thermal) } }
            .launchIn(viewModelScope)
    }

    fun updateUiFrameStats(stats: UiFrameStats) {
        _debugPerfMetrics.update { current ->
            current.copy(
                uiLastFrameMs = stats.lastFrameMs,
                uiAvgFrameMs = stats.avgFrameMs,
                uiP95FrameMs = stats.p95FrameMs,
                uiSlowFramePct = stats.slowFramePct,
                uiTotalFrames = stats.totalFrames,
            )
        }
    }

    fun onPermissionsUpdated(
        cameraPermission: PermissionState,
        audioPermission: PermissionState,
    ) {
        val prevCamera = _uiState.value.permissionState
        _uiState.update {
            it.copy(
                permissionState = cameraPermission,
                audioPermissionState = audioPermission,
            )
        }
        val st = surfaceTextureRef
        if (cameraPermission == PermissionState.GRANTED &&
            prevCamera != PermissionState.GRANTED &&
            st != null
        ) {
            cameraRepository.attachSurfaceAndOpen(st, _uiState.value.settings)
        }
    }

    fun onAudioPermissionResultForRecording(audioPermission: PermissionState) {
        _uiState.update { it.copy(audioPermissionState = audioPermission) }
        if (audioPermission == PermissionState.GRANTED) {
            cameraRepository.clearFailure()
            cameraRepository.startRecording(_uiState.value.displayRotationDegrees)
        }
    }

    fun onDisplayRotationChanged(degrees: Int) {
        _uiState.update { it.copy(displayRotationDegrees = degrees) }
    }

    fun onSurfaceAvailable(surfaceTexture: SurfaceTexture) {
        surfaceTextureRef = surfaceTexture
        if (_uiState.value.permissionState == PermissionState.GRANTED) {
            cameraRepository.attachSurfaceAndOpen(surfaceTexture, _uiState.value.settings)
        }
    }

    fun onSurfaceDestroyed() {
        surfaceTextureRef = null
        cameraRepository.detachSurface()
    }

    fun onAppPaused() {
        flushAllPendingSliders()
        cameraRepository.pause()
    }

    private fun flushAllPendingSliders() {
        commitLogStrength()
        commitManualControls()
        commitManualZoom()
    }

    fun onAppResumed() {
        if (_uiState.value.permissionState == PermissionState.GRANTED && surfaceTextureRef != null) {
            cameraRepository.resume(_uiState.value.settings)
        }
    }

    fun retryOrDismissError() {
        val currentFailure = _uiState.value.failure
        cameraRepository.clearFailure()
        if (currentFailure?.code == "STORAGE_LOW" ||
            currentFailure?.code == "LOW_STORAGE" ||
            currentFailure?.code == "AUDIO_PERMISSION_DENIED"
        ) {
            return
        }
        val st = surfaceTextureRef ?: return
        if (_uiState.value.permissionState == PermissionState.GRANTED) {
            cameraRepository.attachSurfaceAndOpen(st, _uiState.value.settings)
        }
    }

    fun applyFailureFallbackAction() {
        val state = _uiState.value
        val action = state.failure?.fallbackAction ?: return
        cameraRepository.clearFailure()

        when (action) {
            FailureFallbackAction.DISABLE_LOG_STANDARD -> {
                val next = state.settings.copy(logEnabled = false)
                _uiState.update { it.copy(settings = next, effectiveLogEnabled = false) }
                settingsRepository.save(next)
                val st = surfaceTextureRef
                if (st != null && state.permissionState == PermissionState.GRANTED) {
                    cameraRepository.attachSurfaceAndOpen(st, next)
                } else {
                    cameraRepository.updateLogSettings(false, next.logStrength)
                }
            }

            FailureFallbackAction.SWITCH_VIDEO_PROFILE -> {
                val fallback = state.activeCapabilities?.recommendedFallbackProfile(
                    state.settings.preferredVideoProfile,
                ) ?: return
                val next = state.settings.copy(preferredVideoProfile = fallback.key)
                _uiState.update { it.copy(settings = next) }
                settingsRepository.save(next)
                cameraRepository.updateVideoProfile(fallback.key)
                if (state.audioPermissionState == PermissionState.GRANTED) {
                    cameraRepository.startRecording(state.displayRotationDegrees)
                }
            }

            FailureFallbackAction.ENABLE_AUDIO_44K_FALLBACK,
            FailureFallbackAction.RETRY_RELAXED_CODEC -> {
                if (state.audioPermissionState == PermissionState.GRANTED) {
                    cameraRepository.startRecording(
                        displayRotationDegrees = state.displayRotationDegrees,
                        allowCompatibilityRetry = true,
                    )
                }
            }
        }
    }

    fun setAllowCompatibilityFallback(enabled: Boolean) {
        val state = _uiState.value
        if (state.isRecording || state.isRecordTransitionBusy) return
        val next = state.settings.copy(allowCompatibilityFallback = enabled)
        _uiState.update { it.copy(settings = next) }
        settingsRepository.save(next)
        cameraRepository.updateCompatibilityFallback(enabled)
    }

    fun toggleRecording(requestAudioPermission: () -> Unit) {
        val state = _uiState.value
        if (state.isRecordTransitionBusy) return
        flushAllPendingSliders()

        if (state.isRecording) {
            cameraRepository.stopRecording()
            return
        }

        if (state.audioPermissionState != PermissionState.GRANTED) {
            requestAudioPermission()
            return
        }

        cameraRepository.startRecording(state.displayRotationDegrees)
    }

    fun toggleDial(dial: ActiveControlDial) {
        _uiState.update { state ->
            val next = if (state.activeDial == dial) ActiveControlDial.NONE else dial
            state.copy(
                activeDial = next,
                isZoomWheelOpen = if (next != ActiveControlDial.NONE) false else state.isZoomWheelOpen,
            )
        }
    }

    fun closeDial() {
        _uiState.update { it.copy(activeDial = ActiveControlDial.NONE) }
    }

    fun openZoomWheel() {
        val state = _uiState.value
        if (state.activeCapabilities?.supportsManualZoom != true) return
        _uiState.update {
            it.copy(
                isZoomWheelOpen = true,
                activeDial = ActiveControlDial.NONE,
            )
        }
    }

    fun closeZoomWheel() {
        _uiState.update { it.copy(isZoomWheelOpen = false) }
    }

    fun toggleHudHidden() {
        _uiState.update { state ->
            val nextHidden = !state.isHudHidden
            state.copy(
                isHudHidden = nextHidden,
                activeDial = if (nextHidden) ActiveControlDial.NONE else state.activeDial,
                isZoomWheelOpen = if (nextHidden) false else state.isZoomWheelOpen,
            )
        }
    }

    fun showHud() {
        _uiState.update { it.copy(isHudHidden = false) }
    }

    fun toggleLogEnabled() {
        val state = _uiState.value
        if (state.isRecording || state.isRecordTransitionBusy) return
        val next = state.settings.copy(logEnabled = !state.settings.logEnabled)
        _uiState.update { it.copy(settings = next) }
        settingsRepository.save(next)
        cameraRepository.updateLogSettings(next.logEnabled, next.logStrength)
    }

    fun setLogStrength(strength: Float) {
        val state = _uiState.value
        if (state.isRecording || state.isRecordTransitionBusy) return
        val clamped = strength.coerceIn(0f, 1f)
        val next = state.settings.copy(logEnabled = true, logStrength = clamped)
        _uiState.update { it.copy(settings = next) }
        dispatchLogThrottled(enabled = true, strength = clamped)
    }

    fun commitLogStrength() {
        val pending = pendingLogSettings ?: return
        pendingLogJob?.cancel()
        pendingLogJob = null
        pendingLogSettings = null
        lastLogDispatchMs = monotonicMs()
        settingsRepository.save(_uiState.value.settings)
        cameraRepository.updateLogSettings(pending.first, pending.second)
    }

    private fun dispatchLogThrottled(enabled: Boolean, strength: Float) {
        pendingLogSettings = enabled to strength
        val now = monotonicMs()
        if (now - lastLogDispatchMs >= SLIDER_DISPATCH_INTERVAL_MS) {
            pendingLogJob?.cancel()
            pendingLogJob = null
            pendingLogSettings = null
            lastLogDispatchMs = now
            settingsRepository.save(_uiState.value.settings)
            cameraRepository.updateLogSettings(enabled, strength)
            return
        }
        if (pendingLogJob?.isActive == true) return
        pendingLogJob = viewModelScope.launch {
            delay(SLIDER_DISPATCH_INTERVAL_MS)
            val flush = pendingLogSettings ?: return@launch
            pendingLogSettings = null
            lastLogDispatchMs = monotonicMs()
            settingsRepository.save(_uiState.value.settings)
            cameraRepository.updateLogSettings(flush.first, flush.second)
        }
    }

    fun resetLogStrength() {
        val state = _uiState.value
        if (state.isRecording || state.isRecordTransitionBusy) return
        val next = state.settings.copy(logEnabled = true, logStrength = CameraSettings.DEFAULT_STRENGTH)
        _uiState.update { it.copy(settings = next) }
        pendingLogJob?.cancel()
        pendingLogJob = null
        pendingLogSettings = null
        lastLogDispatchMs = monotonicMs()
        settingsRepository.save(next)
        cameraRepository.updateLogSettings(enabled = true, strength = CameraSettings.DEFAULT_STRENGTH)
    }

    fun selectVideoProfile(profile: VideoProfileKey) {
        val state = _uiState.value
        if (state.isRecording || state.isRecordTransitionBusy) return
        val caps = state.activeCapabilities
        if (caps != null && caps.profileFor(profile) == null) {
            return
        }
        val next = state.settings.copy(preferredVideoProfile = profile)
        _uiState.update { it.copy(settings = next) }
        settingsRepository.save(next)
        cameraRepository.updateVideoProfile(profile)
    }

    fun switchToCoolerProfile() {
        val state = _uiState.value
        if (state.isRecording || state.isRecordTransitionBusy) return
        val caps = state.activeCapabilities ?: return
        val cooler = caps.profileFor(VideoProfileKey.FHD_1080_30)
            ?: caps.recommendedFallbackProfile(VideoProfileKey.FHD_1080_30)
            ?: return
        selectVideoProfile(cooler.key)
        showSavedBanner("Switched to cooler ${cooler.label} profile")
    }

    fun selectAspectRatio(aspectRatio: RecordingAspectRatio) {
        val state = _uiState.value
        if (state.isRecording || state.isRecordTransitionBusy) return
        val caps = state.activeCapabilities ?: return
        val bestProfile = caps.bestProfileForRatio(
            ratio = aspectRatio,
            preferredCodec = state.settings.preferredVideoProfile.codec,
        ) ?: return
        val next = state.settings.copy(preferredVideoProfile = bestProfile.key)
        _uiState.update { it.copy(settings = next) }
        settingsRepository.save(next)
        cameraRepository.updateVideoProfile(bestProfile.key)
    }

    fun switchCamera() {
        val state = _uiState.value
        if (state.isRecording || state.isRecordTransitionBusy || !state.canSwitchCamera) return
        val nextFacing = if (state.settings.facing == CameraFacing.BACK) {
            CameraFacing.FRONT
        } else {
            CameraFacing.BACK
        }
        val nextSettings = state.settings.copy(
            facing = nextFacing,
            zoomRatio = CameraSettings.DEFAULT_ZOOM_RATIO,
        )
        _uiState.update {
            it.copy(
                settings = nextSettings,
                appliedZoomRatio = CameraSettings.DEFAULT_ZOOM_RATIO,
                usingOpticalTelephotoLens = false,
                isZoomWheelOpen = false,
                tapFocusNormalized = null,
            )
        }
        settingsRepository.save(nextSettings)
        cameraRepository.switchCamera(nextFacing)
    }

    fun setZoomPreset(zoomRatio: Float) {
        updateZoomTarget(zoomRatio = zoomRatio, animate = true)
    }

    fun setManualZoomRatio(zoomRatio: Float) {
        updateZoomTarget(zoomRatio = zoomRatio, animate = false)
    }

    fun onPinchZoomBy(zoomFactor: Float) {
        if (!zoomFactor.isFinite() || zoomFactor <= 0f) return
        val state = _uiState.value
        if (state.activeCapabilities?.supportsManualZoom != true) return
        updateZoomTarget(
            zoomRatio = state.settings.zoomRatio * zoomFactor,
            animate = false,
        )
    }

    fun scrubZoomWheelBy(dragDeltaPx: Float, wheelSpanPx: Float) {
        val state = _uiState.value
        val caps = state.activeCapabilities ?: return
        if (!caps.supportsManualZoom) return
        val maxAllowedZoom = if (state.isRecording && caps.opticalTelephotoCameraId != null) {
            minOf(caps.maxManualZoomRatio, caps.maxZoomRatio)
        } else {
            caps.maxManualZoomRatio
        }
        val next = ZoomHelper.scrubZoomByDragDelta(
            currentZoom = state.settings.zoomRatio,
            dragDeltaPx = dragDeltaPx,
            wheelSpanPx = wheelSpanPx,
            minZoom = caps.minZoomRatio,
            maxZoom = maxAllowedZoom,
        )
        updateZoomTarget(zoomRatio = next, animate = false)
    }

    fun commitManualZoom() {
        val target = pendingZoomRatio ?: return
        pendingZoomJob?.cancel()
        pendingZoomJob = null
        pendingZoomRatio = null
        lastZoomDispatchMs = monotonicMs()
        settingsRepository.save(_uiState.value.settings)
        cameraRepository.setZoomRatio(target, animate = false)
    }

    private fun updateZoomTarget(zoomRatio: Float, animate: Boolean) {
        val state = _uiState.value
        val caps = state.activeCapabilities ?: return
        val maxAllowedZoom = if (state.isRecording && caps.opticalTelephotoCameraId != null) {
            minOf(caps.maxManualZoomRatio, caps.maxZoomRatio)
        } else {
            caps.maxManualZoomRatio
        }
        val targetZoom = ZoomHelper.clampZoomRatio(zoomRatio, caps.minZoomRatio..maxAllowedZoom)
        val nextSettings = state.settings.copy(zoomRatio = targetZoom)
        _uiState.update { it.copy(settings = nextSettings) }

        if (animate) {
            pendingZoomJob?.cancel()
            pendingZoomJob = null
            pendingZoomRatio = null
            lastZoomDispatchMs = monotonicMs()
            settingsRepository.save(nextSettings)
            cameraRepository.setZoomRatio(targetZoom, animate = true)
            return
        }

        pendingZoomRatio = targetZoom
        val now = monotonicMs()
        if (now - lastZoomDispatchMs >= SLIDER_DISPATCH_INTERVAL_MS) {
            pendingZoomJob?.cancel()
            pendingZoomJob = null
            pendingZoomRatio = null
            lastZoomDispatchMs = now
            settingsRepository.save(nextSettings)
            cameraRepository.setZoomRatio(targetZoom, animate = false)
            return
        }
        if (pendingZoomJob?.isActive == true) return
        pendingZoomJob = viewModelScope.launch {
            delay(SLIDER_DISPATCH_INTERVAL_MS)
            val flushZoom = pendingZoomRatio ?: return@launch
            pendingZoomRatio = null
            lastZoomDispatchMs = monotonicMs()
            settingsRepository.save(_uiState.value.settings)
            cameraRepository.setZoomRatio(flushZoom, animate = false)
        }
    }

    fun setExposureMode(mode: ExposureMode) {
        val state = _uiState.value
        val caps = state.activeCapabilities
        if (mode == ExposureMode.MANUAL && caps?.supportsManualExposure == false) return
        val normalizedMode = if (mode == ExposureMode.MANUAL) ExposureMode.MANUAL else ExposureMode.AUTO

        val current = state.settings.manualControls
        val isoRange = caps?.isoRange
        val expRange = caps?.exposureTimeRangeNs

        val switchingToManual = normalizedMode == ExposureMode.MANUAL && current.aeMode != ExposureMode.MANUAL
        val seededIso = if (switchingToManual || normalizedMode == ExposureMode.MANUAL) {
            val baseIso = if (switchingToManual) {
                state.telemetry.iso ?: current.iso ?: ManualControls.DEFAULT_ISO
            } else {
                current.iso ?: state.telemetry.iso ?: ManualControls.DEFAULT_ISO
            }
            if (isoRange != null) baseIso.coerceIn(isoRange.first, isoRange.last) else baseIso
        } else {
            current.iso
        }

        val targetFps = state.activeVideoProfile?.fps ?: state.settings.preferredVideoProfile.fps
        val maxFrameExpNs = CameraTimingHelper.maxExposureNsForFps(targetFps)
        val allowedExpRange = expRange?.let { it.first..maxOf(it.first, minOf(it.last, maxFrameExpNs)) }

        val seededExp = if (switchingToManual) {
            val baseExp = state.telemetry.exposureTimeNs ?: current.exposureTimeNs
            if (allowedExpRange != null) baseExp.coerceIn(allowedExpRange.first, allowedExpRange.last) else baseExp.coerceAtMost(maxFrameExpNs)
        } else {
            if (allowedExpRange != null) current.exposureTimeNs.coerceIn(allowedExpRange.first, allowedExpRange.last) else current.exposureTimeNs.coerceAtMost(maxFrameExpNs)
        }

        applyManualControls(
            current.copy(
                aeMode = normalizedMode,
                iso = seededIso,
                exposureTimeNs = seededExp,
            ),
            immediate = true,
        )
    }

    fun setManualIso(iso: Int) {
        val state = _uiState.value
        val caps = state.activeCapabilities
        if (caps?.supportsManualExposure == false) return
        val isoRange = caps?.isoRange
        val expRange = caps?.exposureTimeRangeNs
        val current = state.settings.manualControls

        val targetFps = state.activeVideoProfile?.fps ?: state.settings.preferredVideoProfile.fps
        val maxFrameExpNs = CameraTimingHelper.maxExposureNsForFps(targetFps)
        val allowedExpRange = expRange?.let { it.first..maxOf(it.first, minOf(it.last, maxFrameExpNs)) }

        val clampedIso = if (isoRange != null) iso.coerceIn(isoRange.first, isoRange.last) else iso
        val seededExp = if (current.aeMode != ExposureMode.MANUAL) {
            val baseExp = state.telemetry.exposureTimeNs ?: current.exposureTimeNs
            if (allowedExpRange != null) baseExp.coerceIn(allowedExpRange.first, allowedExpRange.last) else baseExp.coerceAtMost(maxFrameExpNs)
        } else {
            if (allowedExpRange != null) current.exposureTimeNs.coerceIn(allowedExpRange.first, allowedExpRange.last) else current.exposureTimeNs.coerceAtMost(maxFrameExpNs)
        }

        applyManualControls(
            current.copy(
                aeMode = ExposureMode.MANUAL,
                iso = clampedIso,
                exposureTimeNs = seededExp,
            )
        )
    }

    fun setManualShutterNs(exposureNs: Long) {
        val state = _uiState.value
        val caps = state.activeCapabilities
        if (caps?.supportsManualExposure == false) return
        val isoRange = caps?.isoRange
        val expRange = caps?.exposureTimeRangeNs
        val current = state.settings.manualControls

        val targetFps = state.activeVideoProfile?.fps ?: state.settings.preferredVideoProfile.fps
        val maxFrameExpNs = CameraTimingHelper.maxExposureNsForFps(targetFps)
        val allowedExpRange = expRange?.let { it.first..maxOf(it.first, minOf(it.last, maxFrameExpNs)) }

        val clampedExp = if (allowedExpRange != null) {
            exposureNs.coerceIn(allowedExpRange.first, allowedExpRange.last)
        } else {
            exposureNs.coerceAtMost(maxFrameExpNs)
        }
        val seededIso = if (current.aeMode != ExposureMode.MANUAL) {
            val baseIso = state.telemetry.iso ?: current.iso ?: ManualControls.DEFAULT_ISO
            if (isoRange != null) baseIso.coerceIn(isoRange.first, isoRange.last) else baseIso
        } else {
            val baseIso = current.iso ?: state.telemetry.iso ?: ManualControls.DEFAULT_ISO
            if (isoRange != null) baseIso.coerceIn(isoRange.first, isoRange.last) else baseIso
        }

        applyManualControls(
            current.copy(
                aeMode = ExposureMode.MANUAL,
                iso = seededIso,
                exposureTimeNs = clampedExp,
            )
        )
    }

    fun setFocusMode(mode: FocusMode) {
        val state = _uiState.value
        val caps = state.activeCapabilities
        if (mode != FocusMode.AUTO && caps?.supportsManualFocus != true) return
        val normalizedMode = if (mode == FocusMode.MANUAL) FocusMode.MANUAL else FocusMode.AUTO

        val current = state.settings.manualControls
        val maxFocus = caps?.minimumFocusDistance ?: 0f

        val seededFocus = if (normalizedMode == FocusMode.MANUAL && current.afMode == FocusMode.AUTO) {
            (state.telemetry.focusDistance ?: current.focusDistance).coerceIn(0f, maxFocus)
        } else {
            current.focusDistance.coerceIn(0f, maxFocus)
        }
        if (normalizedMode == FocusMode.AUTO) {
            clearTapFocusLock()
        } else {
            tapReticleJob?.cancel()
            _uiState.update { it.copy(tapFocusNormalized = null, isTapFocusLocked = false) }
        }
        applyManualControls(
            current.copy(afMode = normalizedMode, focusDistance = seededFocus),
            immediate = true,
        )
    }

    fun onTapToFocus(normX: Float, normY: Float) {
        val state = _uiState.value
        if (state.settings.manualControls.afMode != FocusMode.AUTO) return
        if (state.activeCapabilities?.supportsTapToFocus != true) return

        val clampedX = normX.coerceIn(0f, 1f)
        val clampedY = normY.coerceIn(0f, 1f)
        tapReticleJob?.cancel()
        _uiState.update {
            it.copy(
                tapFocusNormalized = clampedX to clampedY,
                isTapFocusLocked = true,
            )
        }
        cameraRepository.triggerTapToFocus(clampedX, clampedY, state.displayRotationDegrees)
    }

    fun clearTapFocusLock() {
        tapReticleJob?.cancel()
        _uiState.update {
            it.copy(
                tapFocusNormalized = null,
                isTapFocusLocked = false,
            )
        }
        cameraRepository.clearTapToFocusLock()
    }

    fun setManualFocusDistance(distance: Float) {
        val state = _uiState.value
        val caps = state.activeCapabilities ?: return
        if (!caps.supportsManualFocus) return
        val maxFocus = caps.minimumFocusDistance ?: return
        val clamped = distance.coerceIn(0f, maxFocus)
        val current = state.settings.manualControls
        applyManualControls(current.copy(afMode = FocusMode.MANUAL, focusDistance = clamped))
    }

    fun commitManualControls() {
        val pending = pendingManualControls ?: return
        pendingManualJob?.cancel()
        pendingManualJob = null
        pendingManualControls = null
        lastManualDispatchMs = monotonicMs()
        settingsRepository.save(_uiState.value.settings)
        cameraRepository.updateManualControls(pending)
    }

    private fun applyManualControls(controls: ManualControls, immediate: Boolean = false) {
        val nextSettings = _uiState.value.settings.copy(manualControls = controls)
        _uiState.update { it.copy(settings = nextSettings) }

        if (immediate) {
            pendingManualJob?.cancel()
            pendingManualJob = null
            pendingManualControls = null
            lastManualDispatchMs = monotonicMs()
            settingsRepository.save(nextSettings)
            cameraRepository.updateManualControls(controls)
            return
        }

        pendingManualControls = controls
        val now = monotonicMs()
        if (now - lastManualDispatchMs >= SLIDER_DISPATCH_INTERVAL_MS) {
            pendingManualJob?.cancel()
            pendingManualJob = null
            pendingManualControls = null
            lastManualDispatchMs = now
            settingsRepository.save(nextSettings)
            cameraRepository.updateManualControls(controls)
            return
        }
        if (pendingManualJob?.isActive == true) return
        pendingManualJob = viewModelScope.launch {
            delay(SLIDER_DISPATCH_INTERVAL_MS)
            val flush = pendingManualControls ?: return@launch
            pendingManualControls = null
            lastManualDispatchMs = monotonicMs()
            settingsRepository.save(_uiState.value.settings)
            cameraRepository.updateManualControls(flush)
        }
    }

    private fun showSavedBanner(text: String) {
        bannerClearJob?.cancel()
        _uiState.update { it.copy(savedBannerText = text) }
        bannerClearJob = viewModelScope.launch {
            delay(4_000L)
            _uiState.update { it.copy(savedBannerText = null) }
        }
    }

    fun surfaceAudioPermissionFailure(permanentlyDenied: Boolean) {
        val msg = if (permanentlyDenied) {
            "Microphone permission is permanently denied. Enable Microphone access in Settings to record audio."
        } else {
            "Microphone permission is required to record 48 kHz AAC audio."
        }
        _uiState.update {
            it.copy(
                failure = AppFailure("AUDIO_PERMISSION_DENIED", msg),
            )
        }
    }

    override fun onCleared() {
        pendingLogJob?.cancel()
        pendingManualJob?.cancel()
        pendingZoomJob?.cancel()
        cameraRepository.release()
        super.onCleared()
    }

    private companion object {
        const val SLIDER_DISPATCH_INTERVAL_MS = 66L // ~15 updates/sec max during slider drags
    }
}
