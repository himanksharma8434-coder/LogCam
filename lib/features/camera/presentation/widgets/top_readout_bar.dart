import 'package:flutter/material.dart';
import '../../domain/entities/camera_session_state.dart';
import '../../domain/entities/camera_settings.dart';

class TopReadoutBar extends StatelessWidget {
  const TopReadoutBar({
    super.key,
    required this.settings,
    required this.session,
  });

  final CameraSettings settings;
  final CameraSessionInfo? session;

  @override
  Widget build(BuildContext context) {
    final capabilities = session?.activeCapabilities;
    final lensLabel = (session?.facing ?? settings.facing).wireValue.toUpperCase();
    final resLabel = session != null
        ? '${session!.previewWidth}×${session!.previewHeight}'
        : '--';
    final strengthPct = (settings.logStrength * 100).round();

    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 7),
      decoration: BoxDecoration(
        color: const Color(0xB30E1014),
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: const Color(0x24FFFFFF)),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          _Badge(
            label: 'LOG-STYLE 8-BIT',
            accent: settings.logEnabled
                ? const Color(0xFFF59E0B)
                : const Color(0xFF9CA3AF),
            filled: settings.logEnabled,
          ),
          const SizedBox(width: 8),
          const _ReadoutItem(label: 'COLOR', value: 'BT.709 SDR'),
          const _Divider(),
          _ReadoutItem(label: 'CAM', value: '$lensLabel · $resLabel'),
          if (capabilities != null) ...[
            const _Divider(),
            _ReadoutItem(label: 'HAL', value: capabilities.hardwareLevel),
          ],
          const _Divider(),
          _ReadoutItem(
            label: 'CURVE',
            value: settings.logEnabled ? '$strengthPct%' : 'OFF',
            highlight: settings.logEnabled,
          ),
        ],
      ),
    );
  }
}

class _Badge extends StatelessWidget {
  const _Badge({
    required this.label,
    required this.accent,
    required this.filled,
  });

  final String label;
  final Color accent;
  final bool filled;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
      decoration: BoxDecoration(
        color: filled ? accent.withValues(alpha: 0.18) : Colors.transparent,
        borderRadius: BorderRadius.circular(6),
        border: Border.all(color: accent.withValues(alpha: 0.7)),
      ),
      child: Text(
        label,
        style: TextStyle(
          color: accent,
          fontSize: 11,
          fontWeight: FontWeight.w700,
          letterSpacing: 0.6,
        ),
      ),
    );
  }
}

class _ReadoutItem extends StatelessWidget {
  const _ReadoutItem({
    required this.label,
    required this.value,
    this.highlight = false,
  });

  final String label;
  final String value;
  final bool highlight;

  @override
  Widget build(BuildContext context) {
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        Text(
          '$label ',
          style: const TextStyle(
            color: Color(0xFF9CA3AF),
            fontSize: 10,
            fontWeight: FontWeight.w600,
            letterSpacing: 0.5,
          ),
        ),
        Text(
          value,
          style: TextStyle(
            color: highlight ? const Color(0xFFFBBF24) : Colors.white,
            fontSize: 11,
            fontWeight: FontWeight.w600,
            fontFeatures: const [FontFeature.tabularFigures()],
          ),
        ),
      ],
    );
  }
}

class _Divider extends StatelessWidget {
  const _Divider();

  @override
  Widget build(BuildContext context) {
    return Container(
      width: 1,
      height: 14,
      margin: const EdgeInsets.symmetric(horizontal: 10),
      color: const Color(0x26FFFFFF),
    );
  }
}
