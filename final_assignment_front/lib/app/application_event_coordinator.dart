import 'dart:async';

import 'package:final_assignment_front/core/auth/auth_service.dart';
import 'package:final_assignment_front/core/auth/user_profile_service.dart';
import 'package:final_assignment_front/core/network/api_client.dart';
import 'package:final_assignment_front/core/network/realtime_connection_failure.dart';
import 'package:final_assignment_front/core/realtime/business_event_listener.dart';
import 'package:final_assignment_front/core/utils/app_logger.dart';
import 'package:get/get.dart';

/// Owns notifications and login recovery for background application events.
class ApplicationEventCoordinator extends GetxService {
  ApplicationEventCoordinator({
    required this.apiClient,
    required this.businessEvents,
    required this.authService,
    required this.profiles,
    void Function(String title, String message)? notify,
  }) : _notify = notify ?? _showNotice;

  final ApiClient apiClient;
  final BusinessEventListener businessEvents;
  final AuthService authService;
  final UserProfileService profiles;
  final void Function(String, String) _notify;
  StreamSubscription<RealtimeConnectionFailure>? _connectionSubscription;
  StreamSubscription<AsyncOperationFailure>? _operationSubscription;

  @override
  void onInit() {
    super.onInit();
    _connectionSubscription = apiClient.realtimeFailures.listen((failure) {
      unawaited(
        _handleConnectionFailure(failure)
            .catchError((Object error, StackTrace trace) {
              AppLogger.error(
                'Background session recovery failed: $error',
                stackTrace: trace,
              );
            }),
      );
    });
    _operationSubscription = businessEvents.operationFailures.stream.listen((
      failure,
    ) {
      if (failure.profileRevision != profiles.sessionRevision.value) return;
      _notify('操作提示', failure.message);
    });
  }

  Future<void> _handleConnectionFailure(
    RealtimeConnectionFailure failure,
  ) async {
    if (failure.sessionRevision != null &&
        failure.sessionRevision != authService.sessionRevision) {
      return;
    }
    switch (failure.kind) {
      case RealtimeFailureKind.sessionRejected:
        await authService.handleUnauthorized(
          source: 'WebSocket',
          expectedRevision: failure.sessionRevision,
        );
      case RealtimeFailureKind.retryExhausted:
        _notify('实时连接', failure.error.message);
    }
  }

  static void _showNotice(String title, String message) {
    if (Get.overlayContext == null) return;
    Get.snackbar(title, message, duration: const Duration(seconds: 5));
  }

  @override
  void onClose() {
    _connectionSubscription?.cancel();
    _operationSubscription?.cancel();
    super.onClose();
  }
}
