package com.example.logcam.domain.model

import android.hardware.camera2.CameraCharacteristics

enum class CameraFacing(val wireValue: String, val lensFacing: Int) {
    BACK("back", CameraCharacteristics.LENS_FACING_BACK),
    FRONT("front", CameraCharacteristics.LENS_FACING_FRONT);

    companion object {
        fun fromWire(value: String?): CameraFacing =
            entries.firstOrNull { it.wireValue == value } ?: BACK
    }
}
