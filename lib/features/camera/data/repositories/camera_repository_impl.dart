import 'package:permission_handler/permission_handler.dart' as ph;
import '../../domain/entities/camera_capabilities.dart';
import '../../domain/entities/camera_event.dart';
import '../../domain/entities/camera_session_state.dart';
import '../../domain/entities/camera_settings.dart';
import '../../domain/entities/permission_status.dart';
import '../../domain/repositories/camera_repository.dart';
import '../datasources/camera_channel_datasource.dart';

class CameraRepositoryImpl implements CameraRepository {
  CameraRepositoryImpl(this._dataSource);

  final CameraChannelDataSource _dataSource;

  @override
  Stream<CameraEvent> get events => _dataSource.events;

  @override
  Future<CameraPermissionState> checkCameraPermission() async {
    final status = await ph.Permission.camera.status;
    return _mapPermissionStatus(status);
  }

  @override
  Future<CameraPermissionState> requestCameraPermission() async {
    final status = await ph.Permission.camera.request();
    return _mapPermissionStatus(status);
  }

  @override
  Future<bool> openAppSettings() => ph.openAppSettings();

  @override
  Future<CameraSessionInfo> initialize(CameraSettings settings) =>
      _dataSource.initialize(settings);

  @override
  Future<CameraSessionInfo> switchCamera(CameraFacing facing) =>
      _dataSource.switchCamera(facing);

  @override
  Future<({bool enabled, double strength})> setLogSettings({
    required bool enabled,
    required double strength,
  }) =>
      _dataSource.setLogSettings(enabled: enabled, strength: strength);

  @override
  Future<void> pausePreview() => _dataSource.pausePreview();

  @override
  Future<CameraSessionInfo?> resumePreview() => _dataSource.resumePreview();

  @override
  Future<void> dispose() => _dataSource.dispose();

  CameraPermissionState _mapPermissionStatus(ph.PermissionStatus status) {
    if (status.isGranted || status.isLimited) {
      return CameraPermissionState.granted;
    }
    if (status.isPermanentlyDenied || status.isRestricted) {
      return CameraPermissionState.permanentlyDenied;
    }
    return CameraPermissionState.denied;
  }
}
