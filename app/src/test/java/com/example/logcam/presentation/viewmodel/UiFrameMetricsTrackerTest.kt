package com.example.logcam.presentation.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Test

class UiFrameMetricsTrackerTest {

    @Test
    fun `computes avg p95 and slowFramePct accurately`() {
        val tracker = UiFrameMetricsTracker(windowSize = 20)
        // 19 frames at 10ms, 1 slow frame at 20ms -> 5% slow
        repeat(19) {
            tracker.recordFrameDurationNs(10_000_000L)
        }
        tracker.recordFrameDurationNs(20_000_000L)

        val stats = tracker.snapshot()
        assertEquals(20, stats.totalFrames)
        assertEquals(20.0f, stats.lastFrameMs, 0.01f)
        assertEquals(10.5f, stats.avgFrameMs, 0.05f)
        // p95 index for 20 items: ceil(0.95*20) - 1 = 19 - 1 = 18 -> 19th item = 10ms
        assertEquals(10.0f, stats.p95FrameMs, 0.05f)
        assertEquals(5.0f, stats.slowFramePct, 0.05f)
    }

    @Test
    fun `rolling window evicts old slow frames and recalculates slow percentage`() {
        val tracker = UiFrameMetricsTracker(windowSize = 4)
        repeat(2) { tracker.recordFrameDurationNs(25_000_000L) }
        repeat(2) { tracker.recordFrameDurationNs(8_000_000L) }
        assertEquals(50.0f, tracker.snapshot().slowFramePct, 0.01f)

        // Push 4 fast frames to evict the entire previous window
        repeat(4) { tracker.recordFrameDurationNs(8_000_000L) }
        val stats = tracker.snapshot()
        assertEquals(8, stats.totalFrames)
        assertEquals(0.0f, stats.slowFramePct, 0.01f)
        assertEquals(8.0f, stats.avgFrameMs, 0.01f)
        assertEquals(8.0f, stats.p95FrameMs, 0.01f)
    }

    @Test
    fun `reset clears frame window and totals`() {
        val tracker = UiFrameMetricsTracker(windowSize = 10)
        tracker.recordFrameDurationNs(22_000_000L)
        assertEquals(1, tracker.snapshot().totalFrames)

        tracker.reset()
        val stats = tracker.snapshot()
        assertEquals(0, stats.totalFrames)
        assertEquals(0f, stats.avgFrameMs, 0.001f)
        assertEquals(0f, stats.p95FrameMs, 0.001f)
        assertEquals(0f, stats.slowFramePct, 0.001f)
    }

    @Test
    fun `ignores non-positive durations and enforces strict slow frame boundary`() {
        val tracker = UiFrameMetricsTracker(windowSize = 10, slowThresholdNs = 16_666_667L)
        tracker.recordFrameDurationNs(0L)
        tracker.recordFrameDurationNs(-5_000_000L)
        assertEquals(0, tracker.snapshot().totalFrames)

        tracker.recordFrameDurationNs(16_666_667L) // exact boundary -> NOT slow (> threshold)
        assertEquals(0.0f, tracker.snapshot().slowFramePct, 0.01f)

        tracker.recordFrameDurationNs(16_666_668L) // strictly > threshold -> slow
        val stats = tracker.snapshot()
        assertEquals(2, stats.totalFrames)
        assertEquals(50.0f, stats.slowFramePct, 0.01f)
    }
}
