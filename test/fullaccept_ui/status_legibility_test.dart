import 'dart:convert';
import 'dart:io';

import 'package:flutter/foundation.dart' show debugPrintSynchronously;
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/main.dart';
import 'package:material_ui/material_ui.dart';

// Regression for a concrete missing status, not a ban on wrapping titles.
void main() {
  testWidgets(
    'fullaccept sighted and semantics users can read the working-server status at 200%',
    (t) async {
      t.view.devicePixelRatio = 1;
      t.view.physicalSize = const Size(320, 640);
      t.platformDispatcher.textScaleFactorTestValue = 2;
      addTearDown(t.view.resetPhysicalSize);
      addTearDown(t.view.resetDevicePixelRatio);
      addTearDown(t.platformDispatcher.clearTextScaleFactorTestValue);
      final messenger = t.binding.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(native, (call) async {
        if (call.method == 'load') return '';
        if (call.method == 'state') return {'active': true, 'ready': true};
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(native, null));
      await t.runAsync(() async {
        await (FontLoader('Onest')..addFont(
              File('android/app/src/main/assets/panel/onest.ttf')
                  .readAsBytes()
                  .then(ByteData.sublistView),
            ))
            .load();
      });
      await t.pumpWidget(const HomeCinema());
      await t.pumpAndSettle();
      const status = 'Сервер доступен';
      final action = find.byKey(const ValueKey('station-monitor-entry'));
      expect(action.hitTestable(), findsOneWidget);
      final spoken = t.getSemantics(action).label;
      expect(spoken, contains(status));
      final text = find.descendant(of: action, matching: find.text(status));
      final render = t.renderObject<RenderParagraph>(
        find.descendant(of: text, matching: find.byType(RichText)),
      );
      expect(
        render.didExceedMaxLines,
        isFalse,
        reason: '320×640, 200%, Onest: the visible server status must not end in an ellipsis. Wrapping to multiple lines is fine.',
      );
      await t.tap(action);
      await t.pumpAndSettle();
      expect(find.byKey(const ValueKey('page:phoneResources')), findsOneWidget);
      await t.pumpWidget(const SizedBox.shrink());
      await t.pump();
    },
  );
  testWidgets(
    'fullaccept ambiguous extension scopes are distinguishable before applying changes',
    (t) async {
      const name = 'Телевизор с длинным именем в гостиной';
      const id = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
      t.view.devicePixelRatio = 1;
      t.view.physicalSize = const Size(360, 800);
      addTearDown(t.view.resetPhysicalSize);
      addTearDown(t.view.resetDevicePixelRatio);
      final messenger = t.binding.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(native, (call) async {
        if (call.method == 'load') {
          return switch (call.arguments['key']) {
            'tvs' => jsonEncode([
              {
                'id': id,
                'host': '192.0.2.1',
                'port': 5555,
                'name': name,
                'installed': true,
              },
              {
                'id': 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb',
                'host': '192.0.2.2',
                'port': 5555,
                'name': 'Телевизор с длинным именем в спальне',
                'installed': true,
              },
            ]),
            'deviceScope' => jsonEncode({'id': id, 'global': false}),
            'navigationRoute' => jsonEncode({
              'page': 'catalog',
              'path': ['cinema', 'extensions'],
            }),
            _ => '',
          };
        }
        if (call.method == 'state') return {'active': true, 'ready': true};
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(native, null));
      await t.runAsync(() async {
        await (FontLoader('Onest')..addFont(
              File('android/app/src/main/assets/panel/onest.ttf')
                  .readAsBytes()
                  .then(ByteData.sublistView),
            ))
            .load();
      });
      await t.pumpWidget(const HomeCinema());
      await t.pumpAndSettle();
      expect(find.byKey(const ValueKey('page:catalog')), findsOneWidget);
      final scope = find.byKey(const ValueKey('extensions-device'));
      expect(scope.hitTestable(), findsOneWidget);
      expect(t.getSemantics(scope).label, contains(name));
      bool finalGlyphVisible(Finder parent, String label) {
        final text = find.descendant(of: parent, matching: find.text(label));
        final render = t.renderObject<RenderParagraph>(
          find.descendant(of: text, matching: find.byType(RichText)),
        );
        final end = render.getBoxesForSelection(
          TextSelection(
            baseOffset: label.length - 1,
            extentOffset: label.length,
          ),
        );
        if (end.isEmpty) return false;
        final check = render.localToGlobal(end.last.toRect().centerRight);
        final bounds = t
            .getRect(parent)
            .intersect(render.localToGlobal(Offset.zero) & render.size);
        return bounds.inflate(1).contains(check);
      }

      final direct = finalGlyphVisible(scope, name);
      final chooser = find.byKey(const ValueKey('extension-scope'));
      expect(chooser.hitTestable(), findsOneWidget);
      await t.tap(chooser);
      await t.pumpAndSettle();
      const other = 'Телевизор с длинным именем в спальне';
      for (final key in [name, other]) {
        final tile = find.widgetWithText(ListTile, key);
        expect(tile.hitTestable(), findsOneWidget);
        expect(t.widget<ListTile>(tile).selected, key == name);
        expect(
          finalGlyphVisible(tile, key),
          isTrue,
          reason: 'The picker must show the distinguishing suffix and the active choice even if the scope chip clips.',
        );
      }
      await t.tap(find.widgetWithText(ListTile, other));
      await t.pumpAndSettle();
      expect(t.getSemantics(scope).label, contains(other));
      debugPrintSynchronously(
        'FULLACCEPT_UI_SCOPE chipSuffixVisible=$direct pickerBothFullyDistinguishable=true switchTargetConfirmed=true',
      );
      await t.pumpWidget(const SizedBox.shrink());
      await t.pump();
    },
  );
}
