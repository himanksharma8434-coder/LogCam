package com.example.logcam.domain.model

enum class RecordingPhase {
    IDLE,
    STARTING,
    RECORDING,
    STOPPING,
}

data class RecordingStatus(
    val phase: RecordingPhase = RecordingPhase.IDLE,
    val elapsedMs: Long = 0L,
    val droppedFrames: Int = 0,
    val lastSavedDisplayName: String? = null,
) {
    val isRecording: Boolean
        get() = phase == RecordingPhase.RECORDING

    val isBusy: Boolean
        get() = phase == RecordingPhase.STARTING || phase == RecordingPhase.STOPPING
}
