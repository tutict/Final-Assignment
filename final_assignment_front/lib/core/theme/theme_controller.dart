import 'package:final_assignment_front/core/utils/app_logger.dart';
import 'package:material_ui/material_ui.dart';
import 'package:get/get.dart';
import 'package:shared_preferences/shared_preferences.dart';

/// Global, reactive theme controller.
///
/// Owns the `isDarkMode` preference key shared with the dashboard controllers
/// so persistence stays consistent across the app. Wire [GetMaterialApp] to
/// [themeMode] via `Obx` so a toggle rebuilds the whole app instead of only
/// the screen the toggle lives on.
class ThemeController extends GetxController {
  ThemeController();

  static const String kPrefKey = 'isDarkMode';

  final Rx<ThemeMode> _themeMode = ThemeMode.light.obs;
  final Rxn<ThemeData> selectedTheme = Rxn<ThemeData>();
  Future<void>? _loadFuture;

  Rx<ThemeMode> get themeMode => _themeMode;
  bool get isDark => _themeMode.value == ThemeMode.dark;

  @override
  void onInit() {
    super.onInit();
    load();
  }

  /// Loads the persisted preference. Safe to call from `main()` before
  /// `runApp` to avoid a cold-start theme flash; idempotent otherwise.
  Future<void> load() => _loadFuture ??= _loadPreference();

  Future<void> _loadPreference() async {
    try {
      final prefs = await SharedPreferences.getInstance();
      final dark = prefs.getBool(kPrefKey) ?? false;
      _themeMode.value = dark ? ThemeMode.dark : ThemeMode.light;
    } catch (error, stackTrace) {
      // Appearance preferences are optional. Keep the usable current theme;
      // a later explicit load may retry after storage becomes available.
      _loadFuture = null;
      AppLogger.error(
        'Theme preference load failed (${error.runtimeType}); keeping current theme.',
        stackTrace: stackTrace,
      );
    }
  }

  Future<void> toggle() async {
    await setMode(isDark ? ThemeMode.light : ThemeMode.dark);
  }

  Future<void> setMode(ThemeMode mode) async {
    selectedTheme.value = null;
    _themeMode.value = mode;
    final prefs = await SharedPreferences.getInstance();
    await prefs.setBool(kPrefKey, mode == ThemeMode.dark);
  }

  /// Applies a dashboard's explicit theme without converting design libraries.
  void updateTheme(ThemeData theme) {
    selectedTheme.value = theme;
    _themeMode.value = theme.brightness == Brightness.dark
        ? ThemeMode.dark
        : ThemeMode.light;
  }
}
