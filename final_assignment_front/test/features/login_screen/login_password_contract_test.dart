import 'dart:async';

import 'package:final_assignment_front/config/themes/app_theme.dart';
import 'package:final_assignment_front/core/theme/app_theme_bridge.dart';
import 'package:final_assignment_front/core/theme/theme_controller.dart';
import 'package:final_assignment_front/features/api/auth_controller_api.dart';
import 'package:final_assignment_front/features/login_screen/login.dart';
import 'package:final_assignment_front/features/model/login_request.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:get/get.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:final_assignment_front/utils/services/auth_token_store.dart';
import 'package:flutter/services.dart';

class RecordingAuthApi extends AuthControllerApi {
  LoginRequest? captured;
  String? resetPassword;
  @override
  Future<void> updateCurrentPassword({
    required String newPassword,
    required String idempotencyKey,
  }) async {
    resetPassword = newPassword;
  }

  @override
  Future<Map<String, dynamic>> login({
    required LoginRequest loginRequest,
  }) async {
    captured = loginRequest;
    return {'message': 'Synthetic login refusal'};
  }
}

class _AcceptCaptchaObserver extends NavigatorObserver {
  bool _accepted = false;
  @override
  void didPush(Route<dynamic> route, Route<dynamic>? previousRoute) {
    if (!_accepted && route is DialogRoute) {
      _accepted = true;
      scheduleMicrotask(() => navigator!.pop(true));
    }
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const secureChannel = MethodChannel(
    'plugins.it_nomads.com/flutter_secure_storage',
  );
  final secureStore = <String, String>{};
  setUp(() async {
    Get.reset();
    SharedPreferences.setMockInitialValues({});
    secureStore.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(secureChannel, (call) async {
          final args = call.arguments as Map<Object?, Object?>?;
          final key = args?['key'] as String?;
          if (call.method == 'read') return secureStore[key];
          if (call.method == 'write') {
            secureStore[key!] = args!['value'] as String;
          }
          if (call.method == 'delete') secureStore.remove(key);
          return null;
        });
    await AuthTokenStore.instance.clearAll();
    Get.put(ThemeController(), permanent: true);
  });
  tearDown(() {
    Get.reset();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(secureChannel, null);
  });
  Future<void> submit(
    WidgetTester tester,
    RecordingAuthApi api,
    String password,
  ) async {
    await tester.binding.setSurfaceSize(const Size(1400, 1000));
    await tester.pumpWidget(
      GetMaterialApp(
        localizationsDelegates: appLocalizationsDelegates,
        builder: (context, child) => AppThemeBridge(
          theme: AppTheme.trafficEnforcementLight,
          child: child!,
        ),
        home: LoginScreen(authApi: api),
      ),
    );
    await tester.pumpAndSettle();
    await tester.enterText(
      find.byType(TextFormField).at(0),
      'audit@local.test',
    );
    await tester.enterText(find.byType(TextFormField).at(1), password);
    await tester.ensureVisible(find.text('登录').last);
    await tester.tap(find.text('登录').last);
    await tester.pumpAndSettle();
    await tester.pump(const Duration(seconds: 4));
    await tester.pumpAndSettle();
    await tester.binding.setSurfaceSize(null);
  }

  testWidgets('login retains password whitespace', (tester) async {
    final api = RecordingAuthApi();
    await submit(tester, api, ' spacepass ');
    expect(api.captured?.password, ' spacepass ');
  });
  testWidgets('historical short password reaches authentication', (
    tester,
  ) async {
    final api = RecordingAuthApi();
    await submit(tester, api, 'x');
    expect(api.captured?.password, 'x');
  });

  Future<void> openReset(WidgetTester tester, RecordingAuthApi api) async {
    await tester.binding.setSurfaceSize(const Size(1400, 1000));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(
      GetMaterialApp(
        navigatorObservers: [_AcceptCaptchaObserver()],
        localizationsDelegates: appLocalizationsDelegates,
        builder: (context, child) => AppThemeBridge(
          theme: AppTheme.trafficEnforcementLight,
          child: child!,
        ),
        home: LoginScreen(authApi: api),
      ),
    );
    await tester.pumpAndSettle();
    await AuthTokenStore.instance.setJwtToken('reset-session-fixture');
    await tester.enterText(
      find.byType(TextFormField).first,
      'audit@local.test',
    );
    await tester.tap(find.text('忘记密码'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('重置密码').last);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  testWidgets('password recovery preserves the chosen password exactly', (
    tester,
  ) async {
    final api = RecordingAuthApi();
    await openReset(tester, api);
    await tester.enterText(
      find.descendant(
        of: find.byType(AlertDialog),
        matching: find.byType(TextField),
      ),
      '  abcdefgh  ',
    );
    await tester.tap(find.text('确定'));
    await tester.pumpAndSettle();
    expect(api.resetPassword, '  abcdefgh  ');
    await tester.pump(const Duration(seconds: 4));
    await tester.pumpAndSettle();
  });

  testWidgets('password recovery enforces the UTF8 password limit', (
    tester,
  ) async {
    final api = RecordingAuthApi();
    await openReset(tester, api);
    await tester.enterText(
      find.descendant(
        of: find.byType(AlertDialog),
        matching: find.byType(TextField),
      ),
      List.filled(25, '密').join(),
    );
    await tester.tap(find.text('确定'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(api.resetPassword, isNull);
    expect(find.byType(AlertDialog), findsOneWidget);
    await tester.tap(find.text('取消'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(seconds: 4));
    await tester.pumpAndSettle();
  });
}
