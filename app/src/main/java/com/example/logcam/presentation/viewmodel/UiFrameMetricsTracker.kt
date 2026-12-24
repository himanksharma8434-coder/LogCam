package com.example.logcam.presentation.viewmodel

import kotlin.math.ceil

data class UiFrameStats(
    val lastFrameMs: Float = 0f,
    val avgFrameMs: Float = 0f,
    val p95FrameMs: Float = 0f,
    val slowFramePct: Float = 0f,
    val totalFrames: Int = 0,
)

/**
 * Tracks Android FrameMetrics total durations over a bounded rolling window without allocating
 * per-frame objects during active capture/UI rendering.
 */
class UiFrameMetricsTracker(
    windowSize: Int = 120,
    private val slowThresholdNs: Long = 16_666_667L,
) {
    private val safeWindow = windowSize.coerceAtLeast(1)
    private val windowNs = LongArray(safeWindow)
    private val scratchSorted = LongArray(safeWindow)
    private var cursor = 0
    private var count = 0
    private var sumNs = 0L
    private var slowCount = 0
    private var totalFrames = 0
    private var lastFrameNs = 0L

    @Synchronized
    fun recordFrameDurationNs(durationNs: Long) {
        if (durationNs <= 0L) return
        lastFrameNs = durationNs
        totalFrames++

        if (count == safeWindow) {
            val evicted = windowNs[cursor]
            sumNs -= evicted
            if (evicted > slowThresholdNs) slowCount--
        } else {
            count++
        }
        windowNs[cursor] = durationNs
        sumNs += durationNs
        if (durationNs > slowThresholdNs) slowCount++
        cursor = (cursor + 1) % safeWindow
    }

    @Synchronized
    fun snapshot(): UiFrameStats {
        if (count == 0) return UiFrameStats()
        for (i in 0 until count) {
            scratchSorted[i] = windowNs[i]
        }
        java.util.Arrays.sort(scratchSorted, 0, count)
        val p95Idx = (ceil(0.95 * count).toInt() - 1).coerceIn(0, count - 1)
        val avgMs = (sumNs.toDouble() / count.toDouble() / 1_000_000.0).toFloat()
        val p95Ms = scratchSorted[p95Idx] / 1_000_000f
        val slowPct = (slowCount.toFloat() * 100f) / count.toFloat()
        return UiFrameStats(
            lastFrameMs = lastFrameNs / 1_000_000f,
            avgFrameMs = avgMs,
            p95FrameMs = p95Ms,
            slowFramePct = slowPct,
            totalFrames = totalFrames,
        )
    }

    @Synchronized
    fun reset() {
        cursor = 0
        count = 0
        sumNs = 0L
        slowCount = 0
        totalFrames = 0
        lastFrameNs = 0L
        windowNs.fill(0L)
    }
}
