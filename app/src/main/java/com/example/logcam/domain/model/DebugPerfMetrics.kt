package com.example.logcam.domain.model

import android.os.Build

data class DebugPerfMetrics(
    val previewFps: Float = 0f,
    val lastFrameGapMs: Float = 0f,
    val maxFrameGapMs: Float = 0f,
    val sensorDroppedFrames: Int = 0,
    val expectedFps: Int = 30,
    val encoderQueueDepth: Int = 0,
    val lastMuxerWriteMs: Float = 0f,
    val avgMuxerWriteMs: Float = 0f,
    val maxMuxerWriteMs: Float = 0f,
    val thermalStatusCode: Int = -1,
    val thermalStatusLabel: String = "N/A",
    val uiLastFrameMs: Float = 0f,
    val uiAvgFrameMs: Float = 0f,
    val uiP95FrameMs: Float = 0f,
    val uiSlowFramePct: Float = 0f,
    val uiTotalFrames: Int = 0,
) {
    companion object {
        fun formatThermalStatus(
            status: Int,
            sdkInt: Int = Build.VERSION.SDK_INT,
        ): String {
            if (sdkInt < Build.VERSION_CODES.Q) return "API<29"
            return when (status) {
                0 -> "NONE"
                1 -> "LIGHT"
                2 -> "MODERATE"
                3 -> "SEVERE"
                4 -> "CRITICAL"
                5 -> "EMERG"
                6 -> "SHUTDOWN"
                else -> "UNKNOWN($status)"
            }
        }
    }
}
