package com.example.logcam.data.camera

data class SensorFrameStats(
    val previewFps: Float = 0f,
    val lastFrameGapMs: Float = 0f,
    val maxFrameGapMs: Float = 0f,
    val droppedFrames: Int = 0,
    val expectedFps: Int = 30,
)

/**
 * Lock-free, zero-allocation rolling tracker for Camera2 CaptureResult.SENSOR_TIMESTAMP gaps.
 * Counts a dropped frame whenever the inter-frame gap exceeds 1.5 expected frame durations.
 */
class SensorTimestampTracker(
    windowSize: Int = 30,
) {
    private val safeWindow = windowSize.coerceAtLeast(1)
    private val gapsNs = LongArray(safeWindow)
    private var gapCursor = 0
    private var gapCount = 0
    private var gapSumNs = 0L

    private var prevTimestampNs = 0L
    private var lastGapNs = 0L
    private var maxGapNs = 0L
    private var droppedCount = 0
    private var currentExpectedFps = 30

    fun recordFrame(sensorTimestampNs: Long, expectedFps: Int) {
        val safeFps = expectedFps.coerceAtLeast(1)
        currentExpectedFps = safeFps
        if (sensorTimestampNs <= 0L) return

        val prev = prevTimestampNs
        prevTimestampNs = sensorTimestampNs
        if (prev <= 0L) return

        val gapNs = sensorTimestampNs - prev
        if (gapNs <= 0L) return

        val expectedFrameNs = 1_000_000_000L / safeFps.toLong()
        val dropThresholdNs = expectedFrameNs + (expectedFrameNs / 2L)
        if (gapNs > dropThresholdNs) {
            droppedCount++
        }

        lastGapNs = gapNs
        if (gapNs > maxGapNs) {
            maxGapNs = gapNs
        }

        if (gapCount == safeWindow) {
            gapSumNs -= gapsNs[gapCursor]
        } else {
            gapCount++
        }
        gapsNs[gapCursor] = gapNs
        gapSumNs += gapNs
        gapCursor = (gapCursor + 1) % safeWindow
    }

    fun snapshot(): SensorFrameStats {
        val fps = if (gapCount > 0 && gapSumNs > 0L) {
            (gapCount.toDouble() * 1_000_000_000.0 / gapSumNs.toDouble()).toFloat()
        } else {
            0f
        }
        return SensorFrameStats(
            previewFps = fps,
            lastFrameGapMs = lastGapNs / 1_000_000f,
            maxFrameGapMs = maxGapNs / 1_000_000f,
            droppedFrames = droppedCount,
            expectedFps = currentExpectedFps,
        )
    }

    fun reset() {
        prevTimestampNs = 0L
        lastGapNs = 0L
        maxGapNs = 0L
        droppedCount = 0
        gapCursor = 0
        gapCount = 0
        gapSumNs = 0L
        gapsNs.fill(0L)
    }
}
