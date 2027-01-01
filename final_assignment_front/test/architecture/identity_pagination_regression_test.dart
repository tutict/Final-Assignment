import 'dart:convert';

import 'package:final_assignment_front/core/auth/auth_service.dart';
import 'package:final_assignment_front/core/auth/user_profile.dart';
import 'package:final_assignment_front/core/auth/user_profile_service.dart';
import 'package:final_assignment_front/core/theme/theme_controller.dart';
import 'package:final_assignment_front/core/network/api_client.dart';
import 'package:final_assignment_front/core/network/app_exception.dart';
import 'package:final_assignment_front/core/network/base_api_client.dart';
import 'package:final_assignment_front/features/api/appeal_management_controller_api.dart';
import 'package:final_assignment_front/features/dashboard/controllers/user_dashboard_screen_controller.dart';
import 'package:final_assignment_front/features/dashboard/controllers/manager_dashboard_controller.dart';
import 'package:final_assignment_front/features/dashboard/views/manager/pages/main_process/fine_list_page.dart';
import 'package:final_assignment_front/features/model/fine_information.dart';
import 'package:final_assignment_front/utils/widgets/form_fields.dart';
import 'package:final_assignment_front/features/dashboard/views/shared/widgets/page_auth_mixin.dart';
import 'package:final_assignment_front/features/dashboard/views/user/pages/main_process/user_appeal.dart';
import 'package:final_assignment_front/features/offense/controllers/offense_form_controller.dart';
import 'package:final_assignment_front/utils/services/auth_token_store.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:get/get.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:material_ui/material_ui.dart';
import 'package:shared_preferences/shared_preferences.dart';

String _token(Object roles, {bool expired = false}) {
  String encode(Object value) =>
      base64Url.encode(utf8.encode(jsonEncode(value))).replaceAll('=', '');
  final now = DateTime.now().millisecondsSinceEpoch ~/ 1000;
  return '${encode({'alg': 'HS256', 'typ': 'JWT'})}.'
      '${encode({'sub': 'audit-user', 'roles': roles, 'exp': now + (expired ? -60 : 3600)})}.signature';
}

class _Api with BaseApiClient {
  _Api(this.apiClient);
  @override
  final ApiClient apiClient;
}

class _Profiles extends UserProfileService {
  @override
  Future<UserProfile> getProfile() async => const UserProfile(
    authUserId: 101,
    username: 'audit-user',
    roles: ['USER'],
    driverId: 201,
    driverName: '审计司机',
  );
}

class _Dashboard extends UserDashboardController {
  @override
  Future<void> refreshUserData() async {}
}

class _Gate extends StatefulWidget {
  const _Gate({super.key});
  @override
  State<_Gate> createState() => _GateState();
}

class _SwitchingAuth extends AuthService {
  bool _first = true;
  @override
  Future<bool> ensureValidSession({bool redirectIfInvalid = false}) async {
    if (_first) {
      _first = false;
      await acceptLogin(
        accessToken: _token('USER'),
        refreshToken: 'new-refresh',
        profile: {
          'authUserId': 101,
          'username': 'new-user',
          'roles': ['USER'],
        },
      );
      return false;
    }
    return super.ensureValidSession(redirectIfInvalid: redirectIfInvalid);
  }
}

class _GateState extends State<_Gate> with PageAuthMixin {
  @override
  Widget build(BuildContext context) => const SizedBox();
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('plugins.it_nomads.com/flutter_secure_storage');
  final store = <String, String>{};

