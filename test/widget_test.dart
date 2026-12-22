import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/domain.dart';
import 'package:homecinema/main.dart';
import 'package:material_ui/material_ui.dart';

import 'dart:ui' as ui;
import 'dart:io';

import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';

void main() {
  test('Only local addresses for media services', () {
    expect(checkedUrl('192.168.3.27:8090/'), 'http://192.168.3.27:8090');
    for (final s in [
      'http://127.0.0.1',
      'file:///etc/passwd',
      '192.168.1.1?apikey=test',
      'https://outside.example',
      'http://key@10.0.0.1:99',
    ]) {
      expect(() => checkedUrl(s), throwsFormatException);
    }
  });
  test('Extensions must have an explicit JS path', () {
    expect(
      checkedUrl('https://example.org/a.js', plugin: true),
      'https://example.org/a.js',
    );
    expect(
      () => checkedUrl('http://other.example/test.js', plugin: true),
      throwsFormatException,
    );
  });
  test('No duplicates or two variants of online.js', () {
    final a = builtin(catalog.first);
    expect(
      () => amended(defaults(), {
        'plugins': [a, a],
      }),
      throwsFormatException,
    );
    expect(
      () => amended(defaults(), {
        'plugins': [
          {'url': '/online.js'},
          {'url': '/mi8-live.js'},
        ],
      }),
      throwsFormatException,
    );
  });
  test(
    'Owned runtime migration retains extensions but removes old servers',
    () {
      final plugin = builtin(catalog.first);
      final old = {
        'rev': 8,
        'embedded': false,
        'parser': 'http://10.0.0.4:9696',
        'apiKey': 'old',
        'torrent': 'http://10.0.0.4:8090',
        'plugins': [plugin],
      };
      final migrated = ownedProfile(old);
      expect(migrated['rev'], 9);
      expect(migrated['plugins'], [plugin]);
      expect(migrated['managedParser'], false);
      expect(migrated.containsKey('apiKey'), false);
      expect(migrated.containsKey('parser'), false);
      expect(ownedProfile(migrated), migrated);
    },
  );
  test('Only the applied revision counts', () {
    expect(amended(defaults(), {'rev': 0})['rev'], 2);
    expect(syncStatus('2:ok', 3), contains('Нет'));
    expect(syncStatus('3:ok', 3), contains('приняты'));
    expect(syncStatus('3:pending', 3), contains('открытии'));
  });
  testWidgets('Install, server and catalog on a small screen', (tester) async {
    tester.view.physicalSize = Platform.environment.containsKey('HC_SHOTS')
        ? const Size(780, 1740)
        : const Size(720, 1560);
    tester.view.devicePixelRatio = 2;
    final storage = <String, String>{};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, (call) async {
          switch (call.method) {
            case 'load':
              return storage[call.arguments['key']] ?? '';
            case 'save':
              storage[call.arguments['key']] = call.arguments['value'];
              return true;
            case 'state':
              return {'ready': false};
            case 'local':
              return '';
            default:
              return null;
          }
        });
    if (Platform.environment.containsKey('HC_SHOTS')) {
      await tester.runAsync(() async {
        final fonts =
            "${Platform.environment['FLUTTER_ROOT']}/bin/cache/artifacts/material_fonts";
        Future<ByteData> font(String name) async =>
            ByteData.sublistView(await File('$fonts/$name').readAsBytes());
        await (FontLoader('Roboto')
              ..addFont(font('Roboto-Regular.ttf'))
              ..addFont(font('Roboto-Medium.ttf'))
              ..addFont(font('Roboto-Bold.ttf')))
            .load();
        await (FontLoader(
          'MaterialIcons',
        )..addFont(font('MaterialIcons-Regular.otf'))).load();
      });
    }
    final boundary = GlobalKey();
    Widget app = const HomeCinema();
    if (Platform.environment.containsKey('HC_SHOTS')) {
      // Flutter tests resolve unspecified button fonts to the test font Ahem.
      app = Builder(
        builder: (context) {
          final root = const HomeCinema().build(context) as MaterialApp;
          final base = root.theme!;
          final style = base.filledButtonTheme.style!;
          final label = style.textStyle!.resolve({})!;
          return MaterialApp(
            debugShowCheckedModeBanner: false,
            theme: base.copyWith(
              filledButtonTheme: FilledButtonThemeData(
                style: style.copyWith(
                  textStyle: WidgetStatePropertyAll(
                    label.copyWith(fontFamily: 'Roboto'),
                  ),
                ),
              ),
            ),
            home: root.home,
          );
        },
      );
    }
    await tester.pumpWidget(RepaintBoundary(key: boundary, child: app));
    await tester.pumpAndSettle();
    expect(find.text('Найти телевизор'), findsOneWidget);
    for (final screen in ['Телевизоры', 'Сервер', 'Расширения']) {
      await tester.tap(find.text(screen).last);
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      if (Platform.environment.containsKey('HC_SHOTS')) {
        await tester.runAsync(() async {
          final img =
              await (boundary.currentContext!.findRenderObject()
                      as RenderRepaintBoundary)
                  .toImage(pixelRatio: 2);
          final bytes = await img.toByteData(format: ui.ImageByteFormat.png);
          File('build/$screen.png')
              .writeAsBytesSync(bytes!.buffer.asUint8List());
        });
      }
    }
    await tester.tap(find.byType(Switch).first);
    await tester.pumpAndSettle();
    expect(storage['config'], contains('Крупные подписи'));
    await tester.pumpWidget(const SizedBox.shrink());
  });
}
