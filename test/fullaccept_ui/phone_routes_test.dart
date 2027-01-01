import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/foundation.dart' show debugPrintSynchronously;
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/main.dart';
import 'package:homecinema/omni_navigation.dart';
import 'package:material_ui/material_ui.dart';

// Cover *interaction*, not just the ability to restore a stored route ID.
const edges = <OmniPage, String>{
  OmniPage.sources: 'Источники',
  OmniPage.extensions: 'Расширения',
  OmniPage.catalog: 'Открыть каталог',
  OmniPage.files: 'Файлы',
  OmniPage.browser: 'Подключение браузера',
  OmniPage.phoneResources: 'Нагрузка',
  OmniPage.resourceCharts: 'Графики',
  OmniPage.resourceModules: 'Модули',
  OmniPage.diagnostics: 'Диагностика',
  OmniPage.appearance: 'Оформление и экран',
  OmniPage.recovery: 'Восстановление',
  OmniPage.backup: 'Резервные копии',
  OmniPage.advanced: 'Дополнительно',
  OmniPage.station: 'Сервер',
};
const buttonEdges = {
  OmniPage.catalog,
  OmniPage.resourceCharts,
  OmniPage.resourceModules,
};
const id = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
const second = 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb';

Future<void> settle(WidgetTester t) async {
  await t.pump();
  await t.pump(const Duration(milliseconds: 350));
  await t.pump();
  expect(t.takeException(), isNull);
}

