import 'dart:async';
import 'dart:convert';
import 'package:final_assignment_front/core/auth/user_profile.dart';
import 'package:final_assignment_front/core/auth/user_profile_service.dart';

import 'package:final_assignment_front/core/network/api_client.dart';
import 'package:final_assignment_front/core/utils/app_logger.dart';
import 'package:get/get.dart';

class AppealStatusChange {
  const AppealStatusChange({
    required this.appealId,
    required this.newStatus,
    this.updatedAt,
  });

  final int appealId;
  final String newStatus;
  final DateTime? updatedAt;

  factory AppealStatusChange.fromJson(Map<String, dynamic> json) {
    return AppealStatusChange(
      appealId: _asInt(json['appealId']),
      newStatus: json['newStatus']?.toString() ?? '',
      updatedAt: DateTime.tryParse(json['updatedAt']?.toString() ?? ''),
    );
  }
}

class PaymentStatusChange {
  const PaymentStatusChange({
    required this.paymentId,
    required this.newStatus,
    this.fineId,
    this.updatedAt,
    this.settlementStatus,
  });

  final int paymentId;
  final int? fineId;
  final String newStatus;
  final DateTime? updatedAt;
  final String? settlementStatus;

  factory PaymentStatusChange.fromJson(Map<String, dynamic> json) {
    return PaymentStatusChange(
      paymentId: _asInt(json['paymentId']),
      fineId: _nullableInt(json['fineId']),
      newStatus: json['newStatus']?.toString() ?? '',
      updatedAt: DateTime.tryParse(json['updatedAt']?.toString() ?? ''),
      settlementStatus: json['settlementStatus']?.toString(),
    );
  }
}

class AsyncOperationFailure {
  const AsyncOperationFailure({required this.message, required this.profileRevision});

  final String message;
  final int profileRevision;
}

class BusinessEventListener extends GetxService {
  BusinessEventListener({ApiClient? apiClient})
      : _apiClient = apiClient ?? ApiClient.defaultClient {
    _resumeOnReconnect=()=>_started ? resumeSubscriptions() : null;
    _apiClient.onReconnected = _resumeOnReconnect;
  }
  late final void Function() _resumeOnReconnect;

  final ApiClient _apiClient;
  StreamSubscription<String>? _wsSubscription;
  bool _started = false;
  int _revision = 0;
  Future<void>? _starting;
  Worker? _sessionWorker;
  Worker? _profileWorker;

  @override
  void onInit() {
    super.onInit();
    if (Get.isRegistered<UserProfileService>()) {
      final profiles = Get.find<UserProfileService>();
      _sessionWorker = ever(profiles.sessionRevision, (_) => stopListening());
      _profileWorker = ever<UserProfile?>(profiles.profile, (profile) {
        if (profile == null) return;
        unawaited(startListening().catchError((Object error) {
          AppLogger.error('Business WebSocket connection failed: $error');
        }));
      });
    }
  }

  final appealStatusChanges = StreamController<AppealStatusChange>.broadcast();
  final paymentStatusChanges =
      StreamController<PaymentStatusChange>.broadcast();
  final reconnectSignal = StreamController<void>.broadcast();
  final operationFailures = StreamController<AsyncOperationFailure>.broadcast();

  Future<void> startListening() {
    if (_started) {
      return Future<void>.value();
    }
    if (_starting != null) return _starting!;
    late final Future<void> starting;
    starting = _startListening(_revision).whenComplete(() {
      if (identical(_starting, starting)) _starting = null;
    });
    _starting = starting;
    return starting;
  }

  Future<void> _startListening(int revision) async {
    final subscription = _apiClient.wsMessageStream.listen(
      (message) { if (revision == _revision) _handleMessage(message); },
      onError: (Object error) {
        AppLogger.error('Business WebSocket listener error: $error');
      },
    );
    _wsSubscription = subscription;

    try {
      await _apiClient.connectWebSocket('/eventbus/websocket', const []);
      if (revision != _revision) { await subscription.cancel(); return; }
      if (!_apiClient.isWebSocketConnected) throw StateError('Business WebSocket is not connected');
      _started = true;
    } catch (error) {
      await subscription.cancel();
      if (revision != _revision) return;
      _wsSubscription = null;
      AppLogger.error('Business WebSocket connection failed: $error');
      rethrow;
    }
  }

  void stopListening() {
    _revision++;
    _started = false;
    _starting = null;
    unawaited(_wsSubscription?.cancel() ?? Future<void>.value());
    _wsSubscription = null;
    _apiClient.closeWebSocket();
  }

  void _handleMessage(String message) {
    try {
      final data = jsonDecode(message) as Map<String, dynamic>;
      final type = data['type'] as String?;
      switch (type) {
        case 'APPEAL_STATUS_CHANGED':
          appealStatusChanges.add(AppealStatusChange.fromJson(data));
          break;
        case 'PAYMENT_STATUS_CHANGED':
          paymentStatusChanges.add(PaymentStatusChange.fromJson(data));
          break;
        case 'ASYNC_OPERATION_FAILED':
          operationFailures.add(AsyncOperationFailure(
            message: data['message']?.toString() ?? '操作处理失败，请刷新页面确认',
            profileRevision: Get.isRegistered<UserProfileService>()
                ? Get.find<UserProfileService>().sessionRevision.value : 0,
          ));
          break;
        default:
          AppLogger.debug('Ignored business WebSocket event: $data');
      }
    } catch (error) {
      AppLogger.error('Failed to parse business WebSocket event: $error');
    }
  }

  void resumeSubscriptions() {
    if (!_started) return;
    AppLogger.debug(
      'BusinessEventListener: resuming subscriptions after reconnect',
    );
    _notifyReconnected();
  }

  void _notifyReconnected() {
    if (!reconnectSignal.isClosed) {
      reconnectSignal.add(null);
    }
  }

  @override
  void onClose() {
    _sessionWorker?.dispose();
    _profileWorker?.dispose();
    if(identical(_apiClient.onReconnected,_resumeOnReconnect)) _apiClient.onReconnected=null;
    stopListening();
    appealStatusChanges.close();
    paymentStatusChanges.close();
    reconnectSignal.close();
    operationFailures.close();
    super.onClose();
  }
}

int _asInt(dynamic value) {
  return _nullableInt(value) ?? 0;
}

int? _nullableInt(dynamic value) {
  if (value == null) {
    return null;
  }
  if (value is int) {
    return value;
  }
  if (value is num) {
    return value.toInt();
  }
  return int.tryParse(value.toString());
}
