import 'package:final_assignment_front/config/themes/app_theme.dart';
import 'package:final_assignment_front/utils/widgets/search_filter_bar.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter/services.dart';
import 'package:flutter_localizations/flutter_localizations.dart'
    show GlobalWidgetsLocalizations;
import 'package:cupertino_ui/cupertino_ui.dart'
    show GlobalCupertinoLocalizations;
import 'package:flutter_test/flutter_test.dart';

const _types = [
  SearchFilterOption(value: 'plate', label: '按号牌号码', hintText: '搜索号牌号码'),
  SearchFilterOption(value: 'timeRange', label: '按日期范围'),
];

Future<void> _mount(
  WidgetTester tester,
  Widget child, {
  double width = 800,
  double textScale = 1,
}) async {
  tester.view.physicalSize = Size(width, 640);
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.resetPhysicalSize);
  addTearDown(tester.view.resetDevicePixelRatio);

  await tester.pumpWidget(
    MaterialApp(
      theme: AppTheme.trafficEnforcementLight,
      locale: const Locale('zh', 'CN'),
      localizationsDelegates: const [
        GlobalMaterialLocalizations.delegate,
        GlobalWidgetsLocalizations.delegate,
        GlobalCupertinoLocalizations.delegate,
      ],
      supportedLocales: const [Locale('zh', 'CN')],
      builder: (context, child) => MediaQuery(
        data: MediaQuery.of(context)
            .copyWith(textScaler: TextScaler.linear(textScale)),
        child: child!,
      ),
      home: Scaffold(
        body: SingleChildScrollView(
          child: Padding(padding: const EdgeInsets.all(16), child: child),
        ),
      ),
    ),
  );
  await tester.pump();
}

