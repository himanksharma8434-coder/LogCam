import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'app/logcam_app.dart';
import 'features/camera/data/datasources/camera_channel_datasource.dart';
import 'features/camera/data/datasources/local_settings_datasource.dart';
import 'features/camera/data/repositories/camera_repository_impl.dart';
import 'features/camera/data/repositories/settings_repository_impl.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  await SystemChrome.setEnabledSystemUIMode(SystemUiMode.immersiveSticky);
  await SystemChrome.setPreferredOrientations([
    DeviceOrientation.landscapeLeft,
    DeviceOrientation.landscapeRight,
  ]);

  final prefs = await SharedPreferences.getInstance();
  final cameraRepository = CameraRepositoryImpl(CameraChannelDataSource());
  final settingsRepository = SettingsRepositoryImpl(
    LocalSettingsDataSource(prefs),
  );

  runApp(
    LogCamApp(
      cameraRepository: cameraRepository,
      settingsRepository: settingsRepository,
    ),
  );
}
