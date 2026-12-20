package com.example.logcam.domain.model

data class CameraSettings(
    val facing: CameraFacing = CameraFacing.BACK,
    val logEnabled: Boolean = true,
    val logStrength: Float = DEFAULT_STRENGTH,
    val zoomRatio: Float = DEFAULT_ZOOM_RATIO,
    val preferredVideoProfile: VideoProfileKey = VideoProfileKey.UHD_4K_30,
    val allowCompatibilityFallback: Boolean = false,
    val manualControls: ManualControls = ManualControls(),
) {
    companion object {
        const val DEFAULT_STRENGTH = 0.5f
        const val DEFAULT_ZOOM_RATIO = 1.0f
    }
}
