import 'dart:async';
import 'dart:convert';

import 'package:final_assignment_front/app/application_event_coordinator.dart';
import 'package:final_assignment_front/core/auth/auth_service.dart';
import 'package:final_assignment_front/core/auth/user_profile_service.dart';
import 'package:final_assignment_front/core/network/api_client.dart';
import 'package:final_assignment_front/core/network/realtime_connection_failure.dart';
import 'package:final_assignment_front/core/realtime/business_event_listener.dart';
import 'package:final_assignment_front/utils/services/auth_token_store.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:get/get.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:web_socket_channel/web_socket_channel.dart';

class _Auth extends AuthService {
  SessionRefreshStatus status = SessionRefreshStatus.transientFailure;
  int rejected = 0;
  @override
  Future<bool> ensureValidSession({bool redirectIfInvalid = false}) async =>
      true;
  @override
  Future<SessionRefreshStatus> refreshSession() async => status;
  @override
  Future<void> handleUnauthorized({
    String? source,
    int? expectedRevision,
  }) async {
    if (expectedRevision == null || expectedRevision == sessionRevision) {
      rejected++;
    }
  }
}

class _Sink implements WebSocketSink {
  @override
  void add(dynamic event) {}
  @override
  Future<void> close([int? closeCode, String? closeReason]) async {}
  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

class _Socket implements WebSocketChannel {
  _Socket(this.failReady, this.emitAuthError);
  final bool failReady;
  final bool emitAuthError;
  final input = StreamController<dynamic>();
  @override
  final sink = _Sink();
  @override
  Stream<dynamic> get stream => input.stream;
  @override
  Future<void> get ready {
    if (emitAuthError) {
      scheduleMicrotask(() => input.addError(StateError('401 handshake')));
    }
    return failReady
        ? Future<void>.error(StateError('connection unavailable'))
        : Future<void>.value();
  }

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

class _Client extends ApiClient {
  final sockets = <_Socket>[];
  bool failConnections = false;
  int authErrorsRemaining = 0;
  @override
  WebSocketChannel connectWebSocketFactory(
    Uri uri, {
    Map<String, dynamic>? headers,
  }) {
    final emitAuthError = authErrorsRemaining > 0;
    if (emitAuthError) authErrorsRemaining--;
    final socket = _Socket(failConnections, emitAuthError);
    sockets.add(socket);
    return socket;
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const storage = MethodChannel('plugins.it_nomads.com/flutter_secure_storage');
  setUp(() async {
    Get.testMode = true;
    SharedPreferences.setMockInitialValues({});
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(storage, (_) async => null);
    await AuthTokenStore.instance.setJwtToken('synthetic-token');
    await AuthTokenStore.instance.setRefreshToken('synthetic-refresh');
  });
  tearDown(() {
    Get.reset();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(storage, null);
  });

  testWidgets('transient auth disconnect retries without a logout event', (
    tester,
  ) async {
    Get.put<AuthService>(_Auth());
    final client = _Client();
    addTearDown(client.closeWebSocket);
    final failures = <RealtimeConnectionFailure>[];
    final subscription = client.realtimeFailures.listen(failures.add);
    addTearDown(subscription.cancel);
    var recovered = 0;
    client.onReconnected = () => recovered++;
    await client.connectWebSocket('/eventbus/websocket', const []);
    client.sockets.first.input.addError(StateError('401 handshake'));
    await tester.pump();
    expect(failures, isEmpty);
    expect(
      await AuthTokenStore.instance.getRefreshToken(),
      'synthetic-refresh',
    );
    await tester.pump(const Duration(seconds: 1));
    await tester.pump();
    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    expect(client.sockets, hasLength(2));
    expect(recovered, 1);
    expect(failures, isEmpty);
  });

  testWidgets('rejected refresh produces one application-owned recovery', (
    tester,
  ) async {
    final auth = Get.put<AuthService>(
      _Auth()..status = SessionRefreshStatus.rejected,
    ) as _Auth;
    final profiles = Get.put(UserProfileService());
    final client = _Client();
    addTearDown(client.closeWebSocket);
    final events = Get.put(BusinessEventListener(apiClient: client));
    final notices = <String>[];
    Get.put(
      ApplicationEventCoordinator(
        apiClient: client,
        businessEvents: events,
        authService: auth,
        profiles: profiles,
        notify: (title, message) => notices.add(message),
      ),
    );
    await client.connectWebSocket('/eventbus/websocket', const []);
    client.sockets.first.input.addError(StateError('401 handshake'));
    await tester.pump(const Duration(seconds: 1));
    await tester.pump();
    await tester.pump();
    expect(auth.rejected, 1);
    expect(client.isWebSocketConnected, isFalse);
    expect(notices, isEmpty);
    await tester.pump(const Duration(seconds: 3));
    expect(client.sockets, hasLength(1));
  });

  testWidgets('reconnect budget emits one failure and never keeps retrying', (
    tester,
  ) async {
    final client = _Client();
    addTearDown(client.closeWebSocket);
    final failures = <RealtimeConnectionFailure>[];
    final subscription = client.realtimeFailures.listen(failures.add);
    addTearDown(subscription.cancel);
    await client.connectWebSocket('/eventbus/websocket', const []);
    client.failConnections = true;
    unawaited(client.sockets.first.input.close());
    await tester.pump();
    for (final seconds in [1, 2, 4, 8, 16]) {
      await tester.pump(Duration(seconds: seconds));
      await tester.pump();
    }
    expect(client.sockets, hasLength(6));
    expect(failures.single.kind, RealtimeFailureKind.retryExhausted);
    await tester.pump(const Duration(seconds: 60));
    expect(client.sockets, hasLength(6));
    expect(failures, hasLength(1));
  });

  testWidgets(
    'typed async operation failures notify once and ignore old accounts',
    (tester) async {
      final auth = Get.put<AuthService>(_Auth());
      final profiles = Get.put(UserProfileService());
      final client = _Client();
      addTearDown(client.closeWebSocket);
      final events = Get.put(BusinessEventListener(apiClient: client));
      final notices = <String>[];
      Get.put(
        ApplicationEventCoordinator(
          apiClient: client,
          businessEvents: events,
          authService: auth,
          profiles: profiles,
          notify: (title, message) => notices.add(message),
        ),
      );
      await events.startListening();
      client.sockets.first.input.add(
        jsonEncode({
          'type': 'ASYNC_OPERATION_FAILED',
          'message': 'synthetic async failure',
        }),
      );
      await tester.pump();
      await tester.pump();
      expect(notices, ['synthetic async failure']);
      events.operationFailures.add(
        AsyncOperationFailure(
          message: 'old account',
          profileRevision: profiles.sessionRevision.value,
        ),
      );
      profiles.clearSession();
      await tester.pump();
      expect(notices, ['synthetic async failure']);
    },
  );

  testWidgets('successful refresh cannot bypass the handshake retry budget', (
    tester,
  ) async {
    Get.put<AuthService>(_Auth()..status = SessionRefreshStatus.success);
    final client = _Client();
    addTearDown(client.closeWebSocket);
    final failures = <RealtimeConnectionFailure>[];
    final subscription = client.realtimeFailures.listen(failures.add);
    addTearDown(subscription.cancel);
    await client.connectWebSocket('/eventbus/websocket', const []);
    // The fixture caps emitted auth errors so a broken implementation cannot
    // hang the test runner with an infinite microtask chain.
    client.failConnections = true;
    client.authErrorsRemaining = 12;
    client.sockets.first.input.addError(StateError('401 handshake'));
    await tester.pump();
    for (final seconds in [1, 2, 4, 8, 16]) {
      await tester.pump(Duration(seconds: seconds));
      await tester.pump();
    }
    expect(client.sockets, hasLength(6));
    expect(failures.single.kind, RealtimeFailureKind.retryExhausted);
    await tester.pump(const Duration(seconds: 60));
    expect(client.sockets, hasLength(6));
  });

  testWidgets('manual close gives a new session its own reconnect budget', (
    tester,
  ) async {
    Get.put<AuthService>(_Auth()..status = SessionRefreshStatus.success);
    final client = _Client();
    addTearDown(client.closeWebSocket);
    final failures = <RealtimeConnectionFailure>[];
    final subscription = client.realtimeFailures.listen(failures.add);
    addTearDown(subscription.cancel);
    await client.connectWebSocket('/eventbus/websocket', const []);
    client.failConnections = true;
    unawaited(client.sockets.first.input.close());
    await tester.pump();
    for (final seconds in [1, 2, 4, 8, 16]) {
      await tester.pump(Duration(seconds: seconds));
      await tester.pump();
    }
    expect(failures, hasLength(1));
    expect(client.sockets, hasLength(6));
    client.closeWebSocket();
    client.authErrorsRemaining = 1;
    await expectLater(
      client.connectWebSocket('/eventbus/websocket', const []),
      throwsA(isA<StateError>()),
    );
    await tester.pump();
    client.failConnections = false;
    var recovered = 0;
    client.onReconnected = () => recovered++;
    await tester.pump(const Duration(seconds: 1));
    await tester.pump();
    expect(client.sockets, hasLength(8));
    expect(recovered, 1);
    expect(failures, hasLength(1));
  });
}
