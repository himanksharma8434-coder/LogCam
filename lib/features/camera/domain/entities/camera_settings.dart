import 'package:equatable/equatable.dart';
import 'camera_capabilities.dart';

class CameraSettings extends Equatable {
  const CameraSettings({
    this.facing = CameraFacing.back,
    this.logEnabled = true,
    this.logStrength = 0.5,
  });

  static const double defaultStrength = 0.5;

  final CameraFacing facing;
  final bool logEnabled;
  final double logStrength;

  CameraSettings copyWith({
    CameraFacing? facing,
    bool? logEnabled,
    double? logStrength,
  }) {
    return CameraSettings(
      facing: facing ?? this.facing,
      logEnabled: logEnabled ?? this.logEnabled,
      logStrength: (logStrength ?? this.logStrength).clamp(0.0, 1.0),
    );
  }

  @override
  List<Object?> get props => [facing, logEnabled, logStrength];
}
