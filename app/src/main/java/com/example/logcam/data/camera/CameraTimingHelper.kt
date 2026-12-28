package com.example.logcam.data.camera

/**
 * Timing helpers guaranteeing manual Camera2 exposure settings never stretch frame duration
 * beyond the active target frame interval.
 */
object CameraTimingHelper {

    data class ClampedManualTiming(
        val exposureTimeNs: Long,
        val frameDurationNs: Long,
    )

    fun maxExposureNsForFps(fps: Int): Long {
        val safeFps = fps.coerceAtLeast(1)
        return 1_000_000_000L / safeFps.toLong()
    }

    fun clampExposureForTargetFps(
        requestedExposureNs: Long,
        fps: Int,
        sensorExposureRangeNs: LongRange,
        maxFrameDurationNs: Long?,
    ): ClampedManualTiming {
        val targetFrameNs = maxExposureNsForFps(fps)
        val sensorMin = sensorExposureRangeNs.first.coerceAtLeast(1L)
        val sensorMax = sensorExposureRangeNs.last.coerceAtLeast(sensorMin)
        val allowedMax = maxOf(sensorMin, minOf(sensorMax, targetFrameNs))
        val clampedExposure = requestedExposureNs.coerceIn(sensorMin, allowedMax)
        val hwMaxFrame = maxFrameDurationNs ?: Long.MAX_VALUE
        val frameDuration = maxOf(targetFrameNs, clampedExposure).coerceAtMost(hwMaxFrame)
        return ClampedManualTiming(
            exposureTimeNs = clampedExposure,
            frameDurationNs = frameDuration,
        )
    }
}
