import 'package:final_assignment_front/config/themes/app_theme.dart';
import 'package:final_assignment_front/features/dashboard/views/shared/widgets/skeleton.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';

Widget _shimmer({required bool reduceMotion}) => Directionality(
      textDirection: TextDirection.ltr,
      child: MediaQuery(
        data: MediaQueryData(disableAnimations: reduceMotion),
        child: Theme(
          data: AppTheme.trafficEnforcementLight,
          child: const Center(
              child: ShimmerMask(child: SizedBox(width: 120, height: 24))),
        ),
      ),
    );

void main() {
  testWidgets('shimmer stops scheduling frames when reduced motion is enabled',
      (tester) async {
    await tester.pumpWidget(_shimmer(reduceMotion: true));
    await tester.pumpAndSettle(
      const Duration(milliseconds: 100),
      EnginePhase.sendSemanticsUpdate,
      const Duration(milliseconds: 500),
    );

    expect(tester.binding.hasScheduledFrame, isFalse);
  });

  testWidgets('shimmer follows reduced-motion changes while mounted',
      (tester) async {
    await tester.pumpWidget(_shimmer(reduceMotion: false));
    await tester.pump(const Duration(milliseconds: 100));
    expect(tester.binding.hasScheduledFrame, isTrue);

    await tester.pumpWidget(_shimmer(reduceMotion: true));
    await tester.pumpAndSettle(
      const Duration(milliseconds: 100),
      EnginePhase.sendSemanticsUpdate,
      const Duration(milliseconds: 500),
    );
    expect(tester.binding.hasScheduledFrame, isFalse);

    await tester.pumpWidget(_shimmer(reduceMotion: false));
    await tester.pump(const Duration(milliseconds: 100));
    expect(tester.binding.hasScheduledFrame, isTrue);
  });
}
