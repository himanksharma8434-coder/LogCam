import 'package:shared_preferences/shared_preferences.dart';
import '../../domain/entities/camera_capabilities.dart';
import '../../domain/entities/camera_settings.dart';

class LocalSettingsDataSource {
  LocalSettingsDataSource(this._prefs);

  static const _keyFacing = 'logcam.facing';
  static const _keyLogEnabled = 'logcam.log_enabled';
  static const _keyLogStrength = 'logcam.log_strength';

  final SharedPreferences _prefs;

  CameraSettings load() {
    final facingRaw = _prefs.getString(_keyFacing);
    final logEnabled = _prefs.getBool(_keyLogEnabled) ?? true;
    final logStrength =
        (_prefs.getDouble(_keyLogStrength) ?? CameraSettings.defaultStrength)
            .clamp(0.0, 1.0);

    return CameraSettings(
      facing: CameraFacing.fromWire(facingRaw),
      logEnabled: logEnabled,
      logStrength: logStrength,
    );
  }

  Future<void> save(CameraSettings settings) async {
    await _prefs.setString(_keyFacing, settings.facing.wireValue);
    await _prefs.setBool(_keyLogEnabled, settings.logEnabled);
    await _prefs.setDouble(_keyLogStrength, settings.logStrength);
  }
}
