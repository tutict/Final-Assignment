# ADR-001: Flutter design library migration

Status: Accepted. Date: 2026-12-22.

Flutter 3.50.4 deprecates the embedded Material/Cupertino library entry points.
The project upgrades to Dart 3.14 and the official material_ui/cupertino_ui
packages. GetX 4.7.3 and some existing stable dependencies still use the legacy
Material types; replacing GetX navigation and bindings is outside this upgrade.

Project widgets, themes and tests use the standalone design libraries. Preserve
GetMaterialApp for its routing, bindings and lifecycle behavior, and provide the
modern theme in its builder. The official MaterialUiCompatibilityBridge at this
boundary supplies legacy themes and localization delegates to package widgets.
Register both modern and legacy localization types at the root because GetX's
legacy MaterialApp validates its locale before the builder can run; this also
allows standalone GetX fixtures to render modern input controls.
Its own temporary deprecation is documented locally; project-wide analyzer rules
remain enabled. ThemeController remains the authority for the modern global theme,
including explicit theme changes previously passed to Get.changeTheme.

This bounded migration preserves the existing navigation contract and avoids
forking vendor code, duplicating theme conversion or suppressing all deprecated
API diagnostics. Complete replacement of GetX would introduce unrelated routing
and state changes. Remove the temporary bridge when stable dependencies adopt
the standalone design libraries.

Validation requires strict analysis, complete Flutter tests (including login theme,
navigation and accessibility), and a release Web build. Native platform toolchains
remain separate from this Web application upgrade.
