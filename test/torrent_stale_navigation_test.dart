import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/domain.dart';
import 'package:homecinema/main.dart';
import 'package:material_ui/material_ui.dart';

const _id = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';

bool _torrentEntryEnabled() =>
    find.ancestor(
      of: find.text('Поиск торрентов'),
      matching: find.byWidgetPredicate(
        (widget) => widget is FilledButton && widget.onPressed != null,
      ),
    ).evaluate().isNotEmpty;

void main() {
  testWidgets('all sources paused, state loss cannot re-enable torrent search; fresh recovery can', (t) async {
    t.view.physicalSize = const Size(412, 915);
    t.view.devicePixelRatio = 1;
    addTearDown(t.view.resetPhysicalSize);
    addTearDown(t.view.resetDevicePixelRatio);
    const paused = {
      'ready': true,
      'active': true,
      'onlineReady': true,
      'linked.$_id': true,
      'seen.$_id': 0,
      'ack.$_id': '1:ok',
      'parserReady': true,
      'indexersEnabled': 2,
      'indexersPaused': 2,
    };
    Map<String, Object>? snapshot = paused;
    var stateReads = 0;
    final messenger = t.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native, (call) async {
      if (call.method == 'load') {
        return switch (call.arguments['key']) {
          'tvs' => jsonEncode([{'id': _id, 'name': 'ТВ', 'installed': true, 'host': '192.168.1.8', 'port': 5555}]),
          'deviceScope' => jsonEncode({'id': _id}),
          'config' => jsonEncode({...defaults(), 'managedParser': true}),
          'navigationRoute' => jsonEncode({'page': 'cinema'}),
          _ => '',
        };
      }
      if (call.method == 'state') {
        stateReads++;
        return snapshot;
      }
      if (call.method == 'save' || call.method == 'saveNavigation') return true;
      return null;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(native, null));
    await t.pumpWidget(const HomeCinema());
    await t.pumpAndSettle();
    expect(find.text('Поиск торрентов приостановлен'), findsOneWidget);
    expect(_torrentEntryEnabled(), isFalse);
    final before = stateReads;
    snapshot = null;
    await t.pump(const Duration(seconds: 15));
    await t.pumpAndSettle();
    expect(stateReads, greaterThan(before));
    expect(find.text('Обновить состояние'), findsWidgets);
    final staleEnabled = _torrentEntryEnabled();

    snapshot = {...paused, 'indexersPaused': 0};
    await t.pump(const Duration(seconds: 15));
    await t.pumpAndSettle();
    expect(_torrentEntryEnabled(), isTrue, reason: 'Fresh recovery must restore the search action.');
    expect(t.takeException(), isNull);
    await t.pumpWidget(const SizedBox.shrink());
    expect(staleEnabled, isFalse, reason: 'Last known 2/2 paused, state unavailable: do not advertise search as enabled.');
  });
}
