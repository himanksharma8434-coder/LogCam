import 'dart:async';
import 'package:bloc_test/bloc_test.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:logcam/core/error/app_failure.dart';
import 'package:logcam/features/camera/data/datasources/camera_channel_datasource.dart';
import 'package:logcam/features/camera/domain/entities/camera_capabilities.dart';
import 'package:logcam/features/camera/domain/entities/camera_event.dart';
import 'package:logcam/features/camera/domain/entities/camera_session_state.dart';
import 'package:logcam/features/camera/domain/entities/camera_settings.dart';
import 'package:logcam/features/camera/domain/entities/permission_status.dart';
import 'package:logcam/features/camera/domain/repositories/camera_repository.dart';
import 'package:logcam/features/camera/domain/repositories/settings_repository.dart';
import 'package:logcam/features/camera/presentation/cubit/camera_cubit.dart';
import 'package:logcam/features/camera/presentation/cubit/camera_state.dart';
import 'package:mocktail/mocktail.dart';

class MockCameraRepository extends Mock implements CameraRepository {}

class MockSettingsRepository extends Mock implements SettingsRepository {}

void main() {
  late MockCameraRepository cameraRepo;
  late MockSettingsRepository settingsRepo;
  late StreamController<CameraEvent> eventController;

  const sampleCapabilities = CameraCapabilities(
    cameraId: '0',
    facing: CameraFacing.back,
    hardwareLevel: 'LEVEL_3',
    previewWidth: 1920,
    previewHeight: 1080,
    sensorOrientation: 90,
    supportsToneCurve: true,
    maxCurvePoints: 101,
    supportsEdgeOff: true,
    supportsNoiseReductionOff: true,
    supportsVideoStabilizationOff: true,
    supportsManualSensor: true,
    supportsManualPostProcessing: true,
    isoRange: [100, 16000],
    exposureTimeRangeNs: [100000, 32000000000],
    minimumFocusDistance: 10.0,
  );

  const sampleSession = CameraSessionInfo(
    textureId: 1,
    cameraId: '0',
    facing: CameraFacing.back,
    previewWidth: 1920,
    previewHeight: 1080,
    sensorOrientation: 90,
    displayRotation: 90,
    logEnabled: true,
    logStrength: 0.5,
    isRecording: false,
    availableCameras: [sampleCapabilities],
  );

  setUpAll(() {
    registerFallbackValue(const CameraSettings());
    registerFallbackValue(CameraFacing.back);
  });

  setUp(() {
    cameraRepo = MockCameraRepository();
    settingsRepo = MockSettingsRepository();
    eventController = StreamController<CameraEvent>.broadcast();

    when(() => cameraRepo.events).thenAnswer((_) => eventController.stream);
    when(() => cameraRepo.dispose()).thenAnswer((_) async {});
    when(() => settingsRepo.load()).thenAnswer((_) async => const CameraSettings());
    when(() => settingsRepo.save(any())).thenAnswer((_) async {});
  });

  tearDown(() async {
    await eventController.close();
  });

  blocTest<CameraCubit, CameraState>(
    'start requests permission if needed and initializes camera preview',
    build: () {
      when(() => cameraRepo.checkCameraPermission())
          .thenAnswer((_) async => CameraPermissionState.denied);
      when(() => cameraRepo.requestCameraPermission())
          .thenAnswer((_) async => CameraPermissionState.granted);
      when(() => cameraRepo.initialize(any()))
          .thenAnswer((_) async => sampleSession);
      return CameraCubit(
        cameraRepository: cameraRepo,
        settingsRepository: settingsRepo,
      );
    },
    act: (cubit) => cubit.start(),
    expect: () => [
      const CameraState(status: CameraViewStatus.loading),
      const CameraState(
        status: CameraViewStatus.loading,
        permissionState: CameraPermissionState.granted,
      ),
      const CameraState(
        status: CameraViewStatus.ready,
        permissionState: CameraPermissionState.granted,
        settings: CameraSettings(logEnabled: true, logStrength: 0.5),
        session: sampleSession,
        lifecycle: NativeCameraLifecycle.ready,
      ),
    ],
    verify: (_) {
      verify(() => cameraRepo.initialize(any())).called(1);
    },
  );

  blocTest<CameraCubit, CameraState>(
    'start stops at permissionRequired when camera permission is denied',
    build: () {
      when(() => cameraRepo.checkCameraPermission())
          .thenAnswer((_) async => CameraPermissionState.denied);
      when(() => cameraRepo.requestCameraPermission())
          .thenAnswer((_) async => CameraPermissionState.permanentlyDenied);
      return CameraCubit(
        cameraRepository: cameraRepo,
        settingsRepository: settingsRepo,
      );
    },
    act: (cubit) => cubit.start(),
    expect: () => [
      const CameraState(status: CameraViewStatus.loading),
      const CameraState(
        status: CameraViewStatus.permissionRequired,
        permissionState: CameraPermissionState.permanentlyDenied,
      ),
    ],
    verify: (_) {
      verifyNever(() => cameraRepo.initialize(any()));
    },
  );

  blocTest<CameraCubit, CameraState>(
    'setLogStrength updates native tone curve and persists strength',
    build: () {
      when(() => cameraRepo.checkCameraPermission())
          .thenAnswer((_) async => CameraPermissionState.granted);
      when(() => cameraRepo.initialize(any()))
          .thenAnswer((_) async => sampleSession);
      when(
        () => cameraRepo.setLogSettings(
          enabled: any(named: 'enabled'),
          strength: any(named: 'strength'),
        ),
      ).thenAnswer((_) async => (enabled: true, strength: 0.75));
      return CameraCubit(
        cameraRepository: cameraRepo,
        settingsRepository: settingsRepo,
      );
    },
    act: (cubit) async {
      await cubit.start();
      await cubit.setLogStrength(0.75);
    },
    verify: (cubit) {
      expect(cubit.state.settings.logStrength, 0.75);
      expect(cubit.state.session?.logStrength, 0.75);
      verify(() => cameraRepo.setLogSettings(enabled: true, strength: 0.75))
          .called(1);
      verify(
        () => settingsRepo.save(
          const CameraSettings(logEnabled: true, logStrength: 0.75),
        ),
      ).called(1);
    },
  );

  blocTest<CameraCubit, CameraState>(
    'surfaces camera disconnect error clearly via EventChannel',
    build: () {
      when(() => cameraRepo.checkCameraPermission())
          .thenAnswer((_) async => CameraPermissionState.granted);
      when(() => cameraRepo.initialize(any()))
          .thenAnswer((_) async => sampleSession);
      return CameraCubit(
        cameraRepository: cameraRepo,
        settingsRepository: settingsRepo,
      );
    },
    act: (cubit) async {
      await cubit.start();
      eventController.add(
        const CameraErrorEvent(
          code: 'CAMERA_DISCONNECTED',
          message: 'Camera 0 disconnected.',
        ),
      );
      await Future<void>.delayed(Duration.zero);
    },
    verify: (cubit) {
      expect(cubit.state.status, CameraViewStatus.error);
      expect(
        cubit.state.failure,
        const AppFailure(
          code: 'CAMERA_DISCONNECTED',
          message: 'Camera 0 disconnected.',
        ),
      );
    },
  );

  blocTest<CameraCubit, CameraState>(
    'surfaces TONEMAP_UNSUPPORTED without silent fallback',
    build: () {
      when(() => cameraRepo.checkCameraPermission())
          .thenAnswer((_) async => CameraPermissionState.granted);
      when(() => cameraRepo.initialize(any())).thenThrow(
        CameraChannelException(
          const AppFailure(
            code: 'TONEMAP_UNSUPPORTED',
            message: 'Contrast curve not supported',
          ),
        ),
      );
      return CameraCubit(
        cameraRepository: cameraRepo,
        settingsRepository: settingsRepo,
      );
    },
    act: (cubit) => cubit.start(),
    verify: (cubit) {
      expect(cubit.state.status, CameraViewStatus.error);
      expect(cubit.state.failure?.code, 'TONEMAP_UNSUPPORTED');
    },
  );
}