void main() {
  testWidgets('external clear immediately clears the visible query', (
    tester,
  ) async {
    final controller = TextEditingController(text: '沪A12345');
    addTearDown(controller.dispose);
    await _mount(
      tester,
      SearchFilterBar(controller: controller, onSearch: (_) {}),
    );

    controller.clear();
    await tester.pump();

    final field = tester.widget<TextField>(find.byType(TextField));
    expect(field.controller!.text, isEmpty);
    expect(find.byType(Chip), findsNothing);
  });

  testWidgets('editing preserves selection and Chinese IME composition', (
    tester,
  ) async {
    final controller = TextEditingController();
    addTearDown(controller.dispose);
    await _mount(
      tester,
      SearchFilterBar(controller: controller, onSearch: (_) {}),
    );
    await tester.tap(find.byType(TextField));

    const value = TextEditingValue(
      text: '驾驶员',
      selection: TextSelection.collapsed(offset: 2),
      composing: TextRange(start: 0, end: 2),
    );
    tester.testTextInput.updateEditingValue(value);
    await tester.pump();

    expect(controller.value, value);
  });

  testWidgets(
    'the active keyword chip follows text edits without a parent rebuild',
    (tester) async {
      final controller = TextEditingController();
      addTearDown(controller.dispose);
      await _mount(
        tester,
        SearchFilterBar(controller: controller, onSearch: (_) {}),
      );

      await tester.enterText(find.byType(TextField), '沪A12345');
      await tester.pump();

      expect(find.text('筛选：沪A12345'), findsOneWidget);
    },
  );

  testWidgets(
    'an internally owned query can also be cleared through its chip',
    (tester) async {
      final queries = <String>[];
      await _mount(tester, SearchFilterBar(onSearch: queries.add));
      await tester.enterText(find.byType(TextField), '驾驶员');
      await tester.pump();

      expect(find.text('筛选：驾驶员'), findsOneWidget);
      await tester.tap(find.byTooltip('删除'));
      await tester.pump();

      expect(
        tester.widget<TextField>(find.byType(TextField)).controller!.text,
        isEmpty,
      );
      expect(queries.last, isEmpty);
      expect(find.byType(Chip), findsNothing);
    },
  );

  testWidgets('Enter selects the highlighted suggestion exactly once', (
    tester,
  ) async {
    final selected = <String>[];
    final submitted = <String>[];
    await _mount(
      tester,
      SearchFilterBar(
        onSearch: (_) {},
        onChanged: (_) {},
        onSelected: selected.add,
        onSubmitted: submitted.add,
        suggestions: (_) => const ['沪A12345', '沪A12346'],
      ),
    );
    await tester.enterText(find.byType(TextField), '沪A');
    await tester.pumpAndSettle();
    expect(find.text('沪A12346'), findsOneWidget);

    await tester.sendKeyEvent(LogicalKeyboardKey.arrowDown);
    await tester.pump();
    await tester.testTextInput.receiveAction(TextInputAction.search);
    await tester.pump();

    expect(selected, ['沪A12346']);
    expect(submitted, isEmpty, reason: '选择建议后不能再提交旧的未补全文本');
  });

  testWidgets('long search types fit a narrow page with enlarged text', (
    tester,
  ) async {
    await _mount(
      tester,
      SearchFilterBar(
        onSearch: (_) {},
        searchTypes: const [
          SearchFilterOption(value: 'driver', label: '按驾驶员姓名或身份证号码查询'),
          SearchFilterOption(value: 'plate', label: '按号牌号码查询'),
        ],
        selectedSearchType: 'driver',
        onTypeChanged: (_) {},
      ),
      width: 320,
      textScale: 1.8,
    );

    expect(tester.takeException(), isNull);
    expect(tester.getSize(find.byType(TextField)).width, greaterThan(200));
  });

  testWidgets(
    'date mode keeps its type selector usable when text search is disabled',
    (tester) async {
      final types = <String>[];
      await _mount(
        tester,
        SearchFilterBar(
          onSearch: (_) {},
          searchEnabled: false,
          searchTypes: _types,
          selectedSearchType: 'timeRange',
          onTypeChanged: types.add,
          showDateRange: true,
          onDateRangeChanged: (_) {},
        ),
      );

      expect(tester.widget<TextField>(find.byType(TextField)).enabled, isFalse);
      await tester.tap(find.byType(DropdownButton<String>));
      await tester.pumpAndSettle();
      await tester.tap(find.text('按号牌号码').last);
      await tester.pumpAndSettle();

      expect(types, ['plate']);
      expect(find.byTooltip('按日期范围搜索'), findsOneWidget);
    },
  );

  testWidgets(
    'replacing an external controller updates the query and detaches the old one',
    (tester) async {
      final first = TextEditingController(text: '旧查询');
      final second = TextEditingController(text: '新查询');
      addTearDown(first.dispose);
      addTearDown(second.dispose);
      var current = first;
      late StateSetter update;
      await _mount(
        tester,
        StatefulBuilder(
          builder: (context, setState) {
            update = setState;
            return SearchFilterBar(controller: current, onSearch: (_) {});
          },
        ),
      );

      update(() => current = second);
      await tester.pump();
      first.text = '不应显示';
      await tester.pump();

      expect(
        tester.widget<TextField>(find.byType(TextField)).controller!.text,
        '新查询',
      );
      await tester.pumpWidget(const SizedBox.shrink());
      expect(() => second.text = '外部仍持有控制器', returnsNormally);
    },
  );

  testWidgets('date ranges show dates without timestamps', (tester) async {
    await _mount(
      tester,
      DateRangeFilter(
        startDate: DateTime(2026, 11, 1),
        endDate: DateTime(2026, 11, 2),
        onChanged: (_) {},
      ),
    );

    expect(find.text('2026-11-01 至 2026-11-02'), findsOneWidget);
  });

  testWidgets('a date picker does not call a detached filter', (tester) async {
    var visible = true;
    late StateSetter update;
    final ranges = <DateTimeRange?>[];
    await _mount(
      tester,
      StatefulBuilder(
        builder: (context, setState) {
          update = setState;
          return visible
              ? DateRangeFilter(
                  startDate: DateTime(2026, 11, 1),
                  endDate: DateTime(2026, 11, 2),
                  firstDate: DateTime(2026),
                  lastDate: DateTime(2026, 12, 31),
                  onChanged: ranges.add,
                )
              : const SizedBox.shrink();
        },
      ),
    );
    await tester.tap(find.byTooltip('按日期范围搜索'));
    await tester.pumpAndSettle();

    update(() => visible = false);
    await tester.pumpAndSettle();
    await tester.tap(find.text('保存'));
    await tester.pumpAndSettle();

    expect(ranges, isEmpty);
  });
}
