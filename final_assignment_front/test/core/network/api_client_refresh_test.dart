import 'dart:async';
import 'dart:convert';

import 'package:final_assignment_front/core/auth/auth_service.dart';
import 'package:final_assignment_front/features/api/auth_controller_api.dart';
import 'package:final_assignment_front/core/auth/user_profile_service.dart';
import 'package:final_assignment_front/core/theme/theme_controller.dart';
import 'package:final_assignment_front/features/dashboard/controllers/user_dashboard_screen_controller.dart';
import 'package:final_assignment_front/features/dashboard/controllers/manager_dashboard_controller.dart';
import 'package:material_ui/material_ui.dart';
import 'package:final_assignment_front/core/network/api_client.dart';
import 'package:final_assignment_front/core/network/interceptor.dart';
import 'package:final_assignment_front/core/config/app_config.dart';
import 'package:final_assignment_front/config/routes/app_routes.dart';
import 'package:final_assignment_front/core/network/app_exception.dart';
import 'package:final_assignment_front/utils/services/auth_token_store.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:get/get.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:shared_preferences/shared_preferences.dart';

/// Behavior of [ApiClient] when a bearer request hits 401 and the refresh
/// attempt itself fails transiently: the session must survive, and the caller
/// must see a retryable error instead of a forced logout.
class _RecordingAuthService extends AuthService {
  _RecordingAuthService({super.client});

  int unauthorizedCalls = 0;

  @override
  Future<void> handleUnauthorized({
    String? source,
    int? expectedRevision,
  }) async {
    unauthorizedCalls++;
    await clearTokens();
  }
}

class _PausedRedirectAuthService extends AuthService {
  _PausedRedirectAuthService({super.client});
  final redirectStarted = Completer<void>();
  final resumeRedirect = Completer<void>();
  int unauthorizedCalls = 0;

  @override
  Future<void> handleUnauthorized({
    String? source,
    int? expectedRevision,
  }) async {
    unauthorizedCalls++;
    await super.handleUnauthorized(
      source: source,
      expectedRevision: expectedRevision,
    );
  }

  @override
  Future<void> redirectToLogin({
    bool clearStoredTokens = true,
    int? expectedRevision,
  }) async {
    if (clearStoredTokens) await clearTokens();
    if (!redirectStarted.isCompleted) redirectStarted.complete();
    await resumeRedirect.future;
  }
}

class _PausedDeviceInfo extends DeviceInfoService {
  final started = Completer<void>();
  final result = Completer<String>();
  @override
  Future<String> getPublicIp({bool forceRefresh = false}) {
    if (!started.isCompleted) started.complete();
    return result.future;
  }
}

