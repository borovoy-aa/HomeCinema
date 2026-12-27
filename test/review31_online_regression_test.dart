import 'dart:async';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:homecinema/ui/online_cinema.dart';

void main() {
  testWidgets('Review31: second search cancels independently of finished playback', (tester) async {
    const native = MethodChannel('online-fixture');
    int c = 0;
    final wait = Completer<Map>();
    final calls = <MethodCall>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(native, (
      call,
    ) async {
      calls.add(call);
      switch (call.method) {
        case 'onlineOwnerSearch':
          if (++c > 1) return await wait.future;
          return {
            'status': 'partial',
            'searchId': 'search',
            'sources': [
              {'source': 'V', 'status': 'results', 'count': 1},
              {'source': 'R', 'status': 'timeout'},
            ],
            'items': [
              {
                'id': 'result',
                'title': 'Synthetic result',
                'source': 'V',
                'qualities': ['1080p'],
                'subtitles': true,
              },
            ],
          };
        case 'onlineOwnerPrepare':
          return {
            'status': 'ready',
            'commandId': 'command',
            'resultId': 'opaque',
            'title': 'Synthetic result',
            'source': 'V',
            'qualities': [1080],
            'active': {},
          };
        case 'onlinePlaybackOffer':
          return {'status': 'ended'};
        case 'personalPlaybackStatus':
          return {'status': 'ended'};
        default:
          return true;
      }
    });
    await tester.pumpWidget(
      const MaterialApp(
        home: OnlineCinemaScreen(
          native: native,
          tvId: 'tv',
          tvName: 'Fixture TV',
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(calls, isEmpty);
    await tester.enterText(find.byType(TextField).at(0), 'Title');
    await tester.enterText(find.byType(TextField).at(1), '2020');
    await tester.pumpAndSettle();
    expect(calls, isEmpty);
    await tester.tap(find.text('Найти онлайн'));
    await tester.pumpAndSettle();
    expect(calls.single.method, 'onlineOwnerSearch');
    final result = find.widgetWithText(ListTile, 'Synthetic result');
    await tester.ensureVisible(result);
    await tester.tap(result);
    await tester.pumpAndSettle();
    expect(find.text('Подготовить видео?'), findsOneWidget);
    expect(calls.length, 1);
    await tester.tap(find.text('Подготовить'));
    await tester.pumpAndSettle();
    expect(calls.last.method, 'onlineOwnerPrepare');
    expect(find.text('Смотреть на Fixture TV?'), findsOneWidget);
    expect(calls.where((x) => x.method == 'onlinePlaybackOffer'), isEmpty);
    await tester.tap(find.byType(DropdownButton<int>));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Качество: 1080p').last);
    await tester.pumpAndSettle();
    await tester.tap(find.text('Смотреть'));
    await tester.pumpAndSettle();
    expect(calls.last.method, 'onlinePlaybackOffer');
    expect(calls.last.arguments['quality'], 1080);
    expect(calls.last.arguments['id'], 'tv');
    expect(calls.last.arguments['confirmed'], true);

    await tester.ensureVisible(find.text('Найти онлайн'));
    await tester.tap(find.text('Найти онлайн'));
    await tester.pump();
    expect(c, 2);
    calls.clear();
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    await tester.pump();
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
    await tester.pump();
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    await tester.pump();
    wait.complete({'status': 'ready', 'items': []});
    await tester.pump();
    await tester.pump();
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
    await tester.pump();
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    await tester.pump();
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pumpAndSettle();
    expect(calls.where((e)=>e.method=='onlineOwnerCancel'),hasLength(1));
    expect(calls.where((e)=>e.method=='onlineOwnerSearch'||e.method=='onlinePlaybackOffer'),isEmpty);
    expect(calls.where((e)=>e.method=='personalPlaybackStatus'),hasLength(1));
    expect(find.text('Проверяем онлайн-источники…'),findsNothing);
    expect(find.text('Поиск остановлен. Повторите при необходимости.'),findsOneWidget);
    expect(find.byType(LinearProgressIndicator),findsNothing);
    await tester.pumpWidget(const SizedBox());
    await tester.pumpAndSettle();
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
      native,
      null,
    );
  });
  testWidgets('Review31: bounded status polling does not leave loading', (
    tester,
  ) async {
    const native = MethodChannel('online-fixture');
    int n = 0;
    final calls = <MethodCall>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(native, (
      call,
    ) async {
      calls.add(call);
      switch (call.method) {
        case 'onlineOwnerSearch':
          return {
            'status': 'partial',
            'searchId': 'search',
            'sources': [
              {'source': 'V', 'status': 'results', 'count': 1},
              {'source': 'R', 'status': 'timeout'},
            ],
            'items': [
              {
                'id': 'result',
                'title': 'Synthetic result',
                'source': 'V',
                'qualities': ['1080p'],
                'subtitles': true,
              },
            ],
          };
        case 'onlineOwnerPrepare':
          return {
            'status': 'ready',
            'commandId': 'command',
            'resultId': 'opaque',
            'title': 'Synthetic result',
            'source': 'V',
            'qualities': [1080],
            'active': {},
          };
        case 'onlinePlaybackOffer':
          return {'status': 'offered'};
        case 'personalPlaybackStatus':
          return {
            'status': ++n < 15
                ? 'accepted'
                : n < 53
                ? 'loading'
                : 'playing',
          };
        default:
          return true;
      }
    });
    await tester.pumpWidget(
      const MaterialApp(
        home: OnlineCinemaScreen(
          native: native,
          tvId: 'tv',
          tvName: 'Fixture TV',
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(calls, isEmpty);
    await tester.enterText(find.byType(TextField).at(0), 'Title');
    await tester.enterText(find.byType(TextField).at(1), '2020');
    await tester.pumpAndSettle();
    expect(calls, isEmpty);
    await tester.tap(find.text('Найти онлайн'));
    await tester.pumpAndSettle();
    expect(calls.single.method, 'onlineOwnerSearch');
    final result = find.widgetWithText(ListTile, 'Synthetic result');
    await tester.ensureVisible(result);
    await tester.tap(result);
    await tester.pumpAndSettle();
    expect(find.text('Подготовить видео?'), findsOneWidget);
    expect(calls.length, 1);
    await tester.tap(find.text('Подготовить'));
    await tester.pumpAndSettle();
    expect(calls.last.method, 'onlineOwnerPrepare');
    expect(find.text('Смотреть на Fixture TV?'), findsOneWidget);
    expect(calls.where((x) => x.method == 'onlinePlaybackOffer'), isEmpty);
    await tester.tap(find.byType(DropdownButton<int>));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Качество: 1080p').last);
    await tester.pumpAndSettle();
    await tester.tap(find.text('Смотреть'));
    await tester.pumpAndSettle();
    expect(calls.last.method, 'onlinePlaybackOffer');
    expect(calls.last.arguments['quality'], 1080);
    expect(calls.last.arguments['id'], 'tv');
    expect(calls.last.arguments['confirmed'], true);

    for (int i = 0; i < 60; i++) {
      await tester.pump(const Duration(seconds: 2));
      await tester.pump();
    }
    await tester.ensureVisible(find.text('Просмотр на Fixture TV'));
    await tester.pumpAndSettle();
    expect(n,lessThanOrEqualTo(46));
    expect(find.text('Видео загружается.'),findsNothing);
    expect(find.text('ТВ не подтвердил запуск. Проверьте состояние.'),findsOneWidget);
    expect(calls.where((e)=>e.method=='onlinePlaybackOffer'),hasLength(1));
    final old=n;
    await tester.pump(const Duration(seconds:20));await tester.pump();
    expect(n,old);
    await tester.pumpWidget(const SizedBox());
    await tester.pumpAndSettle();
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
      native,
      null,
    );
  });
  testWidgets('Unavailable online sources differ from empty successful sources',(tester)async{
    const native=MethodChannel('online-reasons');
    var query=0;
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(native,(call)async{
      if(call.method!='onlineOwnerSearch')return true;
      query++;
      return {'status':query==1?'unavailable':'ready','items':[],
        'sources':[{'source':'VK','status':query==1?'unavailable':'empty','count':0},
          {'source':'Rutube','status':query==1?'timeout':'empty','count':0}]};
    });
    await tester.pumpWidget(const MaterialApp(home:OnlineCinemaScreen(native:native,tvId:'tv',tvName:'TV')));
    await tester.enterText(find.byType(TextField).at(0),'Synthetic');
    await tester.enterText(find.byType(TextField).at(1),'2020');
    await tester.tap(find.text('Найти онлайн'));await tester.pumpAndSettle();
    expect(find.textContaining('Источник не ответил'),findsWidgets);
    expect(find.textContaining('Не ответил вовремя'),findsOneWidget);
    await tester.tap(find.text('Найти онлайн'));await tester.pumpAndSettle();
    expect(find.textContaining('Нет результатов'),findsNWidgets(2));
    expect(find.textContaining('Источник не ответил'),findsNothing);
    await tester.pumpWidget(const SizedBox());
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(native,null);
  });

}
