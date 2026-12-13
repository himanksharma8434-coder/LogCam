import 'package:equatable/equatable.dart';

/// Typed failure representing permission, hardware, or platform channel errors.
class AppFailure extends Equatable {
  const AppFailure({
    required this.code,
    required this.message,
  });

  final String code;
  final String message;

  bool get isPermissionDenied => code == 'PERMISSION_DENIED';

  @override
  List<Object?> get props => [code, message];
}