  setUp(() async {
    Get.testMode = true;
    SharedPreferences.setMockInitialValues({'driverName': '审计司机'});
    store.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
          final args = call.arguments as Map<Object?, Object?>?;
          final key = args?['key'] as String?;
          switch (call.method) {
            case 'read':
              return store[key];
            case 'write':
              store[key!] = args!['value'] as String;
              return null;
            case 'delete':
              store.remove(key);
              return null;
            case 'readAll':
              return Map<String, String>.of(store);
            case 'deleteAll':
              store.clear();
              return null;
            case 'containsKey':
              return store.containsKey(key);
          }
          return null;
        });
    await AuthTokenStore.instance.clearAll();
    Get.put<ThemeController>(ThemeController());
  });

  tearDown(() {
    Get.reset();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  for (final roles in <Object>[
    'USER',
    ['USER'],
  ]) {
    testWidgets('F1 appeal page accepts USER roles: $roles', (tester) async {
      await AuthTokenStore.instance.setJwtToken(_token(roles));
      Get.put<AuthService>(AuthService());
      Get.put<UserProfileService>(_Profiles());
      final requests = <http.Request>[];
      Get.put<ApiClient>(
        ApiClient(
          client: MockClient((request) async {
            requests.add(request);
            return http.Response('[]', 200);
          }),
        ),
      );
      Get.put<UserDashboardController>(_Dashboard());
      await tester.pumpWidget(const MaterialApp(home: UserAppealPage()));
      await tester.pumpAndSettle();
      expect(find.textContaining('权限不足：仅用户可访问此页面'), findsNothing);
      expect(
        requests.where((r) => r.url.path == '/api/appeals/my'),
        isNotEmpty,
      );
      expect(
        requests.where((r) => r.method == 'POST'),
        isEmpty,
        reason: 'Opening a page must not create a driver identity.',
      );
    });
  }

  test('F2 offense form recovers an expired access token once', () async {
    await AuthTokenStore.instance.setJwtToken(_token('ADMIN', expired: true));
    await AuthTokenStore.instance.setRefreshToken('synthetic-refresh');
    var calls = 0;
    Get.put<AuthService>(
      AuthService(
        client: MockClient((request) async {
          calls++;
          return http.Response(
            jsonEncode({'accessToken': _token('ADMIN')}),
            200,
          );
        }),
      ),
    );
    final form = OffenseFormController(mode: OffenseFormMode.create);
    addTearDown(form.onClose);
    expect(await form.validateJwtToken(), isTrue);
    expect(calls, 1);
  });

  for (final status in [503, 401]) {
    test(
      'offense form preserves transient sessions and clears rejected ones: $status',
      () async {
        final access = _token('ADMIN', expired: true);
        await AuthTokenStore.instance.setJwtToken(access);
        await AuthTokenStore.instance.setRefreshToken('synthetic-refresh');
        Get.put<AuthService>(
          AuthService(
            client: MockClient((request) async => http.Response('{}', status)),
          ),
        );
        final form = OffenseFormController(mode: OffenseFormMode.create);
        addTearDown(form.onClose);
        expect(await form.validateJwtToken(), isFalse);
        expect(
          await AuthTokenStore.instance.getRefreshToken(),
          status == 503 ? 'synthetic-refresh' : isNull,
        );
        if (status == 503) expect(form.errorMessage.value, contains('网络'));
      },
    );
  }

  testWidgets(
    'page auth exposes transient refresh failure without treating it as logout',
    (tester) async {
      await AuthTokenStore.instance.setJwtToken(_token('ADMIN', expired: true));
      await AuthTokenStore.instance.setRefreshToken('synthetic-refresh');
      Get.put<AuthService>(
        AuthService(
          client: MockClient((request) async => http.Response('{}', 503)),
        ),
      );
      final key = GlobalKey<_GateState>();
      await tester.pumpWidget(MaterialApp(home: _Gate(key: key)));
      await expectLater(
        key.currentState!.ensureFreshJwt(),
        throwsA(
          isA<AppException>().having(
            (e) => e.type,
            'type',
            AppErrorType.network,
          ),
        ),
      );
      expect(
        await AuthTokenStore.instance.getRefreshToken(),
        'synthetic-refresh',
      );
    },
  );

  testWidgets('appeal page retries a transient refresh failure and recovers', (
    tester,
  ) async {
    await AuthTokenStore.instance.setJwtToken(_token(['USER'], expired: true));
    await AuthTokenStore.instance.setRefreshToken('synthetic-refresh');
    var available = false;
    Get.put<AuthService>(
      AuthService(
        client: MockClient(
          (request) async => available
              ? http.Response(
                  jsonEncode({
                    'accessToken': _token(['USER']),
                  }),
                  200,
                )
              : http.Response('{}', 503),
        ),
      ),
    );
    Get.put<UserProfileService>(_Profiles());
    Get.put<UserDashboardController>(_Dashboard());
    final paths = <String>[];
    Get.put<ApiClient>(
      ApiClient(
        client: MockClient((request) async {
          paths.add(request.url.path);
          return http.Response('[]', 200);
        }),
      ),
    );
    await tester.pumpWidget(const MaterialApp(home: UserAppealPage()));
    await tester.pumpAndSettle();
    expect(find.text('重试'), findsOneWidget);
    expect(
      await AuthTokenStore.instance.getRefreshToken(),
      'synthetic-refresh',
    );
    available = true;
    await tester.tap(find.text('重试'));
    await tester.pumpAndSettle();
    expect(paths, contains('/api/appeals/my'));
  });

  test('obsolete failed session checks cannot reject a new login', () async {
    Get.put<UserProfileService>(UserProfileService());
    final auth = Get.put<AuthService>(_SwitchingAuth());
    await expectLater(auth.requireValidSession(), completes);
    expect(await AuthTokenStore.instance.getRefreshToken(), 'new-refresh');
  });

  testWidgets('fine submit catches transient refresh failure without writing', (
    tester,
  ) async {
    await AuthTokenStore.instance.setJwtToken(_token('ADMIN'));
    await AuthTokenStore.instance.setRefreshToken('synthetic-refresh');
    Get.put<AuthService>(
      AuthService(
        client: MockClient((request) async => http.Response('{}', 503)),
      ),
    );
    final writes = <http.Request>[];
    Get.put<ApiClient>(
      ApiClient(
        client: MockClient((request) async {
          if (request.method != 'GET') writes.add(request);
          return http.Response('[]', 200);
        }),
      ),
    );
    Get.put<UserProfileService>(_Profiles());
    Get.put<ManagerDashboardController>(ManagerDashboardController());
    await tester.pumpWidget(
      const MaterialApp(
        home: AddFinePage(
          isEditMode: true,
          fine: FineInformation(
            fineId: 1,
            offenseId: 2,
            fineAmount: 10,
            payee: '审计司机',
            fineTime: '2026-12-01',
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    await tester.enterText(
      find.descendant(
        of: find.byWidgetPredicate(
          (widget) =>
              widget is AppAutocompleteField<Map<String, dynamic>> &&
              widget.label == '车牌号',
        ),
        matching: find.byType(TextFormField),
      ),
      'TEST123',
    );
    await tester.pumpAndSettle();
    expect(tester.state<FormState>(find.byType(Form)).validate(), isTrue);
    await AuthTokenStore.instance.setJwtToken(_token('ADMIN', expired: true));
    await tester.tap(find.text('保存'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    expect(tester.takeException(), isNull);
    expect(find.textContaining('登录状态续期失败'), findsOneWidget);
    expect(writes, isEmpty);
    expect(
      await AuthTokenStore.instance.getRefreshToken(),
      'synthetic-refresh',
    );
  });

  test(
    'repeated server page cannot satisfy a total with duplicate records',
    () async {
      final api = _Api(
        ApiClient(
          client: MockClient(
            (request) async => http.Response(
              jsonEncode({
                'content': List.generate(100, (i) => {'id': i}),
                'total': 200,
                'page': 0,
                'size': 100,
              }),
              200,
            ),
          ),
        ),
      );
      await expectLater(
        api.requestAllPages('/api/vehicles', (json) => json),
        throwsA(isA<AppException>()),
      );
    },
  );

  test('F3 all-pages rejects a known total beyond the row budget', () async {
    final api = _Api(
      ApiClient(
        client: MockClient((request) async {
          final page = int.parse(request.url.queryParameters['page']!);
          return http.Response(
            jsonEncode({
              'content': List.generate(100, (i) => {'id': page * 100 + i}),
              'total': 550,
              'page': page,
              'size': 100,
            }),
            200,
          );
        }),
      ),
    );
    await expectLater(
      api.requestAllPages('/api/vehicles', (json) => json),
      throwsA(isA<AppException>()),
    );
  });

  test('F4 manager appeals reject an exhausted page budget', () async {
    final api = AppealManagementControllerApi(
      ApiClient(
        client: MockClient((request) async {
          final page = int.parse(request.url.queryParameters['page']!);
          return http.Response(
            jsonEncode({
              'content': List.generate(2, (i) => {'appealId': page * 2 + i}),
              'total': 5,
              'page': page,
              'size': 2,
            }),
            200,
          );
        }),
      ),
    );
    await expectLater(
      api.listAllAppealsPaged(pageSize: 2, maxPages: 2),
      throwsA(isA<AppException>()),
    );
  });
}
