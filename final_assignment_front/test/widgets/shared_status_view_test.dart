import 'dart:math' as math;

import 'package:final_assignment_front/config/themes/app_theme.dart';
import 'package:final_assignment_front/features/dashboard/views/shared/widgets/dashboard_page_template.dart';
import 'package:final_assignment_front/utils/widgets/async_state_view.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';

Future<void> _mount(
  WidgetTester tester,
  Widget child, {
  ThemeData? theme,
  Size size = const Size(800, 600),
  double textScale = 1,
}) async {
  tester.view.physicalSize = size;
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.resetPhysicalSize);
  addTearDown(tester.view.resetDevicePixelRatio);
  await tester.pumpWidget(MaterialApp(
    theme: theme ?? AppTheme.trafficEnforcementLight,
    builder: (context, child) => MediaQuery(
      data: MediaQuery.of(context).copyWith(
        textScaler: TextScaler.linear(textScale),
        disableAnimations: true,
      ),
      child: child!,
    ),
    home: Scaffold(body: child),
  ));
  await tester.pump();
}

void main() {
  final themes = {
    'light': AppTheme.trafficEnforcementLight,
    'dark': AppTheme.trafficEnforcementDark,
    'alternate light palette': AppTheme.materialLightTheme,
  };
  for (final entry in themes.entries) {
    testWidgets('permission text is readable in ${entry.key}', (tester) async {
      await _mount(tester, const PermissionDeniedView(), theme: entry.value);
      final text = tester.widget<Text>(find.text('权限不足：当前账号无法访问该业务数据'));
      final foreground = text.style!.color!.computeLuminance();
      final background = entry.value.scaffoldBackgroundColor.computeLuminance();
      final ratio = (math.max(foreground, background) + 0.05) /
          (math.min(foreground, background) + 0.05);

      expect(ratio, greaterThanOrEqualTo(4.5));
    });
  }

  testWidgets(
      'long error messages remain scrollable and actionable in a short window',
      (tester) async {
    var retries = 0;
    await _mount(
        tester,
        ErrorStateView(
          message: '网络连接中断，请检查网络连接后重新加载业务数据。' * 8,
          onRetry: () => retries++,
        ),
        size: const Size(320, 220),
        textScale: 1.4);

    expect(tester.takeException(), isNull);
    await tester.ensureVisible(find.text('重试'));
    await tester.tap(find.text('重试'));
    expect(retries, 1);
  });

  testWidgets('default page loading fits a narrow short window',
      (tester) async {
    await _mount(
        tester,
        DashboardPageTemplate(
          theme: AppTheme.trafficEnforcementLight,
          title: '业务数据',
          pageType: DashboardPageType.custom,
          body: const SizedBox.shrink(),
          bodyIsScrollable: true,
          isLoading: true,
        ),
        size: const Size(320, 280));

    expect(tester.takeException(), isNull);
    expect(find.byType(SingleChildScrollView), findsOneWidget);
  });

  testWidgets(
      'default page errors stay reachable when the normal body owns scrolling',
      (tester) async {
    var retries = 0;
    await _mount(
        tester,
        DashboardPageTemplate(
          theme: AppTheme.trafficEnforcementLight,
          title: '业务数据',
          pageType: DashboardPageType.custom,
          body: const SizedBox.shrink(),
          bodyIsScrollable: true,
          errorMessage: '网络连接中断，请检查网络连接后重新加载业务数据。' * 8,
          onRefresh: () async => retries++,
        ),
        size: const Size(320, 220),
        textScale: 1.4);

    expect(tester.takeException(), isNull);
    await tester.ensureVisible(find.text('重试'));
    await tester.tap(find.text('重试'));
    expect(retries, 1);
  });

  testWidgets(
      'a custom scrollable loading widget retains its scrolling ownership',
      (tester) async {
    await _mount(
        tester,
        DashboardPageTemplate(
          theme: AppTheme.trafficEnforcementLight,
          title: '业务数据',
          pageType: DashboardPageType.custom,
          body: const SizedBox.shrink(),
          bodyIsScrollable: true,
          isLoading: true,
          loadingWidget: ListView(children: const [Text('自定义加载')]),
        ));

    expect(tester.takeException(), isNull);
    expect(find.byType(SingleChildScrollView), findsNothing);
    expect(find.text('自定义加载'), findsOneWidget);
  });
}
