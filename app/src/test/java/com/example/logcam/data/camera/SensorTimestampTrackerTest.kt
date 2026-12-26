package com.example.logcam.data.camera

import android.os.Build
import com.example.logcam.domain.model.DebugPerfMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorTimestampTrackerTest {

    @Test
    fun `steady 30fps timestamps report ~30 fps and zero drops`() {
        val tracker = SensorTimestampTracker(windowSize = 30)
        val intervalNs = 33_333_333L
        var ts = 1_000_000_000L
        for (i in 0 until 20) {
            tracker.recordFrame(ts, expectedFps = 30)
            ts += intervalNs
        }
        val stats = tracker.snapshot()
        assertEquals(30.0f, stats.previewFps, 0.05f)
        assertEquals(33.33f, stats.lastFrameGapMs, 0.1f)
        assertEquals(33.33f, stats.maxFrameGapMs, 0.1f)
        assertEquals(0, stats.droppedFrames)
        assertEquals(30, stats.expectedFps)
    }

    @Test
    fun `gap greater than 1_5x expected frame duration increments droppedFrames`() {
        val tracker = SensorTimestampTracker(windowSize = 10)
        val expectedFps = 30
        val expectedNs = 1_000_000_000L / expectedFps
        val exactThresholdNs = expectedNs + expectedNs / 2L // 49_999_999L

        var ts = 10_000_000_000L
        tracker.recordFrame(ts, expectedFps)
        ts += exactThresholdNs // exactly 1.5x -> NOT dropped (> threshold)
        tracker.recordFrame(ts, expectedFps)
        assertEquals(0, tracker.snapshot().droppedFrames)

        ts += exactThresholdNs + 1L // strictly > 1.5x -> dropped
        tracker.recordFrame(ts, expectedFps)
        val stats = tracker.snapshot()
        assertEquals(1, stats.droppedFrames)
        assertTrue(stats.maxFrameGapMs >= 50f)
    }

    @Test
    fun `reset clears all accumulated stats`() {
        val tracker = SensorTimestampTracker(windowSize = 10)
        tracker.recordFrame(1_000_000_000L, expectedFps = 30)
        tracker.recordFrame(1_070_000_000L, expectedFps = 30)
        assertEquals(1, tracker.snapshot().droppedFrames)

        tracker.reset()
        val cleared = tracker.snapshot()
        assertEquals(0f, cleared.previewFps, 0.001f)
        assertEquals(0f, cleared.lastFrameGapMs, 0.001f)
        assertEquals(0f, cleared.maxFrameGapMs, 0.001f)
        assertEquals(0, cleared.droppedFrames)
    }

    @Test
    fun `formatThermalStatus maps API 29+ codes and handles pre-Q`() {
        assertEquals("API<29", DebugPerfMetrics.formatThermalStatus(0, Build.VERSION_CODES.P))
        assertEquals("NONE", DebugPerfMetrics.formatThermalStatus(0, Build.VERSION_CODES.Q))
        assertEquals("LIGHT", DebugPerfMetrics.formatThermalStatus(1, Build.VERSION_CODES.Q))
        assertEquals("MODERATE", DebugPerfMetrics.formatThermalStatus(2, Build.VERSION_CODES.Q))
        assertEquals("SEVERE", DebugPerfMetrics.formatThermalStatus(3, Build.VERSION_CODES.Q))
        assertEquals("CRITICAL", DebugPerfMetrics.formatThermalStatus(4, Build.VERSION_CODES.Q))
        assertEquals("EMERG", DebugPerfMetrics.formatThermalStatus(5, Build.VERSION_CODES.Q))
        assertEquals("SHUTDOWN", DebugPerfMetrics.formatThermalStatus(6, Build.VERSION_CODES.Q))
        assertEquals("UNKNOWN(99)", DebugPerfMetrics.formatThermalStatus(99, Build.VERSION_CODES.Q))
    }

    @Test
    fun `ignores non-positive or backwards timestamps and handles 60fps window wrap`() {
        val tracker = SensorTimestampTracker(windowSize = 4)
        val interval60Ns = 16_666_666L
        var ts = 5_000_000_000L

        tracker.recordFrame(0L, expectedFps = 60)
        tracker.recordFrame(-100L, expectedFps = 60)
        assertEquals(0f, tracker.snapshot().previewFps, 0.001f)

        // Seed one spike > 1.5x at 60fps (~25ms threshold), then wrap the 4-frame window cleanly
        tracker.recordFrame(ts, expectedFps = 60)
        ts += 30_000_000L
        tracker.recordFrame(ts, expectedFps = 60)
        // Out-of-order / duplicate timestamp must be ignored rather than corrupting avg FPS
        tracker.recordFrame(ts - 1_000_000L, expectedFps = 60)
        assertEquals(1, tracker.snapshot().droppedFrames)

        // Refill the 4-slot rolling buffer with steady 60fps intervals (reset monotonic cursor from ts - 1ms)
        ts += interval60Ns + 1_000_000L
        repeat(5) {
            tracker.recordFrame(ts, expectedFps = 60)
            ts += interval60Ns
        }
        val stats = tracker.snapshot()
        assertEquals(60.0f, stats.previewFps, 0.25f)
        assertEquals(60, stats.expectedFps)
        assertEquals(1, stats.droppedFrames)
    }
}
