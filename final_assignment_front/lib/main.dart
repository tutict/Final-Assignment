import 'package:final_assignment_front/core/theme/theme_controller.dart';
import 'package:final_assignment_front/app/application_event_coordinator.dart';
import 'package:final_assignment_front/core/theme/app_theme_bridge.dart';
import 'package:final_assignment_front/core/utils/app_logger.dart';
import 'package:final_assignment_front/core/auth/auth_service.dart';
import 'package:final_assignment_front/core/auth/current_profile_gateway.dart';
import 'package:final_assignment_front/core/network/api_client.dart';
import 'package:final_assignment_front/features/api/auth_controller_api.dart';
import 'package:final_assignment_front/core/auth/user_profile_service.dart';
import 'package:final_assignment_front/core/lifecycle/app_lifecycle_observer.dart';
import 'package:final_assignment_front/core/network/interceptor.dart';
import 'package:final_assignment_front/core/realtime/business_event_listener.dart';
import 'package:final_assignment_front/features/dashboard/controllers/chat_controller.dart';
import 'package:final_assignment_front/features/dashboard/controllers/user_dashboard_screen_controller.dart';
import 'package:final_assignment_front/features/offense/offense_realtime_service.dart';
import 'package:material_ui/material_ui.dart';
import 'package:get/get.dart';
import 'package:intl/date_symbol_data_local.dart';

import 'config/routes/app_pages.dart';
import 'config/themes/app_theme.dart';

void main() async {
  WidgetsFlutterBinding.ensureInitialized();
  _configureImageCache();
  final themeController = Get.put<ThemeController>(
    ThemeController(),
    permanent: true,
  );
  // Await before runApp so the app boots in the correct theme and avoids a
  // cold-start flash from light -> dark.
  await themeController.load();
  runApp(const MainApp());
  _warmUpIntl();
}

void _warmUpIntl() {
  initializeDateFormatting('zh_CN', null)
      .then((_) {
        AppLogger.debug('Date formatting initialized for zh_CN');
      })
      .catchError((e) {
        AppLogger.error('Failed to initialize date formatting: $e');
      });
}

void _configureImageCache() {
  final imageCache = PaintingBinding.instance.imageCache;
  imageCache.maximumSizeBytes = 50 << 20;
  imageCache.maximumSize = 200;
}

class MainApp extends StatelessWidget {
  const MainApp({super.key});

  @override
  Widget build(BuildContext context) {
    final themeController = Get.find<ThemeController>();
    return Obx(() {
      final mode = themeController.themeMode.value;
      final selectedTheme = themeController.selectedTheme.value;
      return GetMaterialApp(
        title: '交通违法行为处理管理系统',
        debugShowCheckedModeBanner: false,
        initialRoute: AppPages.login,
        getPages: AppPages.routes,
        builder: (context, child) => AppThemeBridge(
          theme:
              selectedTheme ??
              (mode == ThemeMode.dark ||
                      (mode == ThemeMode.system &&
                          MediaQuery.platformBrightnessOf(context) ==
                              Brightness.dark)
                  ? AppTheme.trafficEnforcementDark
                  : AppTheme.trafficEnforcementLight),
          child: child!,
        ),
        // 全局平滑页面过渡：右侧滑入 + 淡出，替代默认的生硬切换。
        defaultTransition: Transition.cupertino,
        transitionDuration:
            WidgetsBinding
                .instance
                .platformDispatcher
                .accessibilityFeatures
                .disableAnimations
            ? Duration.zero
            : const Duration(milliseconds: 180),
        routingCallback: (routing) {
          if (Get.isRegistered<AppLifecycleObserver>()) {
            Get.find<AppLifecycleObserver>().onRouteChanged(routing);
          }
        },
        locale: const Locale('zh', 'CN'),
        fallbackLocale: const Locale('en', 'US'),
        localizationsDelegates: appLocalizationsDelegates,
        supportedLocales: const [Locale('en', 'US'), Locale('zh', 'CN')],
        initialBinding: AppBindings(),
      );
    });
  }
}

class AppBindings extends Bindings {
  @override
  void dependencies() {
    final authService = Get.put<AuthService>(AuthService(), permanent: true);

    final apiInterceptor = Get.put<ApiRequestLoggingInterceptor>(
      ApiRequestLoggingInterceptor(authService: authService),
      permanent: true,
    );
    final apiClient=Get.put<ApiClient>(ApiClient(),permanent:true);
    final profileGateway=Get.put<CurrentProfileGateway>(AuthControllerApi(apiClient),permanent:true);
    Get.put<UserProfileService>(UserProfileService(gateway:profileGateway), permanent: true);
    Get.put<AppLifecycleObserver>(
      AppLifecycleObserver(logWriter: apiInterceptor.logWriter)..start(),
      permanent: true,
    );
    final businessEvents = Get.put<BusinessEventListener>(
        BusinessEventListener(apiClient: apiClient), permanent: true);
    Get.put<ApplicationEventCoordinator>(ApplicationEventCoordinator(
        apiClient: apiClient, businessEvents: businessEvents, authService: authService,
        profiles: Get.find<UserProfileService>()), permanent: true);
    Get.put<ChatController>(ChatController(), permanent: true);
    Get.lazyPut<OffenseRealtimeService>(
      () => OffenseRealtimeService(),
      fenix: true,
    );
    Get.lazyPut<UserDashboardController>(
      () => UserDashboardController(),
      fenix: true,
    );
  }
}
