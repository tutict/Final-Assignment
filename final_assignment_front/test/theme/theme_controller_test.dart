import 'package:final_assignment_front/core/theme/theme_controller.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:get/get.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUp(() {
    Get.reset();
    SharedPreferences.setMockInitialValues({'isDarkMode': true});
  });

  tearDown(Get.reset);

  test('a concurrent load waits for the persisted theme', () async {
    final controller = ThemeController();
    final firstLoad = controller.load();

    await controller.load();
    final modeWhenAwaitReturned = controller.themeMode.value;
    await firstLoad;

    expect(modeWhenAwaitReturned, ThemeMode.dark);
  });

  test('startup can await the load already started by GetX', () async {
    final controller = Get.put(ThemeController());

    await controller.load();

    expect(controller.isDark, isTrue);
  });

  test('a completed load does not overwrite a later explicit theme choice',
      () async {
    final controller = ThemeController();
    await controller.load();
    await controller.setMode(ThemeMode.light);
    await controller.load();

    expect(controller.isDark, isFalse);
    final preferences = await SharedPreferences.getInstance();
    expect(preferences.getBool('isDarkMode'), isFalse);
  });
}
