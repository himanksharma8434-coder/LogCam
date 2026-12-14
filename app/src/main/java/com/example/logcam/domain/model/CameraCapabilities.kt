package com.example.logcam.domain.model

import android.util.Size

data class ActiveArrayBounds(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
)

data class VideoProfileKey(
    val width: Int,
    val height: Int,
    val fps: Int,
) {
    companion object {
        val UHD_4K_30 = VideoProfileKey(3840, 2160, 30)
        val FHD_1080_30 = VideoProfileKey(1920, 1080, 30)
    }
}

data class VideoProfileCapability(
    val width: Int,
    val height: Int,
    val fps: Int,
    val targetBitrateBps: Int,
    val minBitrateBps: Int,
    val maxBitrateBps: Int,
    val encoderName: String,
    val supportsMainProfile8Bit: Boolean,
    val supportsVbrBitrateMode: Boolean = false,
) {
    val key: VideoProfileKey
        get() = VideoProfileKey(width, height, fps)

    val label: String
        get() = when {
            width >= 3840 -> "4K$fps"
            height >= 1080 -> "1080p$fps"
            else -> "${height}p$fps"
        }

    val estimatedMbPerMinute: Int
        get() = ((targetBitrateBps.toDouble() * 60.0) / (8.0 * 1024.0 * 1024.0)).toInt()
}

data class AudioEncoderCapability(
    val encoderName: String,
    val sampleRateHz: Int,
    val targetBitrateBps: Int,
    val minBitrateBps: Int,
    val maxBitrateBps: Int,
    val maxInputChannelCount: Int,
)

data class CameraCapabilities(
    val cameraId: String,
    val facing: CameraFacing,
    val hardwareLevel: String,
    val previewSize: Size,
    val sensorOrientation: Int,
    val timestampSourceRealtime: Boolean,
    val activeArrayBounds: ActiveArrayBounds?,
    val maxAfRegions: Int,
    val supportsToneCurve: Boolean,
    val maxCurvePoints: Int,
    val supportsEdgeOff: Boolean,
    val supportsNoiseReductionOff: Boolean,
    val supportsVideoStabilizationOff: Boolean,
    val supportsManualSensor: Boolean,
    val supportsManualPostProcessing: Boolean,
    val supportsManualExposure: Boolean,
    val aeLockAvailable: Boolean,
    val aeCompensationRange: IntRange?,
    val aeCompensationStepEv: Float,
    val isoRange: IntRange?,
    val exposureTimeRangeNs: LongRange?,
    val maxFrameDurationNs: Long?,
    val availableWhiteBalanceModes: List<WhiteBalanceMode>,
    val awbLockAvailable: Boolean,
    val supportsManualFocus: Boolean,
    val minimumFocusDistance: Float?,
    val focalLengthMm: Float? = null,
    val sensorPhysicalWidthMm: Float? = null,
    val zoomRatioRange: ClosedFloatingPointRange<Float> = 1f..1f,
    val usesControlZoomRatio: Boolean = false,
    val isLogicalMultiCamera: Boolean = false,
    val physicalLensCount: Int = 1,
    val opticalTelephotoCameraId: String? = null,
    val opticalTelephotoFocalLengthMm: Float? = null,
    val supportedVideoProfiles: List<VideoProfileCapability>,
    val audioCapability: AudioEncoderCapability?,
) {
    val minZoomRatio: Float
        get() = zoomRatioRange.start

    val maxZoomRatio: Float
        get() = zoomRatioRange.endInclusive

    val supportsZoom2x: Boolean
        get() = zoomRatioRange.endInclusive >= 2.0f || opticalTelephotoCameraId != null

    val maxManualZoomRatio: Float
        get() {
            val teleFloor = if (opticalTelephotoCameraId != null) 2.0f else 1.0f
            val deviceMax = maxOf(zoomRatioRange.endInclusive, teleFloor)
            return minOf(MAX_MANUAL_ZOOM_CAP, deviceMax).coerceAtLeast(minZoomRatio)
        }

    val supportsManualZoom: Boolean
        get() = maxManualZoomRatio > minZoomRatio + 0.05f

    val hasAccessibleOptical2x: Boolean
        get() = opticalTelephotoCameraId != null ||
            (isLogicalMultiCamera && physicalLensCount > 1 && supportsZoom2x)

    companion object {
        const val MAX_MANUAL_ZOOM_CAP = 6.0f
    }

    val supportsManualWhiteBalance: Boolean
        get() = availableWhiteBalanceModes.contains(WhiteBalanceMode.MANUAL)

    val supportsEvCompensation: Boolean
        get() = aeCompensationRange != null &&
            aeCompensationRange.first < aeCompensationRange.last &&
            aeCompensationStepEv > 0f

    val supportsTapToFocus: Boolean
        get() = maxAfRegions > 0 && activeArrayBounds != null

    fun profileFor(width: Int, height: Int, fps: Int): VideoProfileCapability? =
        supportedVideoProfiles.firstOrNull {
            it.width == width && it.height == height && it.fps == fps
        }

    fun resolveVideoProfile(preferred: VideoProfileKey?): VideoProfileCapability? {
        if (preferred != null) {
            profileFor(preferred.width, preferred.height, preferred.fps)?.let { return it }
        }
        return supportedVideoProfiles.firstOrNull()
    }
}