void main() {
  testWidgets(
    'fullaccept startup waits for native state, stale panel offers a local retry',
    (t) async {
      final messenger = t.binding.defaultBinaryMessenger;
      final first = Completer<Object?>();
      var reads = 0;
      var restored = false;
      final calls = <String>[];
      messenger.setMockMethodCallHandler(native, (call) async {
        calls.add(call.method);
        if (call.method == 'load') {
          if (call.arguments['key'] == 'navigationRoute') {
            return jsonEncode({
              'page': 'browser',
              'path': ['settings'],
            });
          }
          return '';
        }
        if (call.method == 'state') {
          reads++;
          if (reads == 1) return first.future;
          return restored
              ? {'ready': false, 'active': false, 'panelReady': false}
              : null;
        }
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(native, null));
      await t.pumpWidget(const HomeCinema());
      await t.pump();
      expect(find.byType(CircularProgressIndicator), findsOneWidget);
      first.complete(null);
      await settle(t);
      expect(find.text('Нет свежего состояния веб-панели.'), findsOneWidget);
      final retry = find.text('Обновить состояние');
      expect(retry.hitTestable(), findsOneWidget);
      restored = true;
      final before = reads;
      await t.tap(retry);
      await settle(t);
      expect(reads, before + 1);
      expect(find.text('Нет свежего состояния веб-панели.'), findsNothing);
      final next = find.text('К запуску сервера');
      await t.scrollUntilVisible(
        next,
        180,
        scrollable: find.byType(Scrollable).first,
      );
      await settle(t);
      expect(next.hitTestable(), findsOneWidget);
      expect(
        calls.where(
          (m) => ['start', 'stop', 'deploy', 'tvKey', 'panelStart'].contains(m),
        ),
        isEmpty,
      );
      await t.pumpWidget(const SizedBox.shrink());
      await t.pump();
    },
  );
  final out = Platform.environment['NODE01_UI_OUT'];
  for (final size in const [Size(320, 640), Size(360, 800), Size(412, 915)]) {
    for (final scale in const [1.0, 1.3, 2.0]) {
      final tag = '${size.width.toInt()}x${size.height.toInt()}-x$scale';
      testWidgets('fullaccept routes $tag', (t) async {
        t.view.physicalSize = size;
        t.view.devicePixelRatio = 1;
        t.platformDispatcher.textScaleFactorTestValue = scale;
        addTearDown(t.view.resetPhysicalSize);
        addTearDown(t.view.resetDevicePixelRatio);
        addTearDown(t.platformDispatcher.clearTextScaleFactorTestValue);
        final messenger = t.binding.defaultBinaryMessenger;
        final calls = <String>[];
        messenger.setMockMethodCallHandler(native, (call) async {
          calls.add(call.method);
          if (call.method == 'load') {
            if (call.arguments['key'] == 'deviceScope') {
              return jsonEncode({'id': id, 'global': false});
            }
            if (call.arguments['key'] == 'tvs') {
              return jsonEncode([
                {
                  'id': id,
                  'name': 'Телевизор с длинным именем в гостиной',
                  'host': '192.0.2.1',
                  'port': 5555,
                  'installed': true,
                },
                {
                  'id': second,
                  'name': 'Другой телевизор',
                  'host': '192.0.2.2',
                  'port': 5555,
                },
              ]);
            }
            return '';
          }
          if (call.method == 'save' || call.method == 'saveNavigation') {
            return true;
          }
          if (call.method == 'state') {
            return {
              'ready': true,
              'active': true,
              'linked.$id': true,
              'seen.$id': 0,
              'ack.$id': '1:ok',
              'torrReady': true,
              'onlineReady': false,
              'castSupported': true,
              'panelReady': false,
            };
          }
          return null;
        });
        addTearDown(() => messenger.setMockMethodCallHandler(native, null));
        final boundary = GlobalKey();
        final captureAll = out != null && size.width == 360 && scale == 1;
        final captureNarrow = out != null && size.width == 320 && scale == 2;
        await t.runAsync(() async {
          final fonts = Platform.environment['FLUTTER_ROOT'];
          if ((captureAll || captureNarrow) && fonts == null) {
            throw StateError(
              'FLUTTER_ROOT needed for screenshot material icons',
            );
          }
          // Always measure real Cyrillic glyphs, even when not saving an image.
          for (final e in {
            'Onest': 'android/app/src/main/assets/panel/onest.ttf',
            if (fonts != null)
              'MaterialIcons':
                  '$fonts/bin/cache/artifacts/material_fonts/MaterialIcons-Regular.otf',
          }.entries) {
            await (FontLoader(e.key)..addFont(
                  File(e.value).readAsBytes().then(ByteData.sublistView),
                ))
                .load();
          }
        });
        await t.pumpWidget(
          RepaintBoundary(key: boundary, child: const HomeCinema()),
        );
        await settle(t);
        final visited = <OmniPage>{};
        final rows = <Map<String, Object?>>[];
        Finder page(OmniPage p) => find.byKey(ValueKey('page:${p.stableKey}'));
        Finder list(OmniPage p) => find
            .descendant(of: page(p), matching: find.byType(Scrollable))
            .first;
        Future<void> toStart(OmniPage p) async {
          final scroll = list(p);
          for (var n = 0; n < 100; n++) {
            if (t.state<ScrollableState>(scroll).position.pixels <= 1) return;
            await t.drag(scroll, const Offset(0, 320), warnIfMissed: false);
            await settle(t);
          }
          fail('Could not scroll to the start: ${p.name}');
        }

        Future<void> visit(OmniPage p) async {
          expect(page(p), findsOneWidget, reason: p.name);
          expect(visited.add(p), isTrue, reason: 'duplicate ${p.name}');
          await toStart(p);
          final title = find
              .descendant(of: page(p), matching: find.text(p.title))
              .first;
          expect(
            title.hitTestable(),
            findsOneWidget,
            reason: 'title ${p.name} $tag',
          );
          expect(t.getSemantics(title).label, contains(p.title));
          String? shot;
          if (captureAll ||
              (captureNarrow &&
                  [
                    OmniPage.home,
                    OmniPage.sources,
                    OmniPage.televisions,
                    OmniPage.phoneResources,
                  ].contains(p))) {
            shot = '$tag-${p.name}.png';
            await t.runAsync(() async {
              final dest = Directory('$out/phone')..createSync(recursive: true);
              final image =
                  await (boundary.currentContext!.findRenderObject()!
                          as RenderRepaintBoundary)
                      .toImage(pixelRatio: 1);
              try {
                final bytes = await image.toByteData(
                  format: ui.ImageByteFormat.png,
                );
                if (bytes == null) throw StateError('No raster for ${p.name}');
                await File('${dest.path}/$shot').writeAsBytes(
                  bytes.buffer.asUint8List(
                    bytes.offsetInBytes,
                    bytes.lengthInBytes,
                  ),
                );
              } finally {
                image.dispose();
              }
            });
          }
          // Force layout of lazy cards beyond the first viewport, including the bottom action.
          final scroll = list(p);
          var steps = 0;
          while (t.state<ScrollableState>(scroll).position.extentAfter > 1) {
            expect(
              ++steps,
              lessThan(120),
              reason: 'cannot reach bottom: ${p.name} $tag',
            );
            final old = t.state<ScrollableState>(scroll).position.pixels;
            await t.drag(scroll, const Offset(0, -260), warnIfMissed: false);
            await settle(t);
            expect(
              t.state<ScrollableState>(scroll).position.pixels,
              greaterThan(old),
              reason: 'scroll blocked: ${p.name} $tag',
            );
          }
          rows.add({
            'page': p.name,
            'title': p.title,
            'size': tag,
            'stepsToEnd': steps,
            'screenshot': shot,
          });
          for (final child in edges.keys.where((v) => v.parent == p)) {
            await toStart(p);
            final text = find.text(edges[child]!);
            final entry = buttonEdges.contains(child)
                ? text
                : find.descendant(of: find.byType(ListTile), matching: text);
            final link = find.descendant(of: page(p), matching: entry);
            await t.scrollUntilVisible(
              link,
              200,
              scrollable: list(p),
              maxScrolls: 120,
            );
            await settle(t);
            expect(
              link.hitTestable(),
              findsOneWidget,
              reason: '${p.name} -> ${child.name} $tag',
            );
            await t.tap(link);
            await settle(t);
            await visit(child);
            await t.binding.handlePopRoute();
            await settle(t);
            expect(
              page(p),
              findsOneWidget,
              reason: 'Back from ${child.name} must restore ${p.name}',
            );
          }
        }

        for (final tab in OmniTab.values) {
          final nav = find.byKey(ValueKey('omni:${tab.name}'));
          expect(nav.hitTestable(), findsOneWidget);
          await t.tap(nav);
          await settle(t);
          await visit(tab.root);
        }
        expect(visited, OmniPage.values.toSet());
        expect(
          calls.where(
            (m) => [
              'start',
              'stop',
              'deploy',
              'tvKey',
              'personalPlaybackOffer',
              'personalPlaybackControl',
            ].contains(m),
          ),
          isEmpty,
        );
        final obs = {
          'surface': 'Flutter widget / simulated native state',
          'fixture': 'two TVs; mixed availability',
          'sha': Platform.environment['GITHUB_SHA'],
          'viewport': tag,
          'rows': rows,
        };
        debugPrintSynchronously('FULLACCEPT_UI ${jsonEncode(obs)}');
        if (out != null) {
          await t.runAsync(() async {
            final dir = Directory('$out/phone')..createSync(recursive: true);
            await File('${dir.path}/$tag.json').writeAsString(jsonEncode(obs));
          });
        }
        await t.pumpWidget(const SizedBox.shrink());
        await t.pump();
      });
    }
  }
}
