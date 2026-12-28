package com.example.logcam.domain.model

enum class ThermalState(
    val code: Int,
    val label: String,
) {
    NORMAL(0, "NONE"),
    LIGHT(1, "LIGHT"),
    MODERATE(2, "MODERATE"),
    SEVERE(3, "SEVERE"),
    CRITICAL(4, "CRITICAL"),
    ;

    val shouldReducePreviewLoad: Boolean
        get() = ordinal >= MODERATE.ordinal

    val shouldWarnUser: Boolean
        get() = ordinal >= SEVERE.ordinal

    val shouldEmergencyFinalizeRecording: Boolean
        get() = ordinal >= CRITICAL.ordinal

    companion object {
        fun fromPowerManagerStatus(status: Int): ThermalState = when {
            status >= 4 -> CRITICAL
            status == 3 -> SEVERE
            status == 2 -> MODERATE
            status == 1 -> LIGHT
            else -> NORMAL
        }
    }
}
