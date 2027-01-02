import 'package:final_assignment_front/core/auth/user_profile.dart';
import 'package:final_assignment_front/core/auth/user_profile_service.dart';
import 'package:final_assignment_front/core/theme/theme_controller.dart';
import 'package:final_assignment_front/features/dashboard/controllers/manager_dashboard_controller.dart';
import 'package:final_assignment_front/features/dashboard/controllers/user_dashboard_screen_controller.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:get/get.dart';
import 'package:material_ui/material_ui.dart';
import 'package:shared_preferences/shared_preferences.dart';

class _Profiles extends UserProfileService {
  @override
  Future<UserProfile> getProfile() async => const UserProfile(
    authUserId: 1,
    username: 'theme-user',
    roles: ['ADMIN'],
  );
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  setUp(() {
    Get.testMode = true;
    SharedPreferences.setMockInitialValues({'isDarkMode': false});
  });
  tearDown(Get.reset);

  testWidgets('global appearance updates both dashboard theme projections', (
    tester,
  ) async {
    await tester.pumpWidget(const GetMaterialApp(home: SizedBox()));
    final themes = Get.put(ThemeController());
    await themes.load();
    Get.put<UserProfileService>(_Profiles());
    final manager = Get.put(ManagerDashboardController());
    final user = Get.put(UserDashboardController());
    await tester.pumpAndSettle();
    await themes.setMode(ThemeMode.dark);
    await tester.pump();
    expect(manager.currentBodyTheme.value.brightness, Brightness.dark);
    expect(user.currentBodyTheme.value.brightness, Brightness.dark);
    await themes.setMode(ThemeMode.light);
    await tester.pump();
    expect(manager.currentBodyTheme.value.brightness, Brightness.light);
    expect(user.currentBodyTheme.value.brightness, Brightness.light);
  });
}
