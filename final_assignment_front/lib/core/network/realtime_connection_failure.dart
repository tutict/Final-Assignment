import 'app_exception.dart';

enum RealtimeFailureKind { sessionRejected, retryExhausted }

/// A background connection failure; presentation belongs to the application.
class RealtimeConnectionFailure {
  const RealtimeConnectionFailure({
    required this.kind,
    required this.error,
    this.sessionRevision,
  });

  final RealtimeFailureKind kind;
  final AppException error;
  final int? sessionRevision;
}
