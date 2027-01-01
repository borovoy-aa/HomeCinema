import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/main.dart';
import 'package:material_ui/material_ui.dart';

// Run in both configurations: D0 must retain the original screen, D1 must
// not turn an acknowledged profile or an open ADB port into working playback.
void main() {
  const enabled = bool.fromEnvironment('NODE01_TV_TOOLKIT');
  const id = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
  const other = 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb';
  testWidgets('PR02 D${enabled ? 1 : 0} on a saved TV with one-way contact',
      (tester) async {
    final calls = <String>[];
    final messenger = tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native, (call) async {
      calls.add(call.method);
      if (call.method == 'load') {
        if (call.arguments['key'] == 'tvs') {
          return jsonEncode([
            {'id': id, 'name': 'TCL', 'host': '192.168.1.7', 'port': 5555, 'installed': true},
          ]);
        }
        return '';
      }
      if (call.method == 'state') {
        return {'ready': true, 'active': true, 'linked.$id': true,
          'seen.$id': 0, 'ack.$id': '1:ok', 'torrReady': true,
          'onlineReady': true, 'playback.$other': {'status': 'presented'}};
      }
      if (call.method == 'save' || call.method == 'saveNavigation') return true;
      return null;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(native, null));
    await tester.pumpWidget(const HomeCinema());
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('omni:television')));
    await tester.pumpAndSettle();
    final card = find.byKey(const ValueKey('tv-toolkit-card'));
    if (enabled) {
      expect(card, findsOneWidget);
      expect(find.descendant(of: card, matching: find.text('Мой телевизор')), findsOneWidget);
      expect(find.descendant(of: card, matching: find.text('Проверить работу')), findsOneWidget);
      expect(find.descendant(of: card, matching: find.text('Отправить файл')), findsOneWidget);
      expect(find.descendant(of: card, matching: find.text('Пульт')), findsOneWidget);
      expect(find.descendant(of: card, matching: find.textContaining('Пульт работает')), findsNothing);
      expect(find.descendant(of: card, matching: find.textContaining('Воспроизведение подтверждено')), findsNothing);
    } else {
      expect(card, findsNothing);
      expect(find.byKey(const ValueKey('tv-version-check')), findsOneWidget);
    }
    expect(calls.where((m) => ['tvKey', 'connectRemote', 'deploy', 'personalPlaybackOffer',
      'start', 'stop', 'offerDrop'].contains(m)), isEmpty);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
}
