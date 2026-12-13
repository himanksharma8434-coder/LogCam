import 'package:equatable/equatable.dart';
import 'camera_capabilities.dart';

class CameraSessionInfo extends Equatable {
  const CameraSessionInfo({
    required this.textureId,
    required this.cameraId,
    required this.facing,
    required this.previewWidth,
    required this.previewHeight,
    required this.sensorOrientation,
    required this.displayRotation,
    required this.logEnabled,
    required this.logStrength,
    required this.isRecording,
    required this.availableCameras,
  });

  final int textureId;
  final String cameraId;
  final CameraFacing facing;
  final int previewWidth;
  final int previewHeight;
  final int sensorOrientation;
  final int displayRotation;
  final bool logEnabled;
  final double logStrength;
  final bool isRecording;
  final List<CameraCapabilities> availableCameras;

  CameraCapabilities? get activeCapabilities {
    for (final cam in availableCameras) {
      if (cam.cameraId == cameraId) return cam;
    }
    return null;
  }

  bool get canSwitchCamera => availableCameras.length > 1;

  CameraSessionInfo copyWith({
    int? textureId,
    String? cameraId,
    CameraFacing? facing,
    int? previewWidth,
    int? previewHeight,
    int? sensorOrientation,
    int? displayRotation,
    bool? logEnabled,
    double? logStrength,
    bool? isRecording,
    List<CameraCapabilities>? availableCameras,
  }) {
    return CameraSessionInfo(
      textureId: textureId ?? this.textureId,
      cameraId: cameraId ?? this.cameraId,
      facing: facing ?? this.facing,
      previewWidth: previewWidth ?? this.previewWidth,
      previewHeight: previewHeight ?? this.previewHeight,
      sensorOrientation: sensorOrientation ?? this.sensorOrientation,
      displayRotation: displayRotation ?? this.displayRotation,
      logEnabled: logEnabled ?? this.logEnabled,
      logStrength: logStrength ?? this.logStrength,
      isRecording: isRecording ?? this.isRecording,
      availableCameras: availableCameras ?? this.availableCameras,
    );
  }

  factory CameraSessionInfo.fromMap(Map<Object?, Object?> map) {
    final rawCameras = map['availableCameras'] as List<Object?>? ?? const [];
    return CameraSessionInfo(
      textureId: (map['textureId'] as num).toInt(),
      cameraId: map['cameraId'] as String,
      facing: CameraFacing.fromWire(map['facing'] as String?),
      previewWidth: (map['previewWidth'] as num).toInt(),
      previewHeight: (map['previewHeight'] as num).toInt(),
      sensorOrientation: (map['sensorOrientation'] as num).toInt(),
      displayRotation: (map['displayRotation'] as num).toInt(),
      logEnabled: map['logEnabled'] as bool? ?? true,
      logStrength: (map['logStrength'] as num?)?.toDouble() ?? 0.5,
      isRecording: map['isRecording'] as bool? ?? false,
      availableCameras: rawCameras
          .whereType<Map<Object?, Object?>>()
          .map(CameraCapabilities.fromMap)
          .toList(),
    );
  }

  @override
  List<Object?> get props => [
        textureId,
        cameraId,
        facing,
        previewWidth,
        previewHeight,
        sensorOrientation,
        displayRotation,
        logEnabled,
        logStrength,
        isRecording,
        availableCameras,
      ];
}