class _PausedClearAuthService extends AuthService {
  _PausedClearAuthService({super.client});
  final cleared = Completer<void>();
  final resume = Completer<void>();
  @override
  Future<void> clearTokens() async {
    await super.clearTokens();
    if (!cleared.isCompleted) {
      cleared.complete();
    }
    await resume.future;
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const secureChannel = MethodChannel(
    'plugins.it_nomads.com/flutter_secure_storage',
  );
  final secureStore = <String, String>{};

  String encodeSegment(Map<String, dynamic> json) =>
      base64Url.encode(utf8.encode(jsonEncode(json))).replaceAll('=', '');

  String buildJwt({required Duration expiresIn}) {
    final now = DateTime.now();
    final header = encodeSegment({'alg': 'HS256', 'typ': 'JWT'});
    final payload = encodeSegment({
      'sub': 'testuser',
      'roles': 'USER',
      'iat': now.millisecondsSinceEpoch ~/ 1000,
      'exp': now.add(expiresIn).millisecondsSinceEpoch ~/ 1000,
    });
    return '$header.$payload.test-signature';
  }

  setUp(() async {
    Get.reset();
    SharedPreferences.setMockInitialValues(<String, Object>{});
    secureStore.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(secureChannel, (call) async {
          final args = call.arguments as Map<Object?, Object?>?;
          final key = args?['key'] as String?;
          switch (call.method) {
            case 'read':
              return secureStore[key];
            case 'write':
              secureStore[key!] = args!['value'] as String;
              return null;
            case 'delete':
              secureStore.remove(key);
              return null;
            case 'readAll':
              return Map<String, String>.of(secureStore);
            case 'deleteAll':
              secureStore.clear();
              return null;
            case 'containsKey':
              return secureStore.containsKey(key);
          }
          return null;
        });
    await AuthTokenStore.instance.clearAll();
  });

  tearDown(() {
    Get.reset();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(secureChannel, null);
  });

  test('password API sends text plain exactly without JSON quotes', () async {
    await AuthTokenStore.instance.setJwtToken(
      buildJwt(expiresIn: const Duration(hours: 2)),
    );
    await AuthTokenStore.instance.setRefreshToken('test-refresh');
    final bodies = <String>[];
    final client = MockClient((request) async {
      bodies.add(request.body);
      expect(request.headers['content-type'], startsWith('text/plain'));
      return http.Response('', 204);
    });
    final api = AuthControllerApi(ApiClient(client: client));
    for (final password in ['  abcdefgh  ', '"abcdefgh"']) {
      await api.updateCurrentPassword(
        newPassword: password,
        idempotencyKey: 'password-text-contract',
      );
    }
    expect(bodies, ['  abcdefgh  ', '"abcdefgh"']);
  });

  testWidgets(
    'a reused dashboard switches to the newly authenticated profile',
    (tester) async {
      await tester.pumpWidget(const GetMaterialApp(home: SizedBox()));
      Get.put(ThemeController());
      await AuthTokenStore.instance.setJwtToken(
        buildJwt(expiresIn: const Duration(hours: 2)),
      );
      final service = Get.put(UserProfileService());
      await service.persistFromLoginResponse({
        'authUserId': 1,
        'username': 'first-user',
        'roles': ['USER'],
      });
      final controller = Get.put(UserDashboardController());
      await controller.refreshUserData();
      await tester.pumpAndSettle();
      expect(controller.currentUser.value?.name, 'first-user');
      controller.selectedPage.value = const SizedBox(
        key: ValueKey('first-account-page'),
      );
      await service.persistFromLoginResponse({
        'authUserId': 2,
        'username': 'second-user',
        'roles': ['USER'],
      });
      await tester.pumpAndSettle();
      expect(controller.currentUser.value?.name, 'second-user');
      expect(controller.selectedPage.value, isNull);
    },
  );

  testWidgets('a reused manager dashboard switches account and role', (
    tester,
  ) async {
    await tester.pumpWidget(const GetMaterialApp(home: SizedBox()));
    Get.put(ThemeController());
    await AuthTokenStore.instance.setJwtToken(
      buildJwt(expiresIn: const Duration(hours: 2)),
    );
    final service = Get.put(UserProfileService());
    await service.persistFromLoginResponse({
      'authUserId': 1,
      'username': 'first-admin',
      'email': 'first@example.test',
      'roles': ['ADMIN'],
    });
    final controller = Get.put(ManagerDashboardController());
    await tester.pumpAndSettle();
    expect(controller.currentUser.value?.name, 'first-admin');
    await service.persistFromLoginResponse({
      'authUserId': 2,
      'username': 'second-admin',
      'email': 'second@example.test',
      'roles': ['APPEAL_REVIEWER'],
    });
    await tester.pumpAndSettle();
    expect(controller.currentUser.value?.name, 'second-admin');
    expect(controller.currentRole.value, 'APPEAL_REVIEWER');
  });

  test(
    'an old account HTTP response cannot clear or retry in the new session',
    () async {
      await AuthTokenStore.instance.setJwtToken(
        buildJwt(expiresIn: const Duration(hours: 2)),
      );
      await AuthTokenStore.instance.setRefreshToken('old-refresh');
      Get.put(UserProfileService());
      var refreshCalls = 0;
      final auth = Get.put<AuthService>(
        AuthService(
          client: MockClient((_) async {
            refreshCalls++;
            return http.Response('', 401);
          }),
        ),
      );
      final started = Completer<void>();
      final response = Completer<http.Response>();
      final client = ApiClient(
        client: MockClient((_) {
          started.complete();
          return response.future;
        }),
      );
      final request = client.invokeAPI(
        '/api/vehicles',
        'GET',
        const [],
        null,
        {},
        {},
        null,
        ['bearerAuth'],
      );
      final assertion = expectLater(
        request,
        throwsA(
          isA<AppException>().having(
            (e) => e.type,
            'type',
            AppErrorType.network,
          ),
        ),
      );
      await started.future;
      final newToken = buildJwt(expiresIn: const Duration(hours: 3));
      await auth.acceptLogin(
        accessToken: newToken,
        refreshToken: 'new-refresh',
        profile: {
          'authUserId': 2,
          'username': 'second',
          'roles': ['USER'],
        },
      );
      response.complete(http.Response('', 401));
      await assertion;
      expect(refreshCalls, 0);
      expect(await AuthTokenStore.instance.getJwtToken(), newToken);
      expect(await AuthTokenStore.instance.getRefreshToken(), 'new-refresh');
    },
  );

  test(
    'rejected refresh cleanup cannot clear a login accepted during redirect',
    () async {
      await AuthTokenStore.instance.setJwtToken(
        buildJwt(expiresIn: const Duration(hours: 2)),
      );
      await AuthTokenStore.instance.setRefreshToken('old-refresh');
      Get.put(UserProfileService());
      final auth = Get.put<AuthService>(
        _PausedRedirectAuthService(
          client: MockClient((_) async => http.Response('', 401)),
        ),
      ) as _PausedRedirectAuthService;
      final client = ApiClient(
        client: MockClient((_) async => http.Response('', 401)),
      );
      final request = client.invokeAPI(
        '/api/vehicles',
        'GET',
        const [],
        null,
        {},
        {},
        null,
        ['bearerAuth'],
      );
      final assertion = expectLater(request, throwsA(isA<AppException>()));
      await auth.redirectStarted.future;
      final token = buildJwt(expiresIn: const Duration(hours: 3));
      await auth.acceptLogin(
        accessToken: token,
        refreshToken: 'new-refresh',
        profile: {
          'authUserId': 2,
          'username': 'second',
          'roles': ['USER'],
        },
      );
      auth.resumeRedirect.complete();
      await assertion;
      expect(await AuthTokenStore.instance.getJwtToken(), token);
      expect(await AuthTokenStore.instance.getRefreshToken(), 'new-refresh');
      expect(auth.unauthorizedCalls, 1);
    },
  );

  test(
    'audit IP lookup cannot attribute an old request to a new account',
    () async {
      await AuthTokenStore.instance.setJwtToken(
        buildJwt(expiresIn: const Duration(hours: 2)),
      );
      Get.put(UserProfileService());
      final auth = Get.put<AuthService>(AuthService());
      final device = _PausedDeviceInfo();
      final logs = <http.Request>[];
      final writer = LogEventWriter(
        authService: auth,
        deviceInfoService: device,
        client: MockClient((request) async {
          logs.add(request);
          return http.Response('', 201);
        }),
      );
      final interceptor = ApiRequestLoggingInterceptor(
        authService: auth,
        deviceInfoService: device,
        logWriter: writer,
      );
      final recording = interceptor.recordResponse(
        uri: Uri.parse('${AppConfig.apiBaseUrl}/api/vehicles'),
        method: 'GET',
        statusCode: 200,
        elapsedMilliseconds: 1,
      );
      await device.started.future;
      await auth.acceptLogin(
        accessToken: buildJwt(expiresIn: const Duration(hours: 3)),
        refreshToken: 'new-refresh',
        profile: {
          'authUserId': 2,
          'username': 'second',
          'roles': ['USER'],
        },
      );
      device.result.complete('192.0.2.1');
      await recording;
      expect(logs, isEmpty);
    },
  );

  test(
    'logout cannot clear a login accepted while the old token is read',
    () async {
      await AuthTokenStore.instance.setJwtToken(
        buildJwt(expiresIn: const Duration(hours: 2)),
      );
      Get.put(UserProfileService());
      final auth = Get.put<AuthService>(
        AuthService(client: MockClient((_) async => http.Response('', 204))),
      );
      final pendingLogout = auth.logout();
      final token = buildJwt(expiresIn: const Duration(hours: 3));
      await auth.acceptLogin(
        accessToken: token,
        refreshToken: 'new-refresh',
        profile: {
          'authUserId': 2,
          'username': 'second',
          'roles': ['USER'],
        },
      );
      await pendingLogout;
      expect(await AuthTokenStore.instance.getJwtToken(), token);
      expect(await AuthTokenStore.instance.getRefreshToken(), 'new-refresh');
    },
  );

  testWidgets(
    'a pending login redirect cannot replace a newly accepted session',
    (tester) async {
      Get.put(UserProfileService());
      final auth = Get.put<AuthService>(AuthService());
      final redirect = auth.redirectToLogin(clearStoredTokens: false);
      await auth.acceptLogin(
        accessToken: buildJwt(expiresIn: const Duration(hours: 3)),
        refreshToken: 'new-refresh',
        profile: {
          'authUserId': 2,
          'username': 'second',
          'roles': ['USER'],
        },
      );
      await tester.pumpWidget(
        GetMaterialApp(
          initialRoute: '/new-session',
          getPages: [
            GetPage(name: '/new-session', page: () => const SizedBox()),
            GetPage(name: Routes.login, page: () => const SizedBox()),
          ],
        ),
      );
      await tester.pump(const Duration(milliseconds: 150));
      await tester.pumpAndSettle();
      await redirect;
      expect(Get.currentRoute, '/new-session');
    },
  );

  test(
    'an old HTTP response cannot be audited with a new account token',
    () async {
      await AuthTokenStore.instance.setJwtToken(
        buildJwt(expiresIn: const Duration(hours: 2)),
      );
      Get.put(UserProfileService());
      final auth = Get.put<AuthService>(AuthService());
      final device = _PausedDeviceInfo()..result.complete('192.0.2.1');
      final logs = <http.Request>[];
      final writer = LogEventWriter(
        authService: auth,
        deviceInfoService: device,
        client: MockClient((request) async {
          logs.add(request);
          return http.Response('', 201);
        }),
      );
      final interceptor = ApiRequestLoggingInterceptor(
        authService: auth,
        deviceInfoService: device,
        logWriter: writer,
      );
      final started = Completer<void>();
      final response = Completer<http.Response>();
      final wrapped = interceptor.wrap(
        MockClient((_) {
          started.complete();
          return response.future;
        }),
      );
      final request = wrapped.get(
        Uri.parse('${AppConfig.apiBaseUrl}/api/vehicles'),
      );
      await started.future;
      await auth.acceptLogin(
        accessToken: buildJwt(expiresIn: const Duration(hours: 3)),
        refreshToken: 'new-refresh',
        profile: {
          'authUserId': 2,
          'username': 'second',
          'roles': ['USER'],
        },
      );
      response.complete(http.Response('', 200));
      await request;
      await Future<void>.delayed(const Duration(milliseconds: 20));
      expect(logs, isEmpty);
    },
  );

  test(
    'session validation rechecks a login accepted during invalidation',
    () async {
      await AuthTokenStore.instance.setJwtToken(
        buildJwt(expiresIn: const Duration(minutes: -1)),
      );
      await AuthTokenStore.instance.setRefreshToken('old-refresh');
      Get.put(UserProfileService());
      final auth = Get.put<AuthService>(
        _PausedClearAuthService(
          client: MockClient((_) async => http.Response('', 401)),
        ),
      ) as _PausedClearAuthService;
      final validation = auth.ensureValidSession(redirectIfInvalid: true);
      await auth.cleared.future;
      final token = buildJwt(expiresIn: const Duration(hours: 3));
      await auth.acceptLogin(
        accessToken: token,
        refreshToken: 'new-refresh',
        profile: {
          'authUserId': 2,
          'username': 'second',
          'roles': ['USER'],
        },
      );
      auth.resume.complete();
      expect(await validation, isTrue);
      expect(await AuthTokenStore.instance.getJwtToken(), token);
    },
  );

  Future<void> mountSessionRoutes(
    WidgetTester tester,
    String initialRoute,
  ) async {
    await tester.pumpWidget(
      GetMaterialApp(
        initialRoute: initialRoute,
        getPages: [
          GetPage(name: '/new-session', page: () => const SizedBox()),
          GetPage(name: Routes.login, page: () => const SizedBox()),
        ],
      ),
    );
    await tester.pumpAndSettle();
  }

  testWidgets('an old logout cannot redirect a login accepted during cleanup', (
    tester,
  ) async {
    await mountSessionRoutes(tester, '/new-session');
    await AuthTokenStore.instance.setJwtToken(
      buildJwt(expiresIn: const Duration(hours: 2)),
    );
    Get.put(UserProfileService());
    final auth = Get.put<AuthService>(
      _PausedClearAuthService(
        client: MockClient((_) async => http.Response('', 204)),
      ),
    ) as _PausedClearAuthService;
    final logout = auth.logout();
    await auth.cleared.future;
    await auth.acceptLogin(
      accessToken: buildJwt(expiresIn: const Duration(hours: 3)),
      refreshToken: 'new-refresh',
      profile: {
        'authUserId': 2,
        'username': 'second',
        'roles': ['USER'],
      },
    );
    auth.resume.complete();
    await logout;
    await tester.pumpAndSettle();
    expect(Get.currentRoute, '/new-session');
  });

  testWidgets('an unavailable refresh endpoint cannot redirect a newer login', (
    tester,
  ) async {
    await mountSessionRoutes(tester, '/new-session');
    await AuthTokenStore.instance.setJwtToken(
      buildJwt(expiresIn: const Duration(hours: 2)),
    );
    await AuthTokenStore.instance.setRefreshToken('old-refresh');
    Get.put(UserProfileService());
    final auth = Get.put<AuthService>(
      _PausedClearAuthService(
        client: MockClient((_) async => http.Response('', 404)),
      ),
    ) as _PausedClearAuthService;
    final refresh = auth.refreshSession();
    await auth.cleared.future;
    await auth.acceptLogin(
      accessToken: buildJwt(expiresIn: const Duration(hours: 3)),
      refreshToken: 'new-refresh',
      profile: {
        'authUserId': 2,
        'username': 'second',
        'roles': ['USER'],
      },
    );
    auth.resume.complete();
    await refresh;
    await tester.pumpAndSettle();
    expect(Get.currentRoute, '/new-session');
  });

  testWidgets(
    'unauthorized on the login page still invalidates rejected tokens',
    (tester) async {
      await mountSessionRoutes(tester, Routes.login);
      await AuthTokenStore.instance.setJwtToken(
        buildJwt(expiresIn: const Duration(hours: 2)),
      );
      await AuthTokenStore.instance.setRefreshToken('old-refresh');
      final auth = Get.put<AuthService>(AuthService());
      await auth.handleUnauthorized(expectedRevision: auth.sessionRevision);
      expect(await AuthTokenStore.instance.getJwtToken(), isNull);
      expect(await AuthTokenStore.instance.getRefreshToken(), isNull);
      expect(Get.currentRoute, Routes.login);
    },
  );

  test('401 with a transient refresh failure keeps the session and throws a '
      'retryable network error', () async {
    final jwt = buildJwt(expiresIn: const Duration(minutes: 30));
    await AuthTokenStore.instance.setJwtToken(jwt);
    await AuthTokenStore.instance.setRefreshToken('seed-refresh-token');

    final authService = AuthService(
      client: MockClient((request) async {
        throw http.ClientException('refresh endpoint unreachable', request.url);
      }),
    );
    Get.put<AuthService>(authService);

    final client = ApiClient(
      basePath: 'https://api.test',
      client: MockClient(
        (request) async => http.Response(
          jsonEncode({'success': false, 'message': 'unauthorized'}),
          401,
        ),
      ),
    );

    await expectLater(
      client.invokeAPI(
        '/api/vehicles',
        'GET',
        const [],
        null,
        <String, String>{},
        <String, String>{},
        null,
        ['bearerAuth'],
      ),
      throwsA(
        isA<AppException>().having((e) => e.type, 'type', AppErrorType.network),
      ),
    );

    expect(
      await AuthTokenStore.instance.getJwtToken(),
      jwt,
      reason: 'a transient refresh failure must not clear the access token',
    );
    expect(
      await AuthTokenStore.instance.getRefreshToken(),
      'seed-refresh-token',
      reason: 'the server may still honor this refresh token later',
    );
  });

  test(
    'an expired access token is never sent when the refresh is transient',
    () async {
      final expiredJwt = buildJwt(expiresIn: const Duration(minutes: -1));
      await AuthTokenStore.instance.setJwtToken(expiredJwt);
      await AuthTokenStore.instance.setRefreshToken('seed-refresh-token');

      var refreshCalls = 0;
      final authService = AuthService(
        client: MockClient((request) async {
          refreshCalls++;
          throw http.ClientException(
            'refresh endpoint unreachable',
            request.url,
          );
        }),
      );
      Get.put<AuthService>(authService);

      final client = ApiClient(
        basePath: 'https://api.test',
        client: MockClient((request) async {
          fail('an expired bearer token must not be sent to ${request.url}');
        }),
      );

      await expectLater(
        client.invokeAPI(
          '/api/vehicles',
          'GET',
          const [],
          null,
          <String, String>{},
          <String, String>{},
          null,
          ['bearerAuth'],
        ),
        throwsA(
          isA<AppException>().having(
            (e) => e.type,
            'type',
            AppErrorType.network,
          ),
        ),
      );

      expect(refreshCalls, 1);
      expect(
        await AuthTokenStore.instance.getJwtToken(),
        expiredJwt,
        reason: 'the session is recoverable once the network returns',
      );
      expect(
        await AuthTokenStore.instance.getRefreshToken(),
        'seed-refresh-token',
      );
    },
  );

  test(
    '401 with a rejected refresh clears the session and throws unauthorized',
    () async {
      final jwt = buildJwt(expiresIn: const Duration(minutes: 30));
      await AuthTokenStore.instance.setJwtToken(jwt);
      await AuthTokenStore.instance.setRefreshToken('seed-refresh-token');

      final authService = _RecordingAuthService(
        client: MockClient(
          (request) async => http.Response(
            jsonEncode({'success': false, 'message': 'Invalid refresh token'}),
            401,
          ),
        ),
      );
      Get.put<AuthService>(authService);

      final client = ApiClient(
        basePath: 'https://api.test',
        client: MockClient(
          (request) async => http.Response(
            jsonEncode({'success': false, 'message': 'unauthorized'}),
            401,
          ),
        ),
      );

      await expectLater(
        client.invokeAPI(
          '/api/vehicles',
          'GET',
          const [],
          null,
          <String, String>{},
          <String, String>{},
          null,
          ['bearerAuth'],
        ),
        throwsA(
          isA<AppException>().having(
            (e) => e.type,
            'type',
            AppErrorType.unauthorized,
          ),
        ),
      );

      expect(authService.unauthorizedCalls, 1);
      expect(await AuthTokenStore.instance.getJwtToken(), isNull);
      expect(await AuthTokenStore.instance.getRefreshToken(), isNull);
    },
  );
}
