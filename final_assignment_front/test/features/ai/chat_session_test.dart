import 'dart:async';
import 'package:final_assignment_front/core/auth/user_profile_service.dart';
import 'package:final_assignment_front/features/ai/ai_chat_api.dart';
import 'package:final_assignment_front/features/api/chat_controller_api.dart';
import 'package:final_assignment_front/features/dashboard/controllers/chat_controller.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:get/get.dart';
import 'package:shared_preferences/shared_preferences.dart';

class RecordingChatApi extends ChatControllerApi {
  final streams = <StreamController<ChatStreamChunk>>[];
  final tokens = <CancelToken>[];
  final sessions = <String?>[];
  @override
  Stream<ChatStreamChunk> streamChatChunks(String message, bool webSearch, {
    String? sessionKey, Map<String, Object?> metadata = const {}, CancelToken? cancelToken,
  }) {
    final stream = StreamController<ChatStreamChunk>();
    streams.add(stream);
    tokens.add(cancelToken!);
    sessions.add(sessionKey);
    return stream.stream;
  }
}
class TestChatController extends ChatController {
  TestChatController(this._api);
  final RecordingChatApi _api;
  @override RecordingChatApi get chatApi => _api;
}
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  setUp(() { Get.reset(); SharedPreferences.setMockInitialValues({}); });
  tearDown(() => Get.reset());
  testWidgets('clearing history cancels the active stream', (tester) async {
    final api = RecordingChatApi();
    final chat = Get.put(TestChatController(api));
    chat.textController.text = 'first';
    final pending = chat.sendMessage();
    await tester.pump();
    chat.clearMessages();
    expect(api.tokens.single.isCanceled, isTrue);
    expect(chat.isStreaming.value, isFalse);
    await tester.pump();
    await tester.runAsync(() => pending);
    chat.onClose();
  });
  testWidgets('account changes discard history and fence old word streaming', (tester) async {
    final profile = Get.put(UserProfileService());
    await profile.persistFromLoginResponse({'authUserId': 1, 'username': 'first', 'roles': ['ADMIN']});
    final api = RecordingChatApi();
    final chat = Get.put(TestChatController(api));
    chat.textController.text = 'first';
    final first = chat.sendMessage();
    api.streams.single.add(const ChatStreamChunk(text: '旧账户 消息 尾部', sessionKey: 'old-session'));
    await tester.pump();
    await profile.persistFromLoginResponse({'authUserId': 2, 'username': 'second', 'roles': ['USER']});
    await tester.pump();
    expect(chat.messages, isEmpty);
    expect(chat.userRole.value, 'USER');
    expect(api.tokens.first.isCanceled, isTrue);
    chat.textController.text = 'second';
    final second = chat.sendMessage();
    await tester.pump(const Duration(milliseconds: 400));
    // Dart's already-completed subscription cancellation future can be created
    // outside Flutter's fake-clock zone; drain real microtasks as well.
    await tester.runAsync(() => first);
    expect(api.sessions.last, isNull);
    expect(chat.messages.where((m) => m.formalContent.contains('旧账户')), isEmpty);
    expect(chat.isStreaming.value, isTrue, reason: 'old cleanup must not stop the new stream');
    api.streams.last.add(const ChatStreamChunk(text: 'new reply'));
    await tester.pump(const Duration(seconds: 1));
    unawaited(api.streams.last.close());
    await tester.pump();
    chat.stopStreaming();
    for (var i = 0; i < 5; i++) {
      await tester.pump(const Duration(milliseconds: 200));
    }
    await tester.runAsync(() => second);
    chat.onClose();
  });
}
