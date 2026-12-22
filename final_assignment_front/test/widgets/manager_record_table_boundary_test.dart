import 'package:final_assignment_front/config/themes/app_theme.dart';
import 'package:final_assignment_front/features/dashboard/views/manager/pages/main_process/manager_business_page_chrome.dart';
import 'package:final_assignment_front/features/dashboard/views/manager/pages/main_process/manager_record_table.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';

Future<void> _mount(WidgetTester tester, Widget child,
    {Size size = const Size(800, 600), double scale = 1}) async {
  tester.view.physicalSize = size;
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.resetPhysicalSize);
  addTearDown(tester.view.resetDevicePixelRatio);
  await tester.pumpWidget(MaterialApp(
    theme: AppTheme.trafficEnforcementLight,
    builder: (context, child) => MediaQuery(
      data:
          MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(scale)),
      child: child!,
    ),
    home: Scaffold(body: child),
  ));
  await tester.pump();
}

Widget _records({List<ManagerRecordAction> actions = const []}) =>
    ManagerRecordTable(
      rows: [
        ManagerTableRow(
          cells: const [ManagerTableCell(label: '记录', value: '记录内容')],
          actions: actions,
        ),
      ],
    );

Widget _business({required Future<void> Function() refresh}) =>
    ManagerBusinessPageChrome(
      icon: Icons.receipt_long,
      title: '业务记录',
      subtitle: '查询业务记录',
      totalCount: 1,
      visibleCount: 1,
      searchBar: const SizedBox.shrink(),
      onRefresh: refresh,
      child: _records(),
    );

void main() {
  testWidgets('pulling down on a real record refreshes its business page once',
      (tester) async {
    var refreshes = 0;
    await _mount(tester, _business(refresh: () async => refreshes++));

    await tester.drag(find.text('记录内容'), const Offset(0, 320));
    await tester.pumpAndSettle();

    expect(refreshes, 1);
  });

  testWidgets('horizontal table scrolling never triggers a refresh',
      (tester) async {
    var refreshes = 0;
    await _mount(tester, _business(refresh: () async => refreshes++),
        size: const Size(320, 600));
    await tester.drag(find.text('记录内容'), const Offset(240, 0));
    await tester.pumpAndSettle();

    expect(refreshes, 0);
  });

  testWidgets(
      'large-text edit and delete actions fit and remain individually usable',
      (tester) async {
    final actions = <String>[];
    await _mount(
        tester,
        _records(actions: [
          ManagerRecordAction(
              label: '编辑', onPressed: () => actions.add('edit')),
          ManagerRecordAction(
              label: '删除',
              onPressed: () => actions.add('delete'),
              danger: true),
        ]),
        size: const Size(800, 400),
        scale: 1.8);

    expect(tester.takeException(), isNull);
    await tester.tap(find.text('编辑'));
    await tester.tap(find.text('删除'));
    expect(actions, ['edit', 'delete']);
  });

  testWidgets(
      'a selected record opens readable details in a short narrow window',
      (tester) async {
    await _mount(tester, _records(), size: const Size(360, 220), scale: 1.4);
    await tester.tap(find.text('记录内容'));
    await tester.pump();

    expect(tester.takeException(), isNull);
    expect(find.text('记录详情'), findsOneWidget);
    await tester.tap(find.byTooltip('关闭详情'));
    await tester.pump();
    expect(find.text('记录详情'), findsNothing);
    expect(find.text('记录内容'), findsOneWidget);
  });
}
