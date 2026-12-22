import 'package:final_assignment_front/core/theme/theme_controller.dart';
import 'package:final_assignment_front/config/themes/app_theme.dart';
import 'package:final_assignment_front/features/login_screen/login.dart';
import 'package:final_assignment_front/main.dart';
import 'package:material_ui/material_ui.dart';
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

  testWidgets('the application preserves the system text scaling preference', (
    tester,
  ) async {
    tester.platformDispatcher.textScaleFactorTestValue = 1.6;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);

    await tester.pumpWidget(const MainApp());
    await tester.pumpAndSettle();

    final context = tester.element(find.byType(LoginScreen));
    expect(MediaQuery.textScalerOf(context).scale(16), closeTo(25.6, 0.001));
    expect(tester.takeException(), isNull);

    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('modern app themes reach the legacy GetX navigation context', (
    tester,
  ) async {
    await tester.pumpWidget(const MainApp());
    await tester.pumpAndSettle();
    final controller = Get.find<ThemeController>();
    controller.updateTheme(AppTheme.trafficEnforcementDark);
    await tester.pumpAndSettle();
    final modernTheme = Theme.of(tester.element(find.byType(LoginScreen)));
    expect(
      ScaffoldMessenger.maybeOf(tester.element(find.byType(LoginScreen))),
      isNotNull,
    );
    expect(modernTheme.brightness, Brightness.dark);
    expect(Get.theme.brightness, Brightness.dark);
    expect(Get.theme.colorScheme.primary, modernTheme.colorScheme.primary);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
}
