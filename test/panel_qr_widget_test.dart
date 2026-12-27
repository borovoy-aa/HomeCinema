import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/ui/panel_qr.dart';
import 'package:homecinema/main.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  test('QR only accepts the exact private station HTTPS endpoint', () {
    for (final ip in [
      '10.1.2.3',
      '172.16.0.2',
      '172.31.255.2',
      '192.168.0.72',
    ]) {
      final url = 'https://$ip:18762/panel/';
      expect(lanPanelAddress(url), url);
    }
    for (final value in [
      null,
      0,
      '',
      'https://10.1.2.3:18762/panel/?token=123',
      'https://secret@10.1.2.3:18762/panel/',
      'https://10.1.2.3:18762/panel/#123',
      'https://8.8.8.8:18762/panel/',
      'https://localhost:18762/panel/',
      'https://172.32.0.1:18762/panel/',
      'https://127.0.0.1:18762/panel/',
      'https://10.01.2.3:18762/panel/',
      'https://10.1.2.256:18762/panel/',
      'https://10.1.2.3:18762/panel/\n',
      'https://10.1.2.3:18762/panel/secret',
      'http://10.1.2.3:18762/panel/',
      'https://10.1.2.3:12345/panel/',
    ]) {
      expect(lanPanelAddress(value), isNull, reason: '$value');
    }
  });

  testWidgets(
    'Files QR follows confirmed address and disappears on stale or stopped server',
    (tester) async {
      tester.view.physicalSize = const Size(720, 2400);
      tester.view.devicePixelRatio = 2;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      String url = 'https://192.168.0.72:18762/panel/';
      bool available = true, fresh = true, ready = true;
      final calls = <String>[];
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(native, (call) async {
        calls.add(call.method);
        if (call.method == 'load') return '';
        if (call.method == 'state') {
          if (!fresh) return null;
          return {
            'ready': ready,
            'active': ready,
            'panelReady': available,
            'panelUrl': url,
            'dropState': 'idle',
            'dropCapacity': 3221225472,
          };
        }
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(native, null));
      await tester.pumpWidget(const HomeCinema());
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const ValueKey('omni:streams')));
      await tester.pumpAndSettle();
      await tester.tap(find.widgetWithText(ListTile,'Файлы'));
      await tester.pumpAndSettle();

      final show = find.text('Показать QR-код');
      final qr = find.byKey(const ValueKey('panel-address-qr'));
      expect(qr, findsNothing);
      expect(find.text(url), findsOneWidget);
      expect(find.text('Копировать адрес'), findsOneWidget);
      expect(find.text('Настроить подключение браузера'), findsOneWidget);
      await tester.ensureVisible(show);
      await tester.tap(show);
      await tester.pumpAndSettle();
      expect(qr, findsOneWidget);
      expect(tester.takeException(), isNull);
      expect(
        calls.where(
          (c) => c.startsWith('panel') || c == 'start' || c == 'stop',
        ),
        isEmpty,
      );
      if (Platform.environment.containsKey('HC_QR_SHOTS')) {
        await _captureQr(tester, qr, 'first');
      }

      url = 'https://10.10.0.28:18762/panel/';
      await tester.pump(const Duration(seconds: 16));
      await tester.pumpAndSettle();
      expect(find.text(url), findsOneWidget);
      expect(find.text('https://192.168.0.72:18762/panel/'), findsNothing);
      expect(qr, findsOneWidget);
      if (Platform.environment.containsKey('HC_QR_SHOTS')) {
        await _captureQr(tester, qr, 'second');
      }

      fresh = false;
      await tester.pump(const Duration(seconds: 16));
      await tester.pumpAndSettle();
      expect(qr, findsNothing);
      expect(show, findsNothing);
      expect(find.text(url), findsNothing);

      fresh = true;
      ready = false;
      await tester.pump(const Duration(seconds: 16));
      await tester.pumpAndSettle();
      expect(qr, findsNothing);
      expect(show, findsNothing);

      ready = true;
      available = false;
      await tester.pump(const Duration(seconds: 16));
      await tester.pumpAndSettle();
      expect(show, findsNothing);

      available = true;
      url = 'https://10.10.0.28:18762/panel/?token=secret';
      await tester.pump(const Duration(seconds: 16));
      await tester.pumpAndSettle();
      expect(show, findsNothing);
      expect(find.text(url), findsNothing);
      expect(
        find.textContaining('Адрес панели не подтверждён'),
        findsOneWidget,
      );
      expect(tester.takeException(), isNull);

      await tester.pumpWidget(const SizedBox.shrink());
    },
  );
}

Future<void> _captureQr(WidgetTester tester, Finder qr, String name) async {
  await tester.ensureVisible(qr);
  await tester.pumpAndSettle();
  await tester.runAsync(() async {
    final boundary = tester.renderObject<RenderRepaintBoundary>(qr);
    final image = await boundary.toImage(pixelRatio: 2);
    final bytes = await image.toByteData(format: ui.ImageByteFormat.png);
    await File('build/panel-qr-$name.png')
        .writeAsBytes(bytes!.buffer.asUint8List());
    image.dispose();
  });
}
