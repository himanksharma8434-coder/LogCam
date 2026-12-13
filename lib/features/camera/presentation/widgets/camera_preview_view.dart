import 'package:flutter/material.dart';
import '../../domain/entities/camera_capabilities.dart';
import '../../domain/entities/camera_session_state.dart';

/// Computes the display aspect ratio and quarter-turns needed for Flutter's [Texture]
/// widget so that Camera2's SurfaceTexture renders upright with zero stretching.
({int quarterTurns, double naturalAspectRatio, double displayAspectRatio, bool flipX})
    computePreviewGeometry({
  required int previewWidth,
  required int previewHeight,
  required int sensorOrientation,
  required int displayRotation,
  required CameraFacing facing,
}) {
  final safeW = previewWidth > 0 ? previewWidth.toDouble() : 16.0;
  final safeH = previewHeight > 0 ? previewHeight.toDouble() : 9.0;

  // Camera2's BufferQueue transform aligns SurfaceTexture to the device's natural (0 deg) orientation.
  final sensorSwapsAxes = sensorOrientation == 90 || sensorOrientation == 270;
  final naturalAspect = sensorSwapsAxes ? (safeH / safeW) : (safeW / safeH);

  final quarterTurns = switch (displayRotation) {
    0 => 0,
    90 => 1,
    180 => 2,
    270 => 3,
    _ => 1,
  };

  final displaySwapsFromNatural = quarterTurns.isOdd;
  final displayAspect =
      displaySwapsFromNatural ? (1.0 / naturalAspect) : naturalAspect;

  final flipX = facing == CameraFacing.front && quarterTurns.isOdd;

  return (
    quarterTurns: quarterTurns,
    naturalAspectRatio: naturalAspect,
    displayAspectRatio: displayAspect,
    flipX: flipX,
  );
}

class CameraPreviewView extends StatelessWidget {
  const CameraPreviewView({
    super.key,
    required this.session,
  });

  final CameraSessionInfo session;

  @override
  Widget build(BuildContext context) {
    final geometry = computePreviewGeometry(
      previewWidth: session.previewWidth,
      previewHeight: session.previewHeight,
      sensorOrientation: session.sensorOrientation,
      displayRotation: session.displayRotation,
      facing: session.facing,
    );

    Widget texture = RotatedBox(
      quarterTurns: geometry.quarterTurns,
      child: Texture(
        textureId: session.textureId,
        filterQuality: FilterQuality.low,
      ),
    );

    if (geometry.flipX) {
      texture = Transform.flip(
        flipX: true,
        child: texture,
      );
    }

    return ColoredBox(
      color: Colors.black,
      child: Center(
        child: AspectRatio(
          aspectRatio: geometry.displayAspectRatio,
          child: texture,
        ),
      ),
    );
  }
}
