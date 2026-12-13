import '../entities/camera_capabilities.dart';
import '../entities/camera_event.dart';
import '../entities/camera_session_state.dart';
import '../entities/camera_settings.dart';
import '../entities/permission_status.dart';

abstract interface class CameraRepository {
  Stream<CameraEvent> get events;

  Future<CameraPermissionState> checkCameraPermission();
  Future<CameraPermissionState> requestCameraPermission();
  Future<bool> openAppSettings();

  Future<CameraSessionInfo> initialize(CameraSettings settings);
  Future<CameraSessionInfo> switchCamera(CameraFacing facing);
  Future<({bool enabled, double strength})> setLogSettings({
    required bool enabled,
    required double strength,
  });
  Future<void> pausePreview();
  Future<CameraSessionInfo?> resumePreview();
  Future<void> dispose();
}
