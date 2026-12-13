import 'package:flutter/material.dart';
import 'package:flutter_bloc/flutter_bloc.dart';
import '../cubit/camera_cubit.dart';
import '../cubit/camera_state.dart';
import '../widgets/camera_preview_view.dart';
import '../widgets/permission_error_view.dart';
import '../widgets/right_control_rail.dart';
import '../widgets/strength_slider_panel.dart';
import '../widgets/top_readout_bar.dart';

class CameraPage extends StatefulWidget {
  const CameraPage({super.key});

  @override
  State<CameraPage> createState() => _CameraPageState();
}

class _CameraPageState extends State<CameraPage> with WidgetsBindingObserver {
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    final cubit = context.read<CameraCubit>();
    if (state == AppLifecycleState.paused) {
      cubit.handleAppPaused();
    } else if (state == AppLifecycleState.resumed) {
      cubit.handleAppResumed();
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: const Color(0xFF0A0A0B),
      body: BlocBuilder<CameraCubit, CameraState>(
        builder: (context, state) {
          final cubit = context.read<CameraCubit>();

          if (state.status == CameraViewStatus.permissionRequired) {
            return PermissionErrorView(
              isPermissionView: true,
              permissionState: state.permissionState,
              failure: state.failure,
              onRetry: cubit.retryPermissionAndStart,
              onOpenSettings: cubit.openPermissionSettings,
            );
          }

          if (state.status == CameraViewStatus.error) {
            return PermissionErrorView(
              isPermissionView: false,
              permissionState: state.permissionState,
              failure: state.failure,
              onRetry: cubit.retryInitialize,
              onOpenSettings: cubit.openPermissionSettings,
            );
          }

          final session = state.session;

          return Stack(
            fit: StackFit.expand,
            children: [
              if (session != null)
                CameraPreviewView(session: session)
              else
                const ColoredBox(
                  color: Color(0xFF0A0A0B),
                  child: Center(
                    child: CircularProgressIndicator(
                      color: Color(0xFFF59E0B),
                    ),
                  ),
                ),
              SafeArea(
                child: Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                  child: Stack(
                    children: [
                      Align(
                        alignment: Alignment.topLeft,
                        child: TopReadoutBar(
                          settings: state.settings,
                          session: session,
                        ),
                      ),
                      Align(
                        alignment: Alignment.centerRight,
                        child: RightControlRail(
                          state: state,
                          onToggleLog: cubit.toggleLogEnabled,
                          onToggleStrengthDial: () =>
                              cubit.toggleDial(ActiveControlDial.logStrength),
                          onSwitchCamera: cubit.switchCamera,
                        ),
                      ),
                      if (state.activeDial == ActiveControlDial.logStrength)
                        Align(
                          alignment: Alignment.bottomCenter,
                          child: Padding(
                            padding: const EdgeInsets.only(right: 92),
                            child: StrengthSliderPanel(
                              strength: state.settings.logStrength,
                              logEnabled: state.settings.logEnabled,
                              locked: state.isLockedForRecording,
                              onChanged: cubit.setLogStrength,
                              onReset: cubit.resetLogStrength,
                            ),
                          ),
                        ),
                    ],
                  ),
                ),
              ),
              if (state.status == CameraViewStatus.loading && session != null)
                const Positioned(
                  top: 16,
                  right: 20,
                  child: SizedBox(
                    width: 18,
                    height: 18,
                    child: CircularProgressIndicator(
                      strokeWidth: 2,
                      color: Color(0xFFF59E0B),
                    ),
                  ),
                ),
            ],
          );
        },
      ),
    );
  }
}
