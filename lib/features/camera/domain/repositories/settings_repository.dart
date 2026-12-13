import '../entities/camera_settings.dart';

abstract interface class SettingsRepository {
  Future<CameraSettings> load();
  Future<void> save(CameraSettings settings);
}
