import 'package:final_assignment_front/config/themes/app_theme.dart';
import 'package:final_assignment_front/core/theme/theme_controller.dart';
import 'package:final_assignment_front/features/dashboard/views/shared/widgets/dashboard_page_template.dart';
import 'package:material_ui/material_ui.dart';
import 'package:get/get.dart';

/// ChangeThemes 类是用户用于切换主题的页面。
class ChangeThemes extends StatefulWidget {
  const ChangeThemes({super.key});

  @override
  State<ChangeThemes> createState() => _ChangeThemes();
}

class _ChangeThemes extends State<ChangeThemes> {
  /// 当前选择的主题。
  String selectedTheme = 'basicLight';

  /// 可选择的主题列表。
  final Map<String, ThemeData> themes = {
    'basicLight': AppTheme.basicLight,
    'basicDark': AppTheme.basicDark,
    'ionicLight': AppTheme.ionicLightTheme,
    'ionicDark': AppTheme.ionicDarkTheme,
    'materialLight': AppTheme.materialLightTheme,
    'materialDark': AppTheme.materialDarkTheme,
  };

  /// 切换主题时触发的方法。
  Future<void> _toggleTheme(String themeKey) async {
    final theme = themes[themeKey]!;
    final controller = Get.find<ThemeController>();
    await controller.setMode(theme.brightness == Brightness.dark
        ? ThemeMode.dark : ThemeMode.light);
    if (!mounted) return;
    setState(() {
      selectedTheme = themeKey;
      controller.updateTheme(theme);
    });
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return DashboardPageTemplate(
      theme: theme,
      title: '主题切换',
      pageType: DashboardPageType.manager,
      body: Center(
        child: Column(
          mainAxisAlignment: MainAxisAlignment.center,
          children: [
            const Text(
              '选择主题',
              style: TextStyle(fontSize: 24), // 描述文字
            ),
            const SizedBox(height: 20),
            RadioGroup<String>(
              groupValue: selectedTheme,
              onChanged: (value) {
                if (value != null) {
                  _toggleTheme(value);
                }
              },
              child: Column(
                children: [
                  for (String themeKey in themes.keys)
                    RadioListTile<String>(
                      title: Text(themeKey),
                      value: themeKey,
                    ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}
