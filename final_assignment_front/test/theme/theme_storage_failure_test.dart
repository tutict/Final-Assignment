import 'package:final_assignment_front/core/theme/theme_controller.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  final binding = TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('plugins.flutter.io/shared_preferences');

  test(
      'unavailable preference storage does not block startup and can be retried',
      () async {
    var unavailable = true;
    binding.defaultBinaryMessenger.setMockMethodCallHandler(channel,
        (call) async {
      if (call.method.startsWith('getAll')) {
        if (unavailable) throw PlatformException(code: 'storage_unavailable');
        return {'flutter.isDarkMode': true};
      }
      return true;
    });
    addTearDown(() =>
        binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));
    final controller = ThemeController();

    await expectLater(controller.load(), completes);
    expect(controller.isDark, isFalse);
    unavailable = false;
    await controller.load();
    expect(controller.isDark, isTrue);
  });

  test('a malformed theme preference keeps the usable default and can recover',
      () async {
    SharedPreferences.setMockInitialValues({'isDarkMode': 'invalid'});
    final controller = ThemeController();

    await expectLater(controller.load(), completes);
    expect(controller.isDark, isFalse);
    SharedPreferences.setMockInitialValues({'isDarkMode': true});
    await controller.load();
    expect(controller.isDark, isTrue);
  });
}
