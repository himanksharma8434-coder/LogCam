package com.example.logcam.domain.model

data class CaptureTelemetry(
    val iso: Int? = null,
    val exposureTimeNs: Long? = null,
    val focusDistance: Float? = null,
    val aeState: String = "INACTIVE",
    val awbState: String = "INACTIVE",
    val afState: String = "INACTIVE",
    val kelvinEstimate: Int? = null,
)
