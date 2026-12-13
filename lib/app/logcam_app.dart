import 'package:flutter/material.dart';
import 'package:flutter_bloc/flutter_bloc.dart';
import '../features/camera/domain/repositories/camera_repository.dart';
import '../features/camera/domain/repositories/settings_repository.dart';
import '../features/camera/presentation/cubit/camera_cubit.dart';
import '../features/camera/presentation/pages/camera_page.dart';

class LogCamApp extends StatelessWidget {
  const LogCamApp({
    super.key,
    required this.cameraRepository,
    required this.settingsRepository,
  });

  final CameraRepository cameraRepository;
  final SettingsRepository settingsRepository;

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'LogCam',
      debugShowCheckedModeBanner: false,
      theme: ThemeData.dark(useMaterial3: true).copyWith(
        scaffoldBackgroundColor: const Color(0xFF0A0A0B),
        colorScheme: const ColorScheme.dark(
          primary: Color(0xFFF59E0B),
          secondary: Color(0xFFFBBF24),
          surface: Color(0xFF15181E),
        ),
      ),
      home: BlocProvider(
        create: (_) => CameraCubit(
          cameraRepository: cameraRepository,
          settingsRepository: settingsRepository,
        )..start(),
        child: const CameraPage(),
      ),
    );
  }
}
