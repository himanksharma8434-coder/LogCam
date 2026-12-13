import 'package:flutter/material.dart';
import '../cubit/camera_state.dart';

class RightControlRail extends StatelessWidget {
  const RightControlRail({
    super.key,
    required this.state,
    required this.onToggleLog,
    required this.onToggleStrengthDial,
    required this.onSwitchCamera,
  });

  final CameraState state;
  final VoidCallback onToggleLog;
  final VoidCallback onToggleStrengthDial;
  final VoidCallback onSwitchCamera;

  @override
  Widget build(BuildContext context) {
    final canSwitch = state.session?.canSwitchCamera ?? false;
    final logOn = state.settings.logEnabled;
    final dialOpen = state.activeDial == ActiveControlDial.logStrength;
    final locked = state.isLockedForRecording;

    return Container(
      width: 78,
      padding: const EdgeInsets.symmetric(vertical: 12, horizontal: 8),
      decoration: BoxDecoration(
        color: const Color(0xB30E1014),
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: const Color(0x24FFFFFF)),
      ),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          if (canSwitch) ...[
            _RailButton(
              icon: Icons.cameraswitch_outlined,
              label: state.settings.facing.wireValue.toUpperCase(),
              active: false,
              onTap: locked ? null : onSwitchCamera,
            ),
            const SizedBox(height: 12),
          ],
          // Phase 1 keeps record slot visually anchored on the right; recording lands in Phase 3.
          const Tooltip(
            message: 'Video recording starts in Phase 3',
            child: Column(
              children: [
                SizedBox(
                  width: 52,
                  height: 52,
                  child: DecoratedBox(
                    decoration: BoxDecoration(
                      shape: BoxShape.circle,
                      border: Border.fromBorderSide(
                        BorderSide(color: Color(0x4DFFFFFF), width: 2.5),
                      ),
                    ),
                    child: Center(
                      child: SizedBox(
                        width: 24,
                        height: 24,
                        child: DecoratedBox(
                          decoration: BoxDecoration(
                            shape: BoxShape.circle,
                            color: Color(0x4DEF4444),
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
                SizedBox(height: 4),
                Text(
                  'REC',
                  style: TextStyle(
                    color: Color(0xFF6B7280),
                    fontSize: 10,
                    fontWeight: FontWeight.w700,
                    letterSpacing: 0.6,
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(height: 12),
          _RailButton(
            icon: Icons.tonality,
            label: logOn ? 'LOG ON' : 'LOG OFF',
            active: logOn,
            onTap: locked ? null : onToggleLog,
          ),
          const SizedBox(height: 10),
          _RailButton(
            icon: Icons.tune,
            label: 'STR',
            active: dialOpen,
            onTap: onToggleStrengthDial,
          ),
        ],
      ),
    );
  }
}

class _RailButton extends StatelessWidget {
  const _RailButton({
    required this.icon,
    required this.label,
    required this.active,
    required this.onTap,
  });

  final IconData icon;
  final String label;
  final bool active;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final accent = active ? const Color(0xFFF59E0B) : Colors.white;
    return Material(
      color: active
          ? const Color(0x2EF59E0B)
          : const Color(0x14FFFFFF),
      borderRadius: BorderRadius.circular(10),
      child: InkWell(
        borderRadius: BorderRadius.circular(10),
        onTap: onTap,
        child: Container(
          width: double.infinity,
          padding: const EdgeInsets.symmetric(vertical: 8, horizontal: 4),
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(10),
            border: Border.all(
              color: active
                  ? const Color(0x99F59E0B)
                  : const Color(0x1FFFFFFF),
            ),
          ),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(icon, size: 18, color: onTap == null ? Colors.white38 : accent),
              const SizedBox(height: 3),
              Text(
                label,
                style: TextStyle(
                  color: onTap == null ? Colors.white38 : accent,
                  fontSize: 10,
                  fontWeight: FontWeight.w700,
                  letterSpacing: 0.4,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
