package com.example.logcam.data.camera

import com.example.logcam.domain.model.ActiveArrayBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeteringGeometryTest {

    @Test
    fun tapToSensorPoint_mapsLandscapeRotationsAccuratelyForBackCamera() {
        // Back camera (sensor 90) in standard landscape (display 90): relative = 0 deg -> identity.
        val (sx90, sy90) = MeteringGeometry.tapToSensorPoint(
            normX = 0.25f,
            normY = 0.75f,
            sensorOrientation = 90,
            displayRotationDegrees = 90,
            isFrontCamera = false,
        )
        assertEquals(0.25f, sx90, 1e-4f)
        assertEquals(0.75f, sy90, 1e-4f)

        // Back camera (sensor 90) in reverse landscape (display 270): relative = 180 deg -> inverted.
        val (sx270, sy270) = MeteringGeometry.tapToSensorPoint(
            normX = 0.25f,
            normY = 0.75f,
            sensorOrientation = 90,
            displayRotationDegrees = 270,
            isFrontCamera = false,
        )
        assertEquals(0.75f, sx270, 1e-4f)
        assertEquals(0.25f, sy270, 1e-4f)
    }

    @Test
    fun computeAfMeteringBox_staysWithinActiveArrayBounds() {
        val bounds = ActiveArrayBounds(left = 0, top = 0, width = 4000, height = 3000)
        val edgeBox = MeteringGeometry.computeAfMeteringBox(
            normX = 0.99f,
            normY = 0.99f,
            bounds = bounds,
            sensorOrientation = 90,
            displayRotationDegrees = 90,
            isFrontCamera = false,
        )
        assertTrue(edgeBox.x >= 0)
        assertTrue(edgeBox.y >= 0)
        assertTrue(edgeBox.x + edgeBox.width <= bounds.width)
        assertTrue(edgeBox.y + edgeBox.height <= bounds.height)
    }
}
