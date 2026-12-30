import 'dart:async';
import 'package:final_assignment_front/core/network/api_client.dart';
import 'package:final_assignment_front/utils/services/auth_token_store.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:web_socket_channel/web_socket_channel.dart';

class TestSocket implements WebSocketChannel {
  final input = StreamController<dynamic>();
  @override final sink = TestSocketSink();
  @override Stream<dynamic> get stream => input.stream;
  @override Future<void> get ready => Future.value();
  @override dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}
class TestSocketSink implements WebSocketSink {
  bool closed = false;
  @override Future<void> close([int? closeCode, String? closeReason]) async { closed = true; }
  @override void add(dynamic event) {}
  @override dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}
class SocketClient extends ApiClient {
  final sockets = <TestSocket>[];
  @override WebSocketChannel connectWebSocketFactory(Uri uri, {Map<String, dynamic>? headers}) {
    final socket = TestSocket(); sockets.add(socket); return socket;
  }
}
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  setUp(() async {
    SharedPreferences.setMockInitialValues({});
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(
      const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'), (_) async => null);
    await AuthTokenStore.instance.setJwtToken('test-token');
  });
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(
      const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'), null);
  });
  testWidgets('manual close cancels an already scheduled reconnect', (tester) async {
    final client = SocketClient();
    // Transport-only fixture: no AuthService, so no token or network is needed.
    await client.connectWebSocket('/eventbus/websocket', const []);
    unawaited(client.sockets.first.input.close());
    await tester.pump();
    client.closeWebSocket();
    await tester.pump(const Duration(seconds: 2));
    expect(client.sockets.length, 1);
    client.closeWebSocket();
  });
}
