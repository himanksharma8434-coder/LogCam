package com.example.logcam.domain.model

enum class ExposureMode(val wireValue: String, val label: String) {
    AUTO("auto", "AUTO"),
    LOCK("lock", "LOCK"),
    MANUAL("manual", "MANUAL");

    companion object {
        fun fromWire(value: String?): ExposureMode =
            entries.firstOrNull { it.wireValue == value } ?: AUTO
    }
}

enum class WhiteBalanceMode(val wireValue: String, val label: String) {
    AUTO("auto", "AUTO"),
    LOCK("lock", "LOCK"),
    DAYLIGHT("daylight", "DAYLIGHT"),
    CLOUDY("cloudy", "CLOUDY"),
    SHADE("shade", "SHADE"),
    INCANDESCENT("incandescent", "TUNGSTEN"),
    FLUORESCENT("fluorescent", "FLUO"),
    WARM_FLUORESCENT("warmFluorescent", "WARM FL"),
    TWILIGHT("twilight", "TWILIGHT"),
    MANUAL("manual", "MANUAL");

    companion object {
        fun fromWire(value: String?): WhiteBalanceMode =
            entries.firstOrNull { it.wireValue == value } ?: AUTO
    }
}

enum class FocusMode(val wireValue: String, val label: String) {
    AUTO("auto", "AUTO"),
    LOCK("lock", "LOCK"),
    MANUAL("manual", "MANUAL");

    companion object {
        fun fromWire(value: String?): FocusMode =
            entries.firstOrNull { it.wireValue == value } ?: AUTO
    }
}

data class ManualControls(
    val aeMode: ExposureMode = ExposureMode.AUTO,
    val evCompensationIndex: Int = 0,
    val iso: Int? = null,
    val exposureTimeNs: Long = DEFAULT_SHUTTER_NS_30FPS,
    val awbMode: WhiteBalanceMode = WhiteBalanceMode.AUTO,
    val wbKelvin: Int = DEFAULT_KELVIN,
    val wbTint: Float = 0f,
    val afMode: FocusMode = FocusMode.AUTO,
    val focusDistance: Float = 0f,
) {
    companion object {
        const val DEFAULT_SHUTTER_NS_30FPS: Long = 16_666_667L // 1/60s at 30 fps
        const val DEFAULT_ISO: Int = 400
        const val DEFAULT_KELVIN: Int = 5600
        const val MIN_KELVIN: Int = 2500
        const val MAX_KELVIN: Int = 9500
    }
}
