import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:logcam/app/logcam_app.dart';
import 'package:logcam/features/camera/domain/entities/camera_capabilities.dart';
import 'package:logcam/features/camera/domain/entities/camera_event.dart';
import 'package:logcam/features/camera/domain/entities/camera_session_state.dart';
import 'package:logcam/features/camera/domain/entities/camera_settings.dart';
import 'package:logcam/features/camera/domain/entities/permission_status.dart';
import 'package:logcam/features/camera/domain/repositories/camera_repository.dart';
import 'package:logcam/features/camera/domain/repositories/settings_repository.dart';
import 'package:logcam/features/camera/presentation/widgets/camera_preview_view.dart';
import 'package:logcam/features/camera/presentation/widgets/strength_slider_panel.dart';

class _FakeCameraRepository implements CameraRepository {
  final _events = StreamController<CameraEvent>.broadcast();
  double lastStrength = 0.5;
  bool lastEnabled = true;

  @override
  Stream<CameraEvent> get events => _events.stream;

  @override
  Future<CameraPermissionState> checkCameraPermission() async =>
      CameraPermissionState.granted;

  @override
  Future<CameraPermissionState> requestCameraPermission() async =>
      CameraPermissionState.granted;

  @override
  Future<bool> openAppSettings() async => true;

  @override
  Future<CameraSessionInfo> initialize(CameraSettings settings) async {
    return const CameraSessionInfo(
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
      availableCameras: [
        CameraCapabilities(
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
        ),
      ],
    );
  }

  @override
  Future<({bool enabled, double strength})> setLogSettings({
    required bool enabled,
    required double strength,
  }) async {
    lastEnabled = enabled;
    lastStrength = strength;
    return (enabled: enabled, strength: strength);
  }

  @override
  Future<CameraSessionInfo> switchCamera(CameraFacing facing) =>
      initialize(CameraSettings(facing: facing));

  @override
  Future<void> pausePreview() async {}

  @override
  Future<CameraSessionInfo?> resumePreview() async => null;

  @override
  Future<void> dispose() async {
    await _events.close();
  }
}

class _FakeSettingsRepository implements SettingsRepository {
  CameraSettings _saved = const CameraSettings();

  @override
  Future<CameraSettings> load() async => _saved;

  @override
  Future<void> save(CameraSettings settings) async {
    _saved = settings;
  }
}

void main() {
  test('computePreviewGeometry keeps 16:9 landscape aspect ratio with zero stretching', () {
    final rot90 = computePreviewGeometry(
      previewWidth: 1920,
      previewHeight: 1080,
      sensorOrientation: 90,
      displayRotation: 90,
      facing: CameraFacing.back,
    );
    expect(rot90.quarterTurns, 1);
    expect(rot90.displayAspectRatio, closeTo(16 / 9, 1e-6));
    expect(rot90.flipX, false);

    final rot270 = computePreviewGeometry(
      previewWidth: 1920,
      previewHeight: 1080,
      sensorOrientation: 90,
      displayRotation: 270,
      facing: CameraFacing.back,
    );
    expect(rot270.quarterTurns, 3);
    expect(rot270.displayAspectRatio, closeTo(16 / 9, 1e-6));
  });

  testWidgets('landscape HUD shows 8-bit log-style readouts and keeps center unobstructed', (tester) async {
    await tester.binding.setSurfaceSize(const Size(900, 400));
    addTearDown(() => tester.binding.setSurfaceSize(null));

    final cameraRepo = _FakeCameraRepository();
    final settingsRepo = _FakeSettingsRepository();

    await tester.pumpWidget(
      LogCamApp(
        cameraRepository: cameraRepo,
        settingsRepository: settingsRepo,
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('LOG-STYLE 8-BIT'), findsOneWidget);
    expect(find.text('BT.709 SDR'), findsOneWidget);
    expect(find.text('0.50 (50%)'), findsOneWidget);

    // Ensure no prohibited terminology appears anywhere in the UI.
    final allTexts = tester
        .widgetList<Text>(find.byType(Text))
        .map((t) => (t.data ?? '').toLowerCase())
        .join(' ');
    expect(allTexts.contains('10-bit'), isFalse);
    expect(allTexts.contains('hdr'), isFalse);
    expect(allTexts.contains('true log'), isFalse);

    // Center of frame (450, 200) must not be covered by slider panel.
    final sliderRect = tester.getRect(find.byType(StrengthSliderPanel));
    expect(sliderRect.contains(const Offset(450, 200)), isFalse);
  });
}
