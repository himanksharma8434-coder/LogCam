package com.example.logcam.core.error

enum class FailureFallbackAction {
    DISABLE_LOG_STANDARD,
    SWITCH_VIDEO_PROFILE,
    ENABLE_AUDIO_44K_FALLBACK,
    RETRY_RELAXED_CODEC,
}

data class AppFailure(
    val code: String,
    val message: String,
    val fallbackAction: FailureFallbackAction? = null,
    val fallbackActionLabel: String? = null,
)
