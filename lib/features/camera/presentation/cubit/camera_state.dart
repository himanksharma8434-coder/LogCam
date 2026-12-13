import 'package:equatable/equatable.dart';
import 'package:logcam/core/error/app_failure.dart';
import '../../domain/entities/camera_event.dart';
import '../../domain/entities/camera_session_state.dart';
import '../../domain/entities/camera_settings.dart';
import '../../domain/entities/permission_status.dart';

enum ActiveControlDial {
  none,
  logStrength,
}

enum CameraViewStatus {
  initial,
  loading,
  permissionRequired,
  ready,
  paused,
  error,
}

class CameraState extends Equatable {
  const CameraState({
    this.status = CameraViewStatus.initial,
    this.permissionState = CameraPermissionState.unknown,
    this.settings = const CameraSettings(),
    this.session,
    this.lifecycle = NativeCameraLifecycle.unknown,
    this.activeDial = ActiveControlDial.logStrength,
    this.failure,
  });

  final CameraViewStatus status;
  final CameraPermissionState permissionState;
  final CameraSettings settings;
  final CameraSessionInfo? session;
  final NativeCameraLifecycle lifecycle;
  final ActiveControlDial activeDial;
  final AppFailure? failure;

  bool get isLockedForRecording => session?.isRecording ?? false;

  CameraState copyWith({
    CameraViewStatus? status,
    CameraPermissionState? permissionState,
    CameraSettings? settings,
    CameraSessionInfo? session,
    bool clearSession = false,
    NativeCameraLifecycle? lifecycle,
    ActiveControlDial? activeDial,
    AppFailure? failure,
    bool clearFailure = false,
  }) {
    return CameraState(
      status: status ?? this.status,
      permissionState: permissionState ?? this.permissionState,
      settings: settings ?? this.settings,
      session: clearSession ? null : (session ?? this.session),
      lifecycle: lifecycle ?? this.lifecycle,
      activeDial: activeDial ?? this.activeDial,
      failure: clearFailure ? null : (failure ?? this.failure),
    );
  }

  @override
  List<Object?> get props => [
        status,
        permissionState,
        settings,
        session,
        lifecycle,
        activeDial,
        failure,
      ];
}
