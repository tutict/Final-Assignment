import 'package:final_assignment_front/config/themes/app_theme.dart';
import 'package:final_assignment_front/core/theme/app_theme_bridge.dart';
import 'package:final_assignment_front/utils/ui/ui_utils.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:get/get.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  setUp(() {
    Get.reset();
    Get.testMode = true;
  });
  tearDown(Get.reset);

  testWidgets('modern snackbar action works within the legacy GetX overlay', (
    tester,
  ) async {
    var actions = 0;
    await tester.pumpWidget(
      GetMaterialApp(
        localizationsDelegates: appLocalizationsDelegates,
        builder: (context, child) => AppThemeBridge(
          theme: AppTheme.trafficEnforcementLight,
          child: child!,
        ),
        home: Scaffold(
          body: Builder(
            builder: (context) => ElevatedButton(
              onPressed: () => AppSnackbar.showInfo(
                context,
                message: '操作需要重试',
                actionText: '重试',
                onAction: () => actions++,
              ),
              child: const Text('显示消息'),
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    await tester.tap(find.text('显示消息'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    expect(find.text('操作需要重试'), findsOneWidget);
    await tester.tap(find.text('重试'));
    expect(actions, 1);
    expect(tester.takeException(), isNull);
    Get.closeAllSnackbars();
    await tester.pumpAndSettle();
    await tester.pumpWidget(const SizedBox.shrink());
  });
}
