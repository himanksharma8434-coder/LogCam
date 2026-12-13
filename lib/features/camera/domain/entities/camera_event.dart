import 'package:equatable/equatable.dart';

enum NativeCameraLifecycle {
  opening,
  ready,
  paused,
  closed,
  disconnected,
  unknown;

  static NativeCameraLifecycle fromWire(String? raw) {
    return switch (raw) {
      'opening' => NativeCameraLifecycle.opening,
      'ready' => NativeCameraLifecycle.ready,
      'paused' => NativeCameraLifecycle.paused,
      'closed' => NativeCameraLifecycle.closed,
      'disconnected' => NativeCameraLifecycle.disconnected,
      _ => NativeCameraLifecycle.unknown,
    };
  }
}

sealed class CameraEvent extends Equatable {
  const CameraEvent();

  static CameraEvent? fromMap(Map<Object?, Object?> map) {
    final type = map['type'] as String?;
    return switch (type) {
      'cameraState' => CameraStateChangedEvent(
          NativeCameraLifecycle.fromWire(map['state'] as String?),
        ),
      'displayRotationChanged' => DisplayRotationChangedEvent(
          (map['displayRotation'] as num?)?.toInt() ?? 90,
        ),
      'error' => CameraErrorEvent(
          code: map['code'] as String? ?? 'UNKNOWN',
          message: map['message'] as String? ?? 'Unknown camera error.',
        ),
      _ => null,
    };
  }
}

class CameraStateChangedEvent extends CameraEvent {
  const CameraStateChangedEvent(this.lifecycle);
  final NativeCameraLifecycle lifecycle;

  @override
  List<Object?> get props => [lifecycle];
}

class DisplayRotationChangedEvent extends CameraEvent {
  const DisplayRotationChangedEvent(this.displayRotation);
  final int displayRotation;

  @override
  List<Object?> get props => [displayRotation];
}

class CameraErrorEvent extends CameraEvent {
  const CameraErrorEvent({
    required this.code,
    required this.message,
  });

  final String code;
  final String message;

  @override
  List<Object?> get props => [code, message];
}
