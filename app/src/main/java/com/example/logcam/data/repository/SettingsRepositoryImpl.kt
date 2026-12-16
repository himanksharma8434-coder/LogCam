package com.example.logcam.data.repository

import com.example.logcam.data.local.LocalSettingsStorage
import com.example.logcam.domain.model.CameraSettings
import com.example.logcam.domain.repository.SettingsRepository

class SettingsRepositoryImpl(
    private val storage: LocalSettingsStorage,
) : SettingsRepository {
    override fun load(): CameraSettings = storage.load()

    override fun save(settings: CameraSettings) = storage.save(settings)
}
