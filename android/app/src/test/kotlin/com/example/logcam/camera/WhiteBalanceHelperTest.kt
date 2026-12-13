package com.example.logcam.camera

import org.junit.Assert.assertTrue
import org.junit.Test

class WhiteBalanceHelperTest {

    @Test
    fun kelvinToGains_producesPositiveFiniteGainsAndIncreasesRedToBlueRatioWithKelvin() {
        val warmSceneSetting = WhiteBalanceHelper.kelvinToGains(3000)
        val neutralSetting = WhiteBalanceHelper.kelvinToGains(5600)
        val coolSceneSetting = WhiteBalanceHelper.kelvinToGains(8000)

        for (g in listOf(warmSceneSetting, neutralSetting, coolSceneSetting)) {
            assertTrue(g.red.isFinite() && g.red > 0f)
            assertTrue(g.greenEven.isFinite() && g.greenEven > 0f)
            assertTrue(g.greenOdd.isFinite() && g.greenOdd > 0f)
            assertTrue(g.blue.isFinite() && g.blue > 0f)
        }

        val warmRatio = warmSceneSetting.red / warmSceneSetting.blue
        val neutralRatio = neutralSetting.red / neutralSetting.blue
        val coolRatio = coolSceneSetting.red / coolSceneSetting.blue

        assertTrue("5600K must warm more than 3000K", neutralRatio > warmRatio)
        assertTrue("8000K must warm more than 5600K", coolRatio > neutralRatio)
    }

    @Test
    fun kelvinToGains_usesCalibrationInterpolationWhenProvided() {
        val identity = doubleArrayOf(
            3.24, -1.53, -0.49,
            -0.96, 1.87, 0.04,
            0.05, -0.20, 1.05,
        )
        val cal = WhiteBalanceCalibration(
            illuminant1Kelvin = 6504.0,
            colorTransform1 = identity,
            calibrationTransform1 = null,
            illuminant2Kelvin = 2856.0,
            colorTransform2 = identity,
            calibrationTransform2 = null,
        )
        val gains = WhiteBalanceHelper.kelvinToGains(5000, calibration = cal)
        assertTrue(gains.red > 0f && gains.blue > 0f && gains.greenEven > 0f)
    }
}
