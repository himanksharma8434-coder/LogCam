import 'dart:async';
import 'package:flutter_bloc/flutter_bloc.dart';
import 'package:logcam/core/error/app_failure.dart';
import '../../data/datasources/camera_channel_datasource.dart';
import '../../domain/entities/camera_capabilities.dart';
import '../../domain/entities/camera_event.dart';
import '../../domain/entities/camera_settings.dart';
import '../../domain/entities/permission_status.dart';
import '../../domain/repositories/camera_repository.dart';
import '../../domain/repositories/settings_repository.dart';
import 'camera_state.dart';

class CameraCubit extends Cubit<CameraState> {
  CameraCubit({
    required this._cameraRepository,
    required this._settingsRepository,
  }) : super(const CameraState());

  final CameraRepository _cameraRepository;
  final SettingsRepository _settingsRepository;

  StreamSubscription<CameraEvent>? _eventSub;
  bool _hasStarted = false;
  double? _pendingStrength;
  bool _sendingLogSettings = false;

  Future<void> start() async {
    if (_hasStarted) return;
    _hasStarted = true;

    emit(state.copyWith(status: CameraViewStatus.loading, clearFailure: true));
    final savedSettings = await _settingsRepository.load();
    emit(state.copyWith(settings: savedSettings));

    _eventSub ??= _cameraRepository.events.listen(_onCameraEvent);

    var permission = await _cameraRepository.checkCameraPermission();
    if (permission != CameraPermissionState.granted) {
      permission = await _cameraRepository.requestCameraPermission();
    }

    if (permission != CameraPermissionState.granted) {
      emit(
        state.copyWith(
          status: CameraViewStatus.permissionRequired,
          permissionState: permission,
        ),
      );
      return;
    }

    emit(state.copyWith(permissionState: permission));
    await _initializeCamera(savedSettings);
  }

  Future<void> retryPermissionAndStart() async {
    emit(state.copyWith(status: CameraViewStatus.loading, clearFailure: true));
    var permission = await _cameraRepository.checkCameraPermission();
    if (permission == CameraPermissionState.denied) {
      permission = await _cameraRepository.requestCameraPermission();
    }

    if (permission != CameraPermissionState.granted) {
      emit(
        state.copyWith(
          status: CameraViewStatus.permissionRequired,
          permissionState: permission,
        ),
      );
      return;
    }

    emit(state.copyWith(permissionState: permission));
    await _initializeCamera(state.settings);
  }

  Future<void> openPermissionSettings() async {
    await _cameraRepository.openAppSettings();
  }

  Future<void> retryInitialize() async {
    emit(state.copyWith(status: CameraViewStatus.loading, clearFailure: true));
    final permission = await _cameraRepository.checkCameraPermission();
    if (permission != CameraPermissionState.granted) {
      emit(
        state.copyWith(
          status: CameraViewStatus.permissionRequired,
          permissionState: permission,
        ),
      );
      return;
    }
    await _initializeCamera(state.settings);
  }

  Future<void> handleAppPaused() async {
    if (state.session == null) return;
    try {
      await _cameraRepository.pausePreview();
      emit(state.copyWith(status: CameraViewStatus.paused));
    } on CameraChannelException catch (e) {
      emit(state.copyWith(status: CameraViewStatus.error, failure: e.failure));
    }
  }

  Future<void> handleAppResumed() async {
    if (!_hasStarted) return;

    final permission = await _cameraRepository.checkCameraPermission();
    if (permission != CameraPermissionState.granted) {
      emit(
        state.copyWith(
          status: CameraViewStatus.permissionRequired,
          permissionState: permission,
          clearSession: true,
        ),
      );
      return;
    }

    if (state.session == null) {
      await _initializeCamera(state.settings);
      return;
    }

    try {
      final resumed = await _cameraRepository.resumePreview();
      if (resumed != null) {
        emit(
          state.copyWith(
            status: CameraViewStatus.ready,
            permissionState: permission,
            session: resumed,
            clearFailure: true,
          ),
        );
      } else {
        await _initializeCamera(state.settings);
      }
    } on CameraChannelException catch (e) {
      emit(state.copyWith(status: CameraViewStatus.error, failure: e.failure));
    }
  }

  Future<void> toggleLogEnabled() async {
    if (state.isLockedForRecording) return;
    final nextSettings = state.settings.copyWith(
      logEnabled: !state.settings.logEnabled,
    );
    await _applyAndPersistLogSettings(nextSettings);
  }

