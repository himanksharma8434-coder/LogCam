import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:logcam/core/constants/channel_names.dart';
import 'package:logcam/features/camera/data/datasources/camera_channel_datasource.dart';
import 'package:logcam/features/camera/domain/entities/camera_capabilities.dart';
import 'package:logcam/features/camera/domain/entities/camera_settings.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel(ChannelNames.commands);
  late List<MethodCall> calls;
  late CameraChannelDataSource dataSource;

  setUp(() {
    calls = [];
    dataSource = CameraChannelDataSource();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'initialize':
          return <String, Object?>{
            'textureId': 42,
            'cameraId': '0',
            'facing': 'back',
            'previewWidth': 1920,
            'previewHeight': 1080,
            'sensorOrientation': 90,
            'displayRotation': 90,
            'logEnabled': true,
            'logStrength': 0.5,
            'isRecording': false,
            'availableCameras': <Object?>[
              <String, Object?>{
                'cameraId': '0',
                'facing': 'back',
                'hardwareLevel': 'LEVEL_3',
                'previewWidth': 1920,
                'previewHeight': 1080,
                'sensorOrientation': 90,
                'supportsToneCurve': true,
                'maxCurvePoints': 101,
                'supportsEdgeOff': true,
                'supportsNoiseReductionOff': true,
                'supportsVideoStabilizationOff': true,
                'supportsManualSensor': true,
                'supportsManualPostProcessing': true,
              },
            ],
          };
        case 'setLogSettings':
          return <String, Object?>{'enabled': true, 'strength': 0.8};
        default:
          return null;
      }
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  test('initialize sends expected contract args and parses session payload', () async {
    final session = await dataSource.initialize(
      const CameraSettings(facing: CameraFacing.back, logEnabled: true, logStrength: 0.5),
    );

    expect(calls.single.method, 'initialize');
    expect(calls.single.arguments, {
      'facing': 'back',
      'logEnabled': true,
      'logStrength': 0.5,
    });
    expect(session.textureId, 42);
    expect(session.previewWidth, 1920);
    expect(session.previewHeight, 1080);
    expect(session.activeCapabilities?.maxCurvePoints, 101);
  });

  test('setLogSettings sends strength and maps PlatformException cleanly', () async {
    final res = await dataSource.setLogSettings(enabled: true, strength: 0.8);
    expect(res.enabled, true);
    expect(res.strength, 0.8);

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      throw PlatformException(code: 'TONEMAP_UNSUPPORTED', message: 'Not supported');
    });

    await expectLater(
      dataSource.setLogSettings(enabled: true, strength: 0.5),
      throwsA(
        isA<CameraChannelException>().having(
          (e) => e.failure.code,
          'code',
          'TONEMAP_UNSUPPORTED',
        ),
      ),
    );
  });
}
