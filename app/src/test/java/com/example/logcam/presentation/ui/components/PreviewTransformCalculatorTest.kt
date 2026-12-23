package com.example.logcam.presentation.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewTransformCalculatorTest {

    @Test
    fun rotationAngleForDisplay_matchesCamera2LandscapeTransform() {
        assertEquals(-90f, PreviewTransformCalculator.rotationAngleForDisplay(90), 1e-4f)
        assertEquals(90f, PreviewTransformCalculator.rotationAngleForDisplay(270), 1e-4f)
        assertEquals(180f, PreviewTransformCalculator.rotationAngleForDisplay(180), 1e-4f)
        assertEquals(0f, PreviewTransformCalculator.rotationAngleForDisplay(0), 1e-4f)
        assertEquals(180f, PreviewTransformCalculator.rotationAngleForDisplay(0, sensorOrientation = 180), 1e-4f)
        assertEquals(0f, PreviewTransformCalculator.rotationAngleForDisplay(180, sensorOrientation = 180), 1e-4f)
    }

    @Test
    fun computeDisplayAspectRatio_returnsSixteenNineInLandscapeForBackAndFrontSensors() {
        val backLandscape90 = PreviewTransformCalculator.computeDisplayAspectRatio(
            previewWidth = 1920,
            previewHeight = 1080,
            sensorOrientation = 90,
            displayRotationDegrees = 90,
        )
        val frontLandscape270 = PreviewTransformCalculator.computeDisplayAspectRatio(
            previewWidth = 1920,
            previewHeight = 1080,
            sensorOrientation = 270,
            displayRotationDegrees = 270,
        )

        assertEquals(16f / 9f, backLandscape90, 1e-4f)
        assertEquals(16f / 9f, frontLandscape270, 1e-4f)
    }

    @Test
    fun computeDisplayAspectRatio_handlesFullFourThirdsAndSquareRatios() {
        assertEquals(
            2320f / 1044f,
            PreviewTransformCalculator.computeDisplayAspectRatio(2320, 1044, sensorOrientation = 90, displayRotationDegrees = 90),
            1e-4f,
        )
        assertEquals(
            4f / 3f,
            PreviewTransformCalculator.computeDisplayAspectRatio(1920, 1440, sensorOrientation = 90, displayRotationDegrees = 90),
            1e-4f,
        )
        assertEquals(
            1f,
            PreviewTransformCalculator.computeDisplayAspectRatio(1440, 1440, sensorOrientation = 90, displayRotationDegrees = 90),
            1e-4f,
        )
    }
}
