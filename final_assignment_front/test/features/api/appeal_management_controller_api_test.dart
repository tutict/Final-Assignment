import 'dart:convert';

import 'package:final_assignment_front/core/network/api_client.dart';
import 'package:final_assignment_front/core/network/app_exception.dart';
import 'package:final_assignment_front/features/api/appeal_management_controller_api.dart';
import 'package:final_assignment_front/utils/services/auth_token_store.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:shared_preferences/shared_preferences.dart';

// Exercise the real API/transport boundary, including page metadata.
class _FakeAppealManagementApi extends AppealManagementControllerApi {
  _FakeAppealManagementApi(Map<int, int> rows, {int? serverSize})
    : this._(rows, [], serverSize);

  _FakeAppealManagementApi._(
    Map<int, int> rows,
    this.requestedPages,
    int? serverSize,
  ) : super(
        ApiClient(
          client: MockClient((request) async {
            final page = int.parse(request.url.queryParameters['page']!);
            final size =
                serverSize ?? int.parse(request.url.queryParameters['size']!);
            requestedPages.add(page);
            final content = List.generate(
              rows[page] ?? 0,
              (index) => {'appealId': page * 1000 + index},
            );
            return http.Response(
              jsonEncode(
                request.url.path.endsWith('/my')
                    ? content
                    : {
                        'content': content,
                        'total': rows.values.fold<int>(
                          0,
                          (sum, count) => sum + count,
                        ),
                        'page': page,
                        'size': size,
                      },
              ),
              200,
            );
          }),
        ),
      );

  final List<int> requestedPages;
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('plugins.it_nomads.com/flutter_secure_storage');
  setUp(() async {
    SharedPreferences.setMockInitialValues(<String, Object>{});
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (_) async => null);
    await AuthTokenStore.instance.clearAll();
  });
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  test('Spring本人申诉忽略当前页长度形式的total，保留105条', () async {
    final pages = <int>[];
    final api = AppealManagementControllerApi(ApiClient(client: MockClient((request) async {
      final page = int.parse(request.url.queryParameters['page']!);
      pages.add(page);
      final count = page == 1 ? 100 : 5;
      return http.Response(jsonEncode({'success': true, 'data': {
        'content': List.generate(count, (i) => {'appealId': page * 1000 + i}),
        'total': count, 'page': page, 'size': 100,
      }}), 200);
    })));
    final rows = await api.listMyAppealsPaged();
    expect(rows, hasLength(105));
    expect(pages, [1, 2]);
  });

  test('本人申诉读取第二页，保留全部55条', () async {
    final api = _FakeAppealManagementApi({1: 50, 2: 5});
    final appeals = await api.listMyAppealsPaged(pageSize: 50);
    expect(api.requestedPages, [1, 2]);
    expect(appeals, hasLength(55));
  });

  test('本人申诉达到加载上限时显式报错', () async {
    final api = _FakeAppealManagementApi({1: 50});
    await expectLater(
      api.listMyAppealsPaged(pageSize: 50, maxPages: 1),
      throwsA(isA<AppException>()),
    );
  });

  test('listAllAppealsPaged 逐页拉取直到真实总数', () async {
    final api = _FakeAppealManagementApi({1: 100, 2: 45});
    final appeals = await api.listAllAppealsPaged();
    expect(api.requestedPages, [1, 2]);
    expect(appeals, hasLength(145));
  });

  test('listAllAppealsPaged 首页不足时立即停止', () async {
    final api = _FakeAppealManagementApi({1: 12});
    final appeals = await api.listAllAppealsPaged();
    expect(api.requestedPages, [1]);
    expect(appeals, hasLength(12));
  });

  test('服务端缩小页大小仍保留全部45条', () async {
    final api = _FakeAppealManagementApi({1: 20, 2: 20, 3: 5}, serverSize: 20);
    final appeals = await api.listAllAppealsPaged();
    expect(api.requestedPages, [1, 2, 3]);
    expect(appeals, hasLength(45));
  });

  test('真实总数证明恰好达到上限时允许完整返回', () async {
    final api = _FakeAppealManagementApi({1: 50});
    final appeals = await api.listAllAppealsPaged(pageSize: 50, maxPages: 1);
    expect(appeals, hasLength(50));
  });
}
