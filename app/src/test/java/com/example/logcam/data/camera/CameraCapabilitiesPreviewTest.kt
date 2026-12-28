package com.example.logcam.data.camera

import com.example.logcam.domain.model.RecordingAspectRatio
import org.junit.Assert.assertEquals
import org.junit.Test

class CameraCapabilitiesPreviewTest {

    @Test
    fun `never selects 4K or oversized square preview streams across all aspect ratios`() {
        val available = listOf(
            3840 to 2160,
            1920 to 1080,
            1280 to 720,
            2320 to 1044,
            1920 to 1440,
            1440 to 1080,
            1920 to 1920,
            1440 to 1440,
            1080 to 1080,
        )

        assertEquals(
            1920 to 1080,
            CameraCapabilitiesInspector.selectBestPreviewDims(available, RecordingAspectRatio.RATIO_16_9),
        )
        assertEquals(
            1440 to 1080,
            CameraCapabilitiesInspector.selectBestPreviewDims(available, RecordingAspectRatio.RATIO_4_3),
        )
        assertEquals(
            1080 to 1080,
            CameraCapabilitiesInspector.selectBestPreviewDims(available, RecordingAspectRatio.RATIO_1_1),
        )
        assertEquals(
            2320 to 1044,
            CameraCapabilitiesInspector.selectBestPreviewDims(available, RecordingAspectRatio.RATIO_FULL),
        )
    }
}
