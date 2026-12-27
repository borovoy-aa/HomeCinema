import 'dart:async';

import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/main.dart';
import 'package:homecinema/ui/source_batch.dart';
import 'package:homecinema/ui/source_connections.dart';
import 'package:material_ui/material_ui.dart';

const targets = [
  {'id': 1, 'name': 'Первый', 'scope': 'direct', 'selection': 'first'},
  {'id': 2, 'name': 'Второй', 'scope': 'direct', 'selection': 'second'},
];

void main() {
  late List<int> calls;
  late String status;
  String? failureEvidence;
  Completer<void>? waiting;
  setUp(() {
    calls = [];
    status = 'ok';
    failureEvidence = null;
    waiting = null;
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native, (call) async {
      if (call.method == 'networkRouteStamp') return 1;
      if (call.method == 'scopedProxyInventory') {
        return {
          'status': 'ready',
          'routes': [],
          'sources': [
            for (int i = 1; i <= 24; i++) {'id': i + 2, 'eligible': false},
            for (final t in targets) {...t, 'eligible': true},
          ],
        };
      }
      if (call.method != 'scopedProxySearchCheck') return null;
      final id = call.arguments['sourceId'] as int;
      calls.add(id);
      if (waiting != null) await waiting!.future;
      return {
        'sourceId': id,
        'mode': 'direct',
        'status': id == 1 ? status : 'ok',
        if (id == 1 && failureEvidence != null) 'failureEvidence': failureEvidence,
        'count': 3,
        'inlineCount': 2,
      };
    });
    addTearDown(() => messenger.setMockMethodCallHandler(native, null));
  });
  Future<void> start(WidgetTester t, {bool small = false}) async {
    t.view.physicalSize = Size(small ? 320 : 380, small ? 640 : 1100);
    t.view.devicePixelRatio = 1;
    addTearDown(t.view.resetPhysicalSize);
    addTearDown(t.view.resetDevicePixelRatio);
    await t.pumpWidget(
      MaterialApp(
        builder: (context, child) => MediaQuery(
          data: MediaQuery.of(context)
              .copyWith(textScaler: TextScaler.linear(small ? 1.3 : 1)),
          child: child!,
        ),
        home: const SourceBatchScreen(native: native, targets: targets),
      ),
    );
    await t.enterText(find.byType(TextField), 'Authorized example');
    await t.pumpAndSettle();
    final button = find.text('Проверить выбранные');
    await t.ensureVisible(button);
    await t.tap(button);
    await t.pumpAndSettle();
    expect(calls, isEmpty);
  }

  Future<void> approve(WidgetTester t) async {
    await t.tap(find.text('Проверить'));
    await t.pump();
    await t.pump(const Duration(milliseconds: 500));
  }

  Future<void> interrupt(WidgetTester t) async {
    t.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    await t.pump();
    t.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await t.pump();
  }

  testWidgets(
    'Background invalidates an open confirmation, including on small screens',
    (t) async {
      await start(t, small: true);
      await interrupt(t);
      if (find.text('Проверить').evaluate().isNotEmpty) await approve(t);
      await t.pumpAndSettle();
      expect(calls, isEmpty);
      expect(t.takeException(), isNull);
    },
  );
  testWidgets('A late first response cannot restart a backgrounded batch', (
    t,
  ) async {
    waiting = Completer<void>();
    await start(t);
    await approve(t);
    expect(calls, [1]);
    await interrupt(t);
    waiting!.complete();
    await t.pumpAndSettle();
    expect(calls, [1]);
    expect(find.textContaining('Найдено:'), findsNothing);
  });
  for (final failure in [
    'source_missing',
    'source_disabled',
    'no_sources',
    'stale',
    'unexpected',
  ]) {
    testWidgets('Stop when the target is no longer confirmed ($failure)', (
      t,
    ) async {
      status = failure;
      await start(t);
      await approve(t);
      await t.pumpAndSettle();
      expect(calls, [1]);
    });
  }
  testWidgets('A timeout does not block the other selected source', (t) async {
    status = 'timeout';
    await start(t);
    await approve(t);
    await t.pumpAndSettle();
    expect(calls, [1, 2]);
    expect(find.textContaining('Нет ответа'), findsOneWidget);
    expect(find.textContaining('Найдено:'), findsOneWidget);
    await t.pumpWidget(const SizedBox.shrink());
  });

  for (final failure in ['timeout', 'transport_error', 'local_auth', 'local_rate_limit', 'local_service_unavailable']) {
    testWidgets('Stop when the local API fails ($failure)', (t) async {
      status = failure;
      failureEvidence = 'local_api';
      await start(t);
      await approve(t);
      await t.pumpAndSettle();
      expect(calls, [1]);
      expect(find.textContaining('Остальные источники не проверялись'), findsOneWidget);
      expect(find.textContaining('Найдено:'), findsNothing);
      await t.pumpWidget(const SizedBox.shrink());
    });
  }

  testWidgets('Old counts expire once, without an automatic retry', (t) async {
    await start(t);
    await approve(t);
    await t.pumpAndSettle();
    expect(find.textContaining('Найдено:'), findsNWidgets(2));
    await t.pump(const Duration(minutes: 2, seconds: 1));
    expect(find.textContaining('Найдено:'), findsNothing);
    expect(calls, [1, 2]);
  });
  testWidgets('Ineligible rows do not hide eligible comparison choices', (
    t,
  ) async {
    await t.pumpWidget(
      const MaterialApp(home: SourceConnectionsScreen(native: native)),
    );
    await t.pumpAndSettle();
    expect(find.text('Проверить несколько источников'), findsOneWidget);
    expect(calls, isEmpty);
  });
}
