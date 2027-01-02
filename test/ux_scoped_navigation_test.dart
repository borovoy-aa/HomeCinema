import 'dart:async';
import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/domain.dart';
import 'package:homecinema/main.dart';
import 'package:homecinema/ui/online_cinema.dart';
import 'package:homecinema/ui/personal_media.dart';
import 'package:homecinema/ui/torrent_cinema.dart';
import 'package:material_ui/material_ui.dart';

const id = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
const cases = [
  ('home', 'Найти фильм', OnlineCinemaScreen),
  ('cinema', 'Поиск торрентов', TorrentCinemaScreen),
  ('files', 'Открыть медиатеку', PersonalMediaScreen),
  ('home', 'Управление просмотром', PersonalMediaScreen),
];

class ScopeFixture {
  final held = <Completer<void>>[];
  bool hold = true;
  Future<void> mount(WidgetTester t, String page) async {
    t.view.devicePixelRatio = 1;
    t.view.physicalSize = const Size(412, 915);
    addTearDown(t.view.resetPhysicalSize);
    addTearDown(t.view.resetDevicePixelRatio);
    final messenger = t.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native, (call) async {
      if (call.method == 'load') {
        return switch (call.arguments['key']) {
          'tvs' => jsonEncode([{'id':id,'name':'Living room','installed':true,'host':'192.0.2.1','port':5555}]),
          'deviceScope' => jsonEncode({'id':id}),
          'config' => jsonEncode({...defaults(),'managedParser':true}),
          'navigationRoute' => jsonEncode({'page':page}),
          _ => '',
        };
      }
      if (call.method == 'state') {
        return {'ready':true,'active':true,'onlineReady':true,'parserReady':true,
          'indexersEnabled':2,'indexersPaused':0,'linked.$id':true,'seen.$id':0,
          'ack.$id':'1:ok','personalPlayback':{'tvId':id,'status':'playing','title':'Fixture'}};
      }
      if (call.method == 'save' && call.arguments['key'] == 'deviceScope' && hold) {
        final gate = Completer<void>();
        held.add(gate);
        await gate.future;
      }
      return null;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(native,null));
    await t.pumpWidget(const HomeCinema());
    await t.pumpAndSettle();
  }

  void release() {
    hold = false;
    for (final gate in held) {
      if (!gate.isCompleted) gate.complete();
    }
  }
}

Future<void> tapEntry(WidgetTester t, String label) async {
  final target = find.text(label).first;
  if (target.hitTestable().evaluate().isEmpty) {
    await t.scrollUntilVisible(target, 180, scrollable:find.byType(Scrollable).first);
    await t.ensureVisible(target);
    await t.pumpAndSettle();
  }
  expect(target.hitTestable(),findsOneWidget);
  await t.tap(target);
  await t.pump();
}

void main() {
  for (final (page, label, screen) in cases) {
    testWidgets('one route and one scope write for $label tapped twice 90 ms apart',(t) async {
      final f = ScopeFixture();
      await f.mount(t,page);
      await tapEntry(t,label);
      expect(f.held.length,1);
      await t.pump(const Duration(milliseconds:90));
      await tapEntry(t,label);
      f.release();
      await t.pumpAndSettle();
      final count = find.byType(screen,skipOffstage:false).evaluate().length;
      await t.binding.handlePopRoute();
      await t.pumpAndSettle();
      expect([count, f.held.length, find.byKey(ValueKey('page:$page')).hitTestable().evaluate().length],
          [1,1,1], reason:'Exactly one admitted intent, and one Back restores the source.');
      await t.pumpWidget(const SizedBox.shrink());
    });
    testWidgets('Settings supersedes pending $label',(t) async {
      final f = ScopeFixture();
      await f.mount(t,page);
      await tapEntry(t,label);
      expect(f.held.length,1);
      await t.tap(find.byKey(const ValueKey('omni:settings')));
      await t.pumpAndSettle();
      f.release();
      await t.pumpAndSettle();
      expect(find.byType(screen,skipOffstage:false),findsNothing);
      expect(find.byKey(const ValueKey('page:settings')),findsOneWidget);
      await t.pumpWidget(const SizedBox.shrink());
    });
  }
  testWidgets('leaving and returning to Home does not revive pending navigation',(t) async {
    final f = ScopeFixture();
    await f.mount(t,'home');
    await tapEntry(t,'Найти фильм');
    expect(f.held.length,1);
    for(final tab in ['settings','home']){
      await t.tap(find.byKey(ValueKey('omni:$tab')));
      await t.pumpAndSettle();
    }
    f.release();
    await t.pumpAndSettle();
    expect(find.byType(OnlineCinemaScreen,skipOffstage:false),findsNothing);
    await tapEntry(t,'Найти фильм');
    await t.pumpAndSettle();
    expect(find.byType(OnlineCinemaScreen),findsOneWidget);
    await t.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('background and resume cannot revive prior intent',(t) async {
    final f = ScopeFixture();
    await f.mount(t,'home');
    await tapEntry(t,'Найти фильм');
    expect(f.held.length,1);
    t.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    t.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await t.pump();
    f.release();
    await t.pumpAndSettle();
    expect(find.byType(OnlineCinemaScreen,skipOffstage:false),findsNothing);
    await t.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('disposal discards a pending intent without exceptions',(t) async {
    final f = ScopeFixture();
    await f.mount(t,'home');
    await tapEntry(t,'Найти фильм');
    expect(f.held.length,1);
    await t.pumpWidget(const SizedBox.shrink());
    f.release();
    await t.pumpAndSettle();
    expect(t.takeException(),isNull);
  });
}
