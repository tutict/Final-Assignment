import 'dart:io';

import 'package:analyzer/dart/analysis/utilities.dart';
import 'package:analyzer/dart/ast/ast.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test(
    'network and realtime adapters do not choose notifications or routes',
    () {
      final violations = <String>[];
      for (final directory in ['lib/core/network', 'lib/core/realtime']) {
        for (final file in Directory(
          directory,
        ).listSync(recursive: true).whereType<File>()) {
          if (!file.path.endsWith('.dart')) continue;
          final unit = parseString(
            content: file.readAsStringSync(),
            path: file.path,
          ).unit;
          for (final directive
              in unit.directives.whereType<UriBasedDirective>()) {
            final uri = directive.uri.stringValue ?? '';
            if (uri.contains('material_ui') ||
                uri.contains('navigation_helper') ||
                uri.contains('error_handler') ||
                uri.contains('app_routes')) {
              violations.add('${file.path}: $uri');
            }
          }
        }
      }
      expect(violations, isEmpty);
    },
  );

  test(
    'the vehicle list renders controller state without its own data collection',
    () {
      final unit = parseString(
        content: File(
          'lib/features/dashboard/views/manager/pages/main_process/vehicle_list.dart',
        ).readAsStringSync(),
      ).unit;
      final page = unit.declarations.whereType<ClassDeclaration>().singleWhere(
        (declaration) =>
            declaration.namePart.typeName.lexeme == '_VehicleListState',
      );
      final fields = page.body.members.whereType<FieldDeclaration>();
      expect(
        fields.where(
          (field) =>
              field.fields.type?.toSource().contains(
                'VehicleInformationControllerApi',
              ) ??
              false,
        ),
        isEmpty,
      );
      expect(
        fields.where(
          (field) =>
              field.fields.type?.toSource().contains(
                'List<VehicleInformation>',
              ) ??
              false,
        ),
        isEmpty,
      );
    },
  );

  test('feature bindings point to their own controllers', () {
    for (final feature in ['vehicle', 'offense']) {
      final unit = parseString(
        content: File('lib/features/$feature/bindings/${feature}_binding.dart')
            .readAsStringSync(),
      ).unit;
      expect(
        unit.directives.whereType<ImportDirective>().where(
          (directive) =>
              directive.uri.stringValue?.contains(
                'features/dashboard/controllers',
              ) ??
              false,
        ),
        isEmpty,
      );
    }
  });
}
