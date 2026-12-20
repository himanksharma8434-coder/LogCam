package com.example.logcam.domain.repository

import com.example.logcam.domain.model.CameraSettings

interface SettingsRepository {
    fun load(): CameraSettings
    fun save(settings: CameraSettings)
}
