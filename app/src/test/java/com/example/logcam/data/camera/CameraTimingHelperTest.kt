package com.example.logcam.data.camera

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraTimingHelperTest {

    @Test
    fun `clamps manual shutter to active frame duration at 30fps and 60fps`() {
        val sensorRange = 10_000L..1_000_000_000L // up to 1s hardware exposure

        val clamped30 = CameraTimingHelper.clampExposureForTargetFps(
            requestedExposureNs = 100_000_000L, // 1/10s requested (> 1/30s!)
            fps = 30,
            sensorExposureRangeNs = sensorRange,
            maxFrameDurationNs = 1_000_000_000L,
        )
        assertEquals(33_333_333L, clamped30.exposureTimeNs)
        assertEquals(33_333_333L, clamped30.frameDurationNs)

        val clamped60 = CameraTimingHelper.clampExposureForTargetFps(
            requestedExposureNs = 33_333_333L, // 1/30s requested at 60fps (> 1/60s!)
            fps = 60,
            sensorExposureRangeNs = sensorRange,
            maxFrameDurationNs = 1_000_000_000L,
        )
        assertEquals(16_666_666L, clamped60.exposureTimeNs)
        assertEquals(16_666_666L, clamped60.frameDurationNs)
    }

    @Test
    fun `preserves fast shutter speeds below frame duration and honors sensor bounds`() {
        val sensorRange = 20_000L..500_000_000L
        val fast = CameraTimingHelper.clampExposureForTargetFps(
            requestedExposureNs = 8_333_333L, // 1/120s
            fps = 30,
            sensorExposureRangeNs = sensorRange,
            maxFrameDurationNs = 500_000_000L,
        )
        assertEquals(8_333_333L, fast.exposureTimeNs)
        assertEquals(33_333_333L, fast.frameDurationNs)

        val tooShort = CameraTimingHelper.clampExposureForTargetFps(
            requestedExposureNs = 1_000L,
            fps = 30,
            sensorExposureRangeNs = sensorRange,
            maxFrameDurationNs = null,
        )
        assertEquals(20_000L, tooShort.exposureTimeNs)
        assertEquals(33_333_333L, tooShort.frameDurationNs)
    }
}
