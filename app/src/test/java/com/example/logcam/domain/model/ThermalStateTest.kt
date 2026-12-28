package com.example.logcam.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalStateTest {

    @Test
    fun `maps PowerManager thermal status codes to actionable ThermalState tiers`() {
        assertEquals(ThermalState.NORMAL, ThermalState.fromPowerManagerStatus(0))
        assertEquals(ThermalState.LIGHT, ThermalState.fromPowerManagerStatus(1))
        assertEquals(ThermalState.MODERATE, ThermalState.fromPowerManagerStatus(2))
        assertEquals(ThermalState.SEVERE, ThermalState.fromPowerManagerStatus(3))
        assertEquals(ThermalState.CRITICAL, ThermalState.fromPowerManagerStatus(4))
        assertEquals(ThermalState.CRITICAL, ThermalState.fromPowerManagerStatus(5))

        assertFalse(ThermalState.LIGHT.shouldReducePreviewLoad)
        assertTrue(ThermalState.MODERATE.shouldReducePreviewLoad)
        assertFalse(ThermalState.MODERATE.shouldWarnUser)
        assertTrue(ThermalState.SEVERE.shouldWarnUser)
        assertFalse(ThermalState.SEVERE.shouldEmergencyFinalizeRecording)
        assertTrue(ThermalState.CRITICAL.shouldEmergencyFinalizeRecording)
    }
}
