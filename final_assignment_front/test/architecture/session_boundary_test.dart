import 'dart:io';

import 'package:analyzer/dart/analysis/utilities.dart';
import 'package:analyzer/dart/ast/ast.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('core session and transport depend on stable capabilities', () {
    final violations = <String>[];
    final folders = ['lib/core/auth', 'lib/core/network'];
    for (final folder in folders) {
      for (final file in Directory(folder).listSync(recursive: true).whereType<File>()) {
        if (!file.path.endsWith('.dart')) continue;
        final unit = parseString(content: file.readAsStringSync(), path: file.path).unit;
        for (final directive in unit.directives.whereType<UriBasedDirective>()) {
          final uris = <String?>[directive.uri.stringValue];
          if (directive is ImportDirective) {
            uris.addAll(directive.configurations.map((item) => item.uri.stringValue));
          } else if (directive is ExportDirective) {
            uris.addAll(directive.configurations.map((item) => item.uri.stringValue));
          }
          for (final uri in uris.whereType<String>()) {
            if (uri.contains('/features/') || uri.contains('/core/realtime/')) {
              violations.add('${file.path} -> $uri');
            }
          }
        }
      }
    }
    expect(violations, isEmpty);
  });
}
