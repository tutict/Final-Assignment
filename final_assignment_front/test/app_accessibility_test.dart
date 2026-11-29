import 'package:final_assignment_front/core/theme/theme_controller.dart';
import 'package:final_assignment_front/features/login_screen/login.dart';
import 'package:final_assignment_front/main.dart';
import 'package:flutter/material.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:get/get.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUp(() async {
    Get.reset();
    Get.testMode = true;
    SharedPreferences.setMockInitialValues({});
    FlutterSecureStorage.setMockInitialValues({});
    final themeController = Get.put(ThemeController(), permanent: true);
    await themeController.load();
  });

  tearDown(Get.reset);

  testWidgets('the application preserves the system text scaling preference',
      (tester) async {
    tester.platformDispatcher.textScaleFactorTestValue = 1.6;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);

    await tester.pumpWidget(const MainApp());
    await tester.pumpAndSettle();

    final context = tester.element(find.byType(LoginScreen));
    expect(MediaQuery.textScalerOf(context).scale(16), closeTo(25.6, 0.001));
    expect(tester.takeException(), isNull);

    await tester.pumpWidget(const SizedBox.shrink());
  });
}