  Future<void> setLogStrength(double strength) async {
    if (state.isLockedForRecording) return;
    final clamped = strength.clamp(0.0, 1.0);
    final nextSettings = state.settings.copyWith(
      logStrength: clamped,
      logEnabled: true,
    );
    emit(
      state.copyWith(
        settings: nextSettings,
        session: state.session?.copyWith(
          logEnabled: true,
          logStrength: clamped,
        ),
      ),
    );
    await _settingsRepository.save(nextSettings);

    _pendingStrength = clamped;
    if (_sendingLogSettings) return;
    _sendingLogSettings = true;
    try {
      while (_pendingStrength != null) {
        final targetStrength = _pendingStrength!;
        _pendingStrength = null;
        final result = await _cameraRepository.setLogSettings(
          enabled: state.settings.logEnabled,
          strength: targetStrength,
        );
        emit(
          state.copyWith(
            settings: state.settings.copyWith(
              logEnabled: result.enabled,
              logStrength: result.strength,
            ),
            session: state.session?.copyWith(
              logEnabled: result.enabled,
              logStrength: result.strength,
            ),
            clearFailure: true,
          ),
        );
      }
    } on CameraChannelException catch (e) {
      emit(state.copyWith(status: CameraViewStatus.error, failure: e.failure));
    } finally {
      _sendingLogSettings = false;
    }
  }

  Future<void> resetLogStrength() => setLogStrength(CameraSettings.defaultStrength);

  Future<void> switchCamera() async {
    final currentSession = state.session;
    if (currentSession == null || !currentSession.canSwitchCamera) return;
    if (state.isLockedForRecording) return;

    final nextFacing = currentSession.facing == CameraFacing.back
        ? CameraFacing.front
        : CameraFacing.back;

    emit(state.copyWith(status: CameraViewStatus.loading, clearFailure: true));
    try {
      final updated = await _cameraRepository.switchCamera(nextFacing);
      final nextSettings = state.settings.copyWith(facing: updated.facing);
      await _settingsRepository.save(nextSettings);
      emit(
        state.copyWith(
          status: CameraViewStatus.ready,
          settings: nextSettings,
          session: updated,
          clearFailure: true,
        ),
      );
    } on CameraChannelException catch (e) {
      emit(state.copyWith(status: CameraViewStatus.error, failure: e.failure));
    }
  }

  void toggleDial(ActiveControlDial dial) {
    final next = state.activeDial == dial ? ActiveControlDial.none : dial;
    emit(state.copyWith(activeDial: next));
  }

  Future<void> _initializeCamera(CameraSettings settings) async {
    try {
      final session = await _cameraRepository.initialize(settings);
      final syncedSettings = settings.copyWith(
        facing: session.facing,
        logEnabled: session.logEnabled,
        logStrength: session.logStrength,
      );
      await _settingsRepository.save(syncedSettings);
      emit(
        state.copyWith(
          status: CameraViewStatus.ready,
          settings: syncedSettings,
          session: session,
          lifecycle: NativeCameraLifecycle.ready,
          clearFailure: true,
        ),
      );
    } on CameraChannelException catch (e) {
      if (e.failure.isPermissionDenied) {
        emit(
          state.copyWith(
            status: CameraViewStatus.permissionRequired,
            permissionState: CameraPermissionState.denied,
            failure: e.failure,
          ),
        );
      } else {
        emit(
          state.copyWith(
            status: CameraViewStatus.error,
            failure: e.failure,
          ),
        );
      }
    }
  }

  Future<void> _applyAndPersistLogSettings(CameraSettings nextSettings) async {
    try {
      final result = await _cameraRepository.setLogSettings(
        enabled: nextSettings.logEnabled,
        strength: nextSettings.logStrength,
      );
      final synced = nextSettings.copyWith(
        logEnabled: result.enabled,
        logStrength: result.strength,
      );
      await _settingsRepository.save(synced);
      emit(
        state.copyWith(
          settings: synced,
          session: state.session?.copyWith(
            logEnabled: result.enabled,
            logStrength: result.strength,
          ),
          clearFailure: true,
        ),
      );
    } on CameraChannelException catch (e) {
      emit(state.copyWith(status: CameraViewStatus.error, failure: e.failure));
    }
  }

  void _onCameraEvent(CameraEvent event) {
    switch (event) {
      case CameraStateChangedEvent(:final lifecycle):
        emit(
          state.copyWith(
            lifecycle: lifecycle,
            status: switch (lifecycle) {
              NativeCameraLifecycle.paused => CameraViewStatus.paused,
              NativeCameraLifecycle.ready =>
                state.session != null ? CameraViewStatus.ready : state.status,
              _ => state.status,
            },
          ),
        );
      case DisplayRotationChangedEvent(:final displayRotation):
        final current = state.session;
        if (current != null && current.displayRotation != displayRotation) {
          emit(
            state.copyWith(
              session: current.copyWith(displayRotation: displayRotation),
            ),
          );
        }
      case CameraErrorEvent(:final code, :final message):
        emit(
          state.copyWith(
            status: code == 'PERMISSION_DENIED'
                ? CameraViewStatus.permissionRequired
                : CameraViewStatus.error,
            failure: AppFailure(code: code, message: message),
          ),
        );
    }
  }

  @override
  Future<void> close() async {
    await _eventSub?.cancel();
    await _cameraRepository.dispose();
    return super.close();
  }
}
