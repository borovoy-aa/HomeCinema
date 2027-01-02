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
  int paused = 0;
  bool secondTv = false;
  bool initialSelection = true;
  bool playing = true;
  int scopeWrites = 0;
  Future<void> mount(WidgetTester t, String page, {ValueNotifier<int>? shell}) async {
    t.view.devicePixelRatio = 1;
    t.view.physicalSize = const Size(412, 915);
    addTearDown(t.view.resetPhysicalSize);
    addTearDown(t.view.resetDevicePixelRatio);
    final messenger = t.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native, (call) async {
      if (call.method == 'load') {
        return switch (call.arguments['key']) {
          'tvs' => jsonEncode([{'id':id,'name':'Living room','installed':true,'host':'192.0.2.1','port':5555}, if(secondTv) {'id':'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb','name':'Second TV','installed':true,'host':'192.0.2.2','port':5555}]),
          'deviceScope' => initialSelection ? jsonEncode({'id':id}) : '',
          'config' => jsonEncode({...defaults(),'managedParser':true}),
          'navigationRoute' => jsonEncode({'page':page}),
          _ => '',
        };
      }
      if (call.method == 'state') {
        return {'ready':true,'active':true,'onlineReady':true,'parserReady':true,
          'indexersEnabled':2,'indexersPaused':paused,'linked.$id':true,'seen.$id':0,
          'ack.$id':'1:ok',if (playing) 'personalPlayback':{'tvId':id,'status':'playing','title':'Fixture'}};
      }
      if (call.method == 'save' && call.arguments['key'] == 'deviceScope'  ) {
        scopeWrites++;
        if (!hold) return null;
        final gate = Completer<void>();
        held.add(gate);
        await gate.future;
      }
      return null;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(native,null));
    if(shell == null) {
      await t.pumpWidget(const HomeCinema());
    } else {
      await t.pumpWidget(ValueListenableBuilder<int>(valueListenable:shell,
        builder:(context,value,child)=>HomeCinema(key:ValueKey(value ~/ 10))));
    }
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
  final target = find.ancestor(of: find.text(label), matching: find.byWidgetPredicate(
    (w) => w is FilledButton || w is TextButton,
  ));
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

  testWidgets('a later distinct media intent wins even if scope writes complete out of order',(t) async {
    final f = ScopeFixture();
    await f.mount(t,'cinema');
    await tapEntry(t,'Поиск онлайн');
    await tapEntry(t,'Поиск торрентов');
    expect(f.held.length,2);
    f.held.last.complete();
    await t.pumpAndSettle();
    expect(find.byType(TorrentCinemaScreen),findsOneWidget);
    f.release();
    await t.pumpAndSettle();
    expect(find.byType(TorrentCinemaScreen),findsOneWidget);
    expect(find.byType(OnlineCinemaScreen,skipOffstage:false),findsNothing);
    await t.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('source pause while persisting prevents opening a stale torrent route',(t) async {
    final f = ScopeFixture();
    await f.mount(t,'cinema');
    await tapEntry(t,'Поиск торрентов');
    expect(f.held.length,1);
    f.paused = 2;
    await t.pump(const Duration(seconds:15));
    await t.pumpAndSettle();
    expect(find.text('Поиск торрентов приостановлен'),findsOneWidget);
    f.release();
    await t.pumpAndSettle();
    expect(find.byType(TorrentCinemaScreen,skipOffstage:false),findsNothing);
    await t.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('changing the target TV cancels pending playback instead of retargeting it',(t) async {
    final f = ScopeFixture()..secondTv=true;
    await f.mount(t,'home');
    await tapEntry(t,'Управление просмотром');
    expect(f.held.length,1);
    final picker=find.byKey(const ValueKey('home-tv-picker'));
    await t.ensureVisible(picker);
    await t.pumpAndSettle();
    await t.tap(picker);
    await t.pumpAndSettle();
    await t.tap(find.text('Second TV'));
    await t.pumpAndSettle();
    f.release();
    await t.pumpAndSettle();
    expect(find.byType(PersonalMediaScreen,skipOffstage:false),findsNothing);
    await t.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('files queue opened and closed during scope save cancels old media navigation',(t) async {
    final f = ScopeFixture();
    await f.mount(t,'files');
    await tapEntry(t,'Открыть медиатеку');
    expect(f.held.length,1);
    // Reveal an earlier item in the same list (not another Omni tab).
    await t.drag(find.byType(Scrollable).first,const Offset(0,800));
    await t.pumpAndSettle();
    await tapEntry(t,'Открыть очередь файлов');
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('page:files')),findsNothing);
    await t.binding.handlePopRoute();
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('page:files')),findsOneWidget);
    f.release();
    await t.pumpAndSettle();
    expect(find.byType(PersonalMediaScreen,skipOffstage:false),findsNothing);
    await t.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('ending a TV session while saving does not open active playback controls',(t) async {
    final f = ScopeFixture();
    await f.mount(t,'home');
    await tapEntry(t,'Управление просмотром');
    expect(f.held.length,1);
    f.playing = false;
    await t.pump(const Duration(seconds:15));
    await t.pumpAndSettle();
    expect(find.text('Управление просмотром'),findsNothing);
    f.release();
    await t.pumpAndSettle();
    expect(find.byType(PersonalMediaScreen,skipOffstage:false),findsNothing);
    await t.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('explicit TV choice persists only once; cancelling the picker opens nothing',(t) async {
    final f = ScopeFixture()..secondTv=true..initialSelection=false;
    await f.mount(t,'cinema');
    await tapEntry(t,'Поиск онлайн');
    await t.pumpAndSettle();
    expect(find.text('Выбрать телевизор'),findsWidgets);
    await t.binding.handlePopRoute();
    await t.pumpAndSettle();
    expect(f.held,isEmpty);
    expect(find.byType(OnlineCinemaScreen,skipOffstage:false),findsNothing);
    await tapEntry(t,'Поиск онлайн');
    await t.pumpAndSettle();
    await t.tap(find.text('Second TV'));
    await t.pumpAndSettle();
    expect(f.held.length,1);
    f.release();
    await t.pumpAndSettle();
    final screen=t.widget<OnlineCinemaScreen>(find.byType(OnlineCinemaScreen));
    expect(screen.tvId,'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb');
    expect(f.scopeWrites,1);
    await t.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('rebuilding an existing shell cannot revive a previous route intent',(t) async {
    final shell = ValueNotifier<int>(0);
    addTearDown(shell.dispose);
    final f = ScopeFixture();
    await f.mount(t,'home',shell:shell);
    final dashboard = t.state(find.byType(Dashboard));
    await tapEntry(t,'Найти фильм');
    expect(f.held.length,1);
    shell.value = 1;
    await t.pumpAndSettle();
    expect(t.state(find.byType(Dashboard)),same(dashboard));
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
