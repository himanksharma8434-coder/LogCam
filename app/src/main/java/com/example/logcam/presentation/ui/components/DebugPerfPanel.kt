package com.example.logcam.presentation.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.logcam.domain.model.DebugPerfMetrics
import com.example.logcam.presentation.ui.theme.LogCamColors
import java.util.Locale

@Composable
fun DebugPerfPanel(
    metrics: DebugPerfMetrics,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(true) }

    val fpsColor = when {
        metrics.previewFps <= 0f -> Color(0xFF9CA3AF)
        metrics.previewFps < metrics.expectedFps - 3f -> LogCamColors.RecordRed
        metrics.previewFps < metrics.expectedFps - 1f -> LogCamColors.AmberBright
        else -> Color(0xFF34D399)
    }
    val dropColor = if (metrics.sensorDroppedFrames > 0) LogCamColors.RecordRed else Color(0xFF34D399)
    val thermalColor = when (metrics.thermalStatusCode) {
        0 -> Color(0xFF34D399)
        1 -> LogCamColors.AmberBright
        2, 3, 4, 5, 6 -> LogCamColors.RecordRed
        else -> Color(0xFF9CA3AF)
    }
    val uiColor = when {
        metrics.uiTotalFrames == 0 -> Color(0xFF9CA3AF)
        metrics.uiSlowFramePct > 5f -> LogCamColors.RecordRed
        metrics.uiSlowFramePct > 1f -> LogCamColors.AmberBright
        else -> Color(0xFF34D399)
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xD90A0D12))
            .border(0.8.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(10.dp))
            .blockPreviewPassThrough()
            .clickable { expanded = !expanded }
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "DBG PERF",
                color = LogCamColors.AmberBright,
                fontFamily = FontFamily.Monospace,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = String.format(Locale.US, "%.1ffps · %s", metrics.previewFps, metrics.thermalStatusLabel),
                color = fpsColor,
                fontFamily = FontFamily.Monospace,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = if (expanded) "▾" else "▸",
                color = Color.White.copy(alpha = 0.7f),
                fontFamily = FontFamily.Monospace,
                fontSize = 8.5.sp,
            )
        }

        if (expanded) {
            PerfRow(
                label = "CAM",
                value = String.format(
                    Locale.US,
                    "%.1f/%d fps · gap %.1f/%.1fms",
                    metrics.previewFps,
                    metrics.expectedFps,
                    metrics.lastFrameGapMs,
                    metrics.maxFrameGapMs,
                ),
                valueColor = fpsColor,
            )
            PerfRow(
                label = "DROP",
                value = "${metrics.sensorDroppedFrames} (>1.5x sensor gap)",
                valueColor = dropColor,
            )
            PerfRow(
                label = "MUX",
                value = String.format(
                    Locale.US,
                    "Q %d · %.2f / avg %.2f / max %.2fms",
                    metrics.encoderQueueDepth,
                    metrics.lastMuxerWriteMs,
                    metrics.avgMuxerWriteMs,
                    metrics.maxMuxerWriteMs,
                ),
                valueColor = Color.White,
            )
            PerfRow(
                label = "THERM",
                value = "${metrics.thermalStatusLabel} (${metrics.thermalStatusCode})",
                valueColor = thermalColor,
            )
            PerfRow(
                label = "UI FT",
                value = String.format(
                    Locale.US,
                    "%.1f / p95 %.1fms (%.1f%% slow)",
                    metrics.uiAvgFrameMs,
                    metrics.uiP95FrameMs,
                    metrics.uiSlowFramePct,
                ),
                valueColor = uiColor,
            )
        }
    }
}

@Composable
private fun PerfRow(
    label: String,
    value: String,
    valueColor: Color,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = label.padEnd(5),
            color = Color(0xFF9CA3AF),
            fontFamily = FontFamily.Monospace,
            fontSize = 8.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = value,
            color = valueColor,
            fontFamily = FontFamily.Monospace,
            fontSize = 8.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
