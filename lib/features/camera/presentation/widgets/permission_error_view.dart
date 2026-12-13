import 'package:flutter/material.dart';
import 'package:logcam/core/error/app_failure.dart';
import '../../domain/entities/permission_status.dart';

class PermissionErrorView extends StatelessWidget {
  const PermissionErrorView({
    super.key,
    required this.isPermissionView,
    required this.permissionState,
    this.failure,
    required this.onRetry,
    required this.onOpenSettings,
  });

  final bool isPermissionView;
  final CameraPermissionState permissionState;
  final AppFailure? failure;
  final VoidCallback onRetry;
  final VoidCallback onOpenSettings;

  @override
  Widget build(BuildContext context) {
    final permanentlyDenied =
        permissionState == CameraPermissionState.permanentlyDenied;

    final title = isPermissionView
        ? 'Camera access required'
        : 'Camera error (${failure?.code ?? 'UNKNOWN'})';
    final description = isPermissionView
        ? (permanentlyDenied
            ? 'Camera permission was permanently denied. Enable Camera access for LogCam in Android App Settings.'
            : 'LogCam needs Camera permission to open the live Camera2 preview and apply the 8-bit log-style tone curve.')
        : (failure?.message ?? 'An unexpected camera error occurred.');

    return ColoredBox(
      color: const Color(0xFF0A0A0B),
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 460),
          child: Container(
            margin: const EdgeInsets.all(24),
            padding: const EdgeInsets.all(20),
            decoration: BoxDecoration(
              color: const Color(0xFF15181E),
              borderRadius: BorderRadius.circular(14),
              border: Border.all(color: const Color(0x33FFFFFF)),
            ),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Icon(
                  isPermissionView
                      ? Icons.no_photography_outlined
                      : Icons.error_outline,
                  size: 36,
                  color: const Color(0xFFF59E0B),
                ),
                const SizedBox(height: 12),
                Text(
                  title,
                  textAlign: TextAlign.center,
                  style: const TextStyle(
                    color: Colors.white,
                    fontSize: 16,
                    fontWeight: FontWeight.w700,
                  ),
                ),
                const SizedBox(height: 8),
                Text(
                  description,
                  textAlign: TextAlign.center,
                  style: const TextStyle(
                    color: Color(0xFFD1D5DB),
                    fontSize: 13,
                    height: 1.4,
                  ),
                ),
                const SizedBox(height: 16),
                Row(
                  mainAxisAlignment: MainAxisAlignment.center,
                  children: [
                    if (isPermissionView && permanentlyDenied) ...[
                      FilledButton(
                        onPressed: onOpenSettings,
                        style: FilledButton.styleFrom(
                          backgroundColor: const Color(0xFFF59E0B),
                          foregroundColor: Colors.black,
                        ),
                        child: const Text('Open App Settings'),
                      ),
                      const SizedBox(width: 12),
                      OutlinedButton(
                        onPressed: onRetry,
                        child: const Text('Retry'),
                      ),
                    ] else ...[
                      FilledButton(
                        onPressed: onRetry,
                        style: FilledButton.styleFrom(
                          backgroundColor: const Color(0xFFF59E0B),
                          foregroundColor: Colors.black,
                        ),
                        child: Text(isPermissionView ? 'Grant Permission' : 'Retry'),
                      ),
                    ],
                  ],
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
