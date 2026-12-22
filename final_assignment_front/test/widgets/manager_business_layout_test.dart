import 'dart:math' as math;

import 'package:final_assignment_front/config/themes/app_theme.dart';
import 'package:final_assignment_front/features/dashboard/views/manager/pages/main_process/manager_business_page_chrome.dart';
import 'package:final_assignment_front/features/dashboard/views/manager/pages/main_process/manager_record_table.dart';
import 'package:final_assignment_front/utils/widgets/search_filter_bar.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';

Future<void> _mount(
  WidgetTester tester,
  Widget child, {
  Size size = const Size(800, 700),
  double textScale = 1,
  ThemeData? theme,
}) async {
  tester.view.physicalSize = size;
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.resetPhysicalSize);
  addTearDown(tester.view.resetDevicePixelRatio);
  await tester.pumpWidget(MaterialApp(
    theme: theme ?? AppTheme.trafficEnforcementLight,
    builder: (context, child) => MediaQuery(
      data: MediaQuery.of(context)
          .copyWith(textScaler: TextScaler.linear(textScale)),
      child: child!,
    ),
    home: Scaffold(body: child),
  ));
  await tester.pump();
}

Widget _businessPage({
  String error = '',
  String empty = '',
  Future<void> Function()? onRefresh,
}) {
  return ManagerBusinessPageChrome(
    icon: Icons.directions_car_outlined,
    title: '车辆信息管理',
    subtitle: '查询和管理车辆信息',
    totalCount: 18,
    visibleCount: 3,
    errorMessage: error,
    emptyMessage: empty,
    onRefresh: onRefresh,
    searchBar: SearchFilterBar(
      onSearch: (_) {},
      searchTypes: const [
        SearchFilterOption(value: 'plate', label: '按号牌号码'),
        SearchFilterOption(value: 'driver', label: '按驾驶员姓名'),
      ],
      selectedSearchType: 'plate',
      onTypeChanged: (_) {},
      showDateRange: true,
      onDateRangeChanged: (_) {},
    ),
    child: ListView(
        primary: false, children: const [ListTile(title: Text('车辆记录'))]),
  );
}

void main() {
  testWidgets(
      'the full business page fits stacked filters in a short narrow window',
      (tester) async {
    await _mount(tester, _businessPage(),
        size: const Size(320, 320), textScale: 1.6);

    expect(tester.takeException(), isNull);
    await tester.scrollUntilVisible(
      find.text('车辆记录'),
      200,
      scrollable: find.byType(Scrollable).first,
    );
    expect(tester.takeException(), isNull);
    expect(find.text('车辆记录'), findsOneWidget);
  });

  testWidgets('a long business error remains readable below stacked filters',
      (tester) async {
    await _mount(tester, _businessPage(error: '网络连接异常，请检查网络后再重试。' * 8),
        size: const Size(360, 320), textScale: 1.3);

    expect(tester.takeException(), isNull);
  });

  testWidgets('an empty business page can be refreshed by pulling down',
      (tester) async {
    var refreshes = 0;
    await _mount(
        tester,
        _businessPage(
          empty: '暂无车辆记录',
          onRefresh: () async => refreshes++,
        ));
    await tester.drag(find.text('暂无车辆记录'), const Offset(0, 320));
    await tester.pumpAndSettle();

    expect(refreshes, 1);
  });

  testWidgets(
      'large-text pagination wraps and keeps previous/next actions usable',
      (tester) async {
    final pages = <int>[];
    await _mount(
        tester, ManagerTablePager(page: 2, pageCount: 5, onPage: pages.add),
        size: const Size(280, 180), textScale: 1.6);

    expect(tester.takeException(), isNull);
    await tester.tap(find.text('上一页'));
    await tester.tap(find.text('下一页'));
    expect(pages, [1, 3]);
  });

  for (final tone in [
    ManagerBusinessStateTone.warning,
    ManagerBusinessStateTone.success
  ]) {
    testWidgets(
        'business ${tone.name} icons have sufficient light-theme contrast',
        (tester) async {
      final theme = AppTheme.trafficEnforcementLight;
      await _mount(
          tester,
          ManagerBusinessStateView(
            icon: Icons.info_outline,
            message: '业务状态',
            tone: tone,
          ),
          theme: theme);
      final color = tester.widget<Icon>(find.byIcon(Icons.info_outline)).color!;
      final foreground = color.computeLuminance();
      final background = theme.scaffoldBackgroundColor.computeLuminance();
      final ratio = (math.max(foreground, background) + 0.05) /
          (math.min(foreground, background) + 0.05);

      expect(ratio, greaterThanOrEqualTo(3));
    });
  }
}
