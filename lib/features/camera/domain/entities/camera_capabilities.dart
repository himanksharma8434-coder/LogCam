import 'package:equatable/equatable.dart';

enum CameraFacing {
  back('back'),
  front('front');

  const CameraFacing(this.wireValue);
  final String wireValue;

  static CameraFacing fromWire(String? value) {
    return CameraFacing.values.firstWhere(
      (item) => item.wireValue == value,
      orElse: () => CameraFacing.back,
    );
  }
}

class VideoProfileCapability extends Equatable {
  const VideoProfileCapability({
    required this.width,
    required this.height,
    required this.fps,
    required this.maxBitrateBps,
  });

  final int width;
  final int height;
  final int fps;
  final int maxBitrateBps;

  factory VideoProfileCapability.fromMap(Map<Object?, Object?> map) {
    return VideoProfileCapability(
      width: (map['width'] as num).toInt(),
      height: (map['height'] as num).toInt(),
      fps: (map['fps'] as num).toInt(),
      maxBitrateBps: (map['maxBitrateBps'] as num).toInt(),
    );
  }

  @override
  List<Object?> get props => [width, height, fps, maxBitrateBps];
}

class CameraCapabilities extends Equatable {
  const CameraCapabilities({
    required this.cameraId,
    required this.facing,
    required this.hardwareLevel,
    required this.previewWidth,
    required this.previewHeight,
    required this.sensorOrientation,
    required this.supportsToneCurve,
    required this.maxCurvePoints,
    required this.supportsEdgeOff,
    required this.supportsNoiseReductionOff,
    required this.supportsVideoStabilizationOff,
    required this.supportsManualSensor,
    required this.supportsManualPostProcessing,
    this.isoRange,
    this.exposureTimeRangeNs,
    this.minimumFocusDistance,
    this.supportedVideoProfiles = const [],
  });

  final String cameraId;
  final CameraFacing facing;
  final String hardwareLevel;
  final int previewWidth;
  final int previewHeight;
  final int sensorOrientation;
  final bool supportsToneCurve;
  final int maxCurvePoints;
  final bool supportsEdgeOff;
  final bool supportsNoiseReductionOff;
  final bool supportsVideoStabilizationOff;
  final bool supportsManualSensor;
  final bool supportsManualPostProcessing;
  final List<int>? isoRange;
  final List<int>? exposureTimeRangeNs;
  final double? minimumFocusDistance;
  final List<VideoProfileCapability> supportedVideoProfiles;

  factory CameraCapabilities.fromMap(Map<Object?, Object?> map) {
    final rawIso = map['isoRange'] as List<Object?>?;
    final rawExp = map['exposureTimeRangeNs'] as List<Object?>?;
    final rawProfiles = map['supportedVideoProfiles'] as List<Object?>?;

    return CameraCapabilities(
      cameraId: map['cameraId'] as String,
      facing: CameraFacing.fromWire(map['facing'] as String?),
      hardwareLevel: map['hardwareLevel'] as String? ?? 'UNKNOWN',
      previewWidth: (map['previewWidth'] as num).toInt(),
      previewHeight: (map['previewHeight'] as num).toInt(),
      sensorOrientation: (map['sensorOrientation'] as num).toInt(),
      supportsToneCurve: map['supportsToneCurve'] as bool? ?? false,
      maxCurvePoints: (map['maxCurvePoints'] as num?)?.toInt() ?? 0,
      supportsEdgeOff: map['supportsEdgeOff'] as bool? ?? false,
      supportsNoiseReductionOff:
          map['supportsNoiseReductionOff'] as bool? ?? false,
      supportsVideoStabilizationOff:
          map['supportsVideoStabilizationOff'] as bool? ?? false,
      supportsManualSensor: map['supportsManualSensor'] as bool? ?? false,
      supportsManualPostProcessing:
          map['supportsManualPostProcessing'] as bool? ?? false,
      isoRange: rawIso?.map((e) => (e as num).toInt()).toList(),
      exposureTimeRangeNs: rawExp?.map((e) => (e as num).toInt()).toList(),
      minimumFocusDistance: (map['minimumFocusDistance'] as num?)?.toDouble(),
      supportedVideoProfiles: rawProfiles == null
          ? const []
          : rawProfiles
              .whereType<Map<Object?, Object?>>()
              .map(VideoProfileCapability.fromMap)
              .toList(),
    );
  }

  @override
  List<Object?> get props => [
        cameraId,
        facing,
        hardwareLevel,
        previewWidth,
        previewHeight,
        sensorOrientation,
        supportsToneCurve,
        maxCurvePoints,
        supportsEdgeOff,
        supportsNoiseReductionOff,
        supportsVideoStabilizationOff,
        supportsManualSensor,
        supportsManualPostProcessing,
        isoRange,
        exposureTimeRangeNs,
        minimumFocusDistance,
        supportedVideoProfiles,
      ];
}
