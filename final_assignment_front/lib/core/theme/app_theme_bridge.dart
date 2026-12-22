import 'package:material_ui/material_ui.dart';
import 'package:flutter_localizations/flutter_localizations.dart' as legacy;

/// GetMaterialApp validates its legacy delegates before the builder runs;
/// modern controls and legacy package controls therefore both need delegates.
const appLocalizationsDelegates = <LocalizationsDelegate<dynamic>>[
  ...GlobalMaterialLocalizations.delegates,
  // GetX's root still requires the legacy Material localization type.
  // ignore: deprecated_member_use
  legacy.GlobalMaterialLocalizations.delegate,
  // GetX's route transitions still require the legacy Cupertino type.
  // ignore: deprecated_member_use
  legacy.GlobalCupertinoLocalizations.delegate,
];

/// Keeps stable GetX and legacy package widgets within the modern app theme.
class AppThemeBridge extends StatelessWidget {
  const AppThemeBridge({super.key, required this.theme, required this.child});

  final ThemeData theme;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    return Theme(
      data: theme,
      child: ScaffoldMessenger(
        // Official migration utility, retained only until stable GetX and the
        // remaining package widgets adopt material_ui. No global lint is disabled.
        // ignore: deprecated_member_use
        child: MaterialUiCompatibilityBridge(child: child),
      ),
    );
  }
}
