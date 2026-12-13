import 'dart:async';
import 'package:flutter/services.dart';
import 'package:logcam/core/constants/channel_names.dart';
import 'package:logcam/core/error/app_failure.dart';
import '../../domain/entities/camera_capabilities.dart';
import '../../domain/entities/camera_event.dart';
import '../../domain/entities/camera_session_state.dart';
import '../../domain/entities/camera_settings.dart';

class CameraChannelException implements Exception {
  CameraChannelException(this.failure);
  final AppFailure failure;
}

class CameraChannelDataSource {
  CameraChannelDataSource({
    MethodChannel? methodChannel,
    EventChannel? eventChannel,
  })  : _methodChannel =
            methodChannel ?? const MethodChannel(ChannelNames.commands),
        _eventChannel = eventChannel ?? const EventChannel(ChannelNames.events);

  final MethodChannel _methodChannel;
  final EventChannel _eventChannel;

  Stream<CameraEvent>? _cachedEventStream;

  Stream<CameraEvent> get events {
    _cachedEventStream ??= _eventChannel
        .receiveBroadcastStream()
        .where((raw) => raw is Map)
        .map((raw) => CameraEvent.fromMap(raw as Map<Object?, Object?>))
        .where((event) => event != null)
        .cast<CameraEvent>();
    return _cachedEventStream!;
  }

  Future<CameraSessionInfo> initialize(CameraSettings settings) async {
    try {
      final result = await _methodChannel.invokeMapMethod<Object?, Object?>(
        'initialize',
        {
          'facing': settings.facing.wireValue,
          'logEnabled': settings.logEnabled,
          'logStrength': settings.logStrength,
        },
      );
      if (result == null) {
        throw CameraChannelException(
          const AppFailure(
            code: 'EMPTY_RESPONSE',
            message: 'Native camera initialize returned no payload.',
          ),
        );
      }
      return CameraSessionInfo.fromMap(result);
    } on PlatformException catch (e) {
      throw CameraChannelException(
        AppFailure(
          code: e.code,
          message: e.message ?? 'Camera initialization failed.',
        ),
      );
    }
  }

  Future<CameraSessionInfo> switchCamera(CameraFacing facing) async {
    try {
      final result = await _methodChannel.invokeMapMethod<Object?, Object?>(
        'switchCamera',
        {'facing': facing.wireValue},
      );
      if (result == null) {
        throw CameraChannelException(
          const AppFailure(
            code: 'EMPTY_RESPONSE',
            message: 'Native switchCamera returned no payload.',
          ),
        );
      }
      return CameraSessionInfo.fromMap(result);
    } on PlatformException catch (e) {
      throw CameraChannelException(
        AppFailure(
          code: e.code,
          message: e.message ?? 'Failed to switch camera.',
        ),
      );
    }
  }

  Future<({bool enabled, double strength})> setLogSettings({
    required bool enabled,
    required double strength,
  }) async {
    try {
      final result = await _methodChannel.invokeMapMethod<Object?, Object?>(
        'setLogSettings',
        {
          'enabled': enabled,
          'strength': strength.clamp(0.0, 1.0),
        },
      );
      return (
        enabled: result?['enabled'] as bool? ?? enabled,
        strength: (result?['strength'] as num?)?.toDouble() ?? strength,
      );
    } on PlatformException catch (e) {
      throw CameraChannelException(
        AppFailure(
          code: e.code,
          message: e.message ?? 'Failed to update log curve strength.',
        ),
      );
    }
  }

  Future<void> pausePreview() async {
    try {
      await _methodChannel.invokeMethod<void>('pausePreview');
    } on PlatformException catch (e) {
      throw CameraChannelException(
        AppFailure(
          code: e.code,
          message: e.message ?? 'Failed to pause preview.',
        ),
      );
    }
  }

  Future<CameraSessionInfo?> resumePreview() async {
    try {
      final result = await _methodChannel.invokeMapMethod<Object?, Object?>(
        'resumePreview',
      );
      if (result == null || !result.containsKey('textureId')) {
        return null;
      }
      return CameraSessionInfo.fromMap(result);
    } on PlatformException catch (e) {
      throw CameraChannelException(
        AppFailure(
          code: e.code,
          message: e.message ?? 'Failed to resume preview.',
        ),
      );
    }
  }

  Future<void> dispose() async {
    try {
      await _methodChannel.invokeMethod<void>('dispose');
    } on PlatformException {
      // Best-effort native cleanup during teardown.
    }
  }
}
