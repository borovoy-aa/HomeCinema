import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/domain.dart';
import 'package:homecinema/main.dart';
import 'package:homecinema/ui/network_routes.dart';
import 'package:homecinema/ui/source_batch.dart';
import 'package:homecinema/ui/torrent_cinema.dart';
import 'package:material_ui/material_ui.dart';

const tv = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
final pauseOne=List.filled(64,'a').join();
final pauseTwo=List.filled(64,'b').join();

void main() {
  void configure(WidgetTester t, {double width = 360, double height = 780}) {
    t.view.physicalSize = Size(width, height);
    t.view.devicePixelRatio = 1;
    t.platformDispatcher.textScaleFactorTestValue = 1.3;
    addTearDown(t.view.resetPhysicalSize);
    addTearDown(t.view.resetDevicePixelRatio);
    addTearDown(t.platformDispatcher.clearTextScaleFactorTestValue);
  }

  Future<void> tapVisible(WidgetTester t, Finder f) async {
    if (f.evaluate().isEmpty) {
      await t.scrollUntilVisible(f, 100, scrollable: find.byType(Scrollable).first);
    }
    await t.ensureVisible(f);
    await t.pumpAndSettle();
    expect(f.hitTestable(), findsOneWidget);
    await t.tap(f);
    await t.pumpAndSettle();
  }

  Map<String, dynamic> inventory({bool paused = true,String? pauseIdentity,String selection='source'}) => {
    'status': 'off',
    'sourcesEnabled': 3,
    'embeddedAvailable': true,
    'sources': [
      for (var i = 1; i <= 3; i++)
        {
          'id': i,
          'name': 'Источник $i',
          'eligible': true,
          'selection': '$selection-$i',
          'embeddedEligible': true,
          'embeddedSelection': 'route-$i',
          'pauseChecked': true,
          if (paused || i != 1) 'retryAfterSeconds': 185,
          if ((paused || i != 1)&&pauseIdentity!=null) 'pauseIdentity':pauseIdentity,
        },
    ],
  };
  Map<String, dynamic> readiness({bool paused = true}) => {
    'parser': {'status': 'ready'},
    'torrent': {'status': 'ready'},
    'online': {'status': 'ready'},
    'sourcesEnabled': 3,
    'sourcesPaused': paused ? 3 : 2,
  };

  testWidgets('Actual Cinema path opens the status of three paused sources, not a search', (t) async {
    configure(t, width: 320, height: 640);
    final calls = <MethodCall>[];
    var identity=pauseOne;
    final storage = {
      'config': jsonEncode({...defaults(), 'managedParser': true}),
      'tvs': jsonEncode([{'id': tv, 'name': 'TCL', 'host': '192.168.1.7', 'port': 5555, 'installed': true}]),
    };
    final messenger = t.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'load': return storage[call.arguments['key']] ?? '';
        case 'save': return true;
        case 'state': return {
          'ready': true, 'active': true, 'linked.$tv': true, 'seen.$tv': 0,
          'ack.$tv': '1:ok', 'parserReady': true, 'torrReady': true, 'onlineReady': true,
          'indexersEnabled': 3, 'indexersPaused': 3,
        };
        case 'networkRouteStamp': return 9;
        case 'networkReadiness': return readiness();
        case 'scopedProxyStatus': return inventory(pauseIdentity:identity);
        case 'scopedProxySearchCheck':
          final a = call.arguments as Map;
          expect(a['diagnosticOnly'], isTrue);
          expect(a['query'], isEmpty); // Older native implementations must refuse, not dispatch.
          expect(a['sourceId'], 1);
          expect(a['networkEpoch'], 9);
          expect(a['selection'], 'source-1');
          return {
            'status': 'backoff', 'sourceId': 1, 'mode': 'direct',
            'searchDispatched': false, 'retryAfterSeconds': 175,'pauseIdentity':pauseOne,
            'failureCategory': 'dns', 'failureEvidence': 'local_log',
            'failureAction': 'Проверьте настройки DNS текущей сети.',
          };
        default: return null;
      }
    });
    addTearDown(() => messenger.setMockMethodCallHandler(native, null));
    await t.pumpWidget(const HomeCinema());
    await t.pumpAndSettle();
    await tapVisible(t, find.byKey(const ValueKey('omni:cinema')));
    expect(find.text('Поиск торрентов приостановлен'), findsOneWidget);
    expect(find.text('На паузе: 3 из 3'), findsOneWidget);
    expect(find.widgetWithText(FilledButton,'Поиск торрентов'), findsNothing);
    await tapVisible(t, find.text('Состояние источников'));
    expect(find.text('Поиск временно приостановлен'), findsOneWidget);
    expect(find.text('Проверить поиск'), findsNothing);
    expect(calls.where((c) => c.method == 'scopedProxySearchCheck'), isEmpty);
    await tapVisible(t, find.text('Обновить состояние источника'));
    expect(calls.where((c) => c.method == 'scopedProxySearchCheck'), isEmpty);
    final diagnose=find.text('Уточнить причину паузы');
    await t.ensureVisible(diagnose);
    await t.pumpAndSettle();
    final list=find.byType(Scrollable).first;
    final state=t.state<ScrollableState>(list);
    // Reproduce a user who reads down to the action, not an already-visible header.
    state.position.jumpTo((state.position.pixels+t.getTopLeft(diagnose).dy-t.getTopLeft(list).dy-24).clamp(0.0,state.position.maxScrollExtent));
    await t.pumpAndSettle();
    expect(diagnose.hitTestable(),findsOneWidget);
    await t.tap(diagnose);
    await t.pumpAndSettle();
    final reason=t.getRect(find.text('Prowlarr сообщил об ошибке DNS.'));
    final viewport=t.getRect(list);
    expect(reason.top,greaterThanOrEqualTo(viewport.top));
    expect(reason.bottom,lessThanOrEqualTo(viewport.bottom));
    expect(calls.where((c) => c.method == 'scopedProxySearchCheck'), hasLength(1));
    expect(find.text('Prowlarr сообщил об ошибке DNS.'), findsOneWidget);
    expect(find.text('Проверьте настройки DNS текущей сети.'), findsOneWidget);
    expect(find.text('Запрос поиска не отправлялся.'), findsOneWidget);
    expect(find.text('Проверить поиск'), findsNothing);
    await tapVisible(t,find.text('Обновить состояние источника'));
    expect(find.text('Prowlarr сообщил об ошибке DNS.'), findsOneWidget);
    expect(calls.where((c)=>c.method=='scopedProxySearchCheck'),hasLength(1));
    identity=pauseTwo;
    await tapVisible(t,find.text('Обновить состояние источника'));
    expect(find.text('Prowlarr сообщил об ошибке DNS.'), findsNothing);
    expect(find.text('Уточнить причину паузы'), findsOneWidget);
    expect(find.text('Запрос поиска не отправлялся.'),findsNothing);
    expect(calls.where((c)=>c.method=='scopedProxySearchCheck'),hasLength(1));
    expect(calls.where((c) => ['autoSelectConnection','scopedProxyEmbeddedApply','byeDpiStart','torrentOwnerSearch'].contains(c.method)), isEmpty);
    expect(t.takeException(), isNull);
    await t.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('A pause expiring during read-only diagnosis never dispatches a new search', (t) async {
    configure(t);
    var paused = true;
    final calls = <MethodCall>[];
    final messenger = t.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'networkRouteStamp': return 2;
        case 'networkReadiness': return readiness(paused: paused);
        case 'scopedProxyStatus': return inventory(paused: paused);
        case 'scopedProxySearchCheck':
          if(call.arguments['diagnosticOnly']==true){
            expect(call.arguments['query'], '');
            paused = false;
            return {'status':'pause_cleared','sourceId':1,'mode':'direct','searchDispatched':false};
          }
          expect(call.arguments['scope'],'direct');expect(call.arguments['selection'],'source-1');
          return {'status':'ok','mode':'direct','sourceId':1,'count':2,'inlineCount':2,'searchDispatched':true};
        default: return null;
      }
    });
    addTearDown(() => messenger.setMockMethodCallHandler(native, null));
    await t.pumpWidget(const MaterialApp(home: NetworkRoutesScreen(native: native, cinemaEntry: true)));
    await t.pumpAndSettle();
    await tapVisible(t, find.text('Уточнить причину паузы'));
    expect(find.text('Пауза закончилась. Поиск не запускался.'), findsOneWidget);
    expect(find.text('Пауза закончилась'), findsOneWidget);
    expect(calls.where((c) => c.method == 'scopedProxySearchCheck'), hasLength(1));
    expect(calls.where((c) => c.method == 'autoSelectConnection'), isEmpty);
    expect(find.text('Подобрать подключение'),findsNothing);
    await tapVisible(t, find.text('Проверить поиск'));
    expect(calls.where((c) => c.method == 'scopedProxySearchCheck'), hasLength(1));
    await t.tap(find.text('Проверить').last);
    await t.pumpAndSettle();
    expect(calls.where((c) => c.method == 'autoSelectConnection'), isEmpty);
    expect(find.text('Результаты поиска получены'), findsOneWidget);
    expect(calls.where((c) => c.method == 'scopedProxySearchCheck'), hasLength(2));
    expect(t.takeException(), isNull);
    await t.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('Settings entry: exact DNS pause offers a separate DNS comparison after cooldown', (t) async {
    configure(t,width:320,height:640);
    var paused=true,selection='source';
    const epoch=9;
    final calls=<MethodCall>[];
    final messenger=t.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call);
      switch(call.method){
        case 'load':return call.arguments['key']=='config'?jsonEncode({...defaults(),'managedParser':true}):'';
        case 'save':return true;
        case 'state':return {'ready':true,'active':true,'parserReady':true,'indexersEnabled':3,'indexersPaused':paused?3:2};
        case 'networkRouteStamp':return epoch;
        case 'networkReadiness':return readiness(paused:paused);
        case 'scopedProxyStatus':return inventory(paused:paused,pauseIdentity:pauseOne,selection:selection);
        case 'scopedProxySearchCheck':
          expect(call.arguments['diagnosticOnly'],true);
          expect(call.arguments['query'],'');
          return {'status':'backoff','sourceId':1,'mode':'direct',
            'pauseIdentity':pauseOne,'retryAfterSeconds':170,
            'searchDispatched':false,'failureCategory':'dns','failureEvidence':'local_log'};
        case 'compareSourceDns':
          expect(call.arguments['confirmed'],true);
          expect(call.arguments['networkEpoch'],9);
          expect(call.arguments['selection'],'route-1');
          return {'valid':true,'summary':'Android и Linux: разные наблюдения','note':'Не проверка поиска.',
            'rows':[{'name':'Android · DNS источника','detail':'IPv4: 1'},{'name':'Linux · BusyBox DNS источника','detail':'Нет ответа'}]};
        default:return null;
      }
    });
    addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
    await t.pumpWidget(const HomeCinema());await t.pumpAndSettle();
    await tapVisible(t,find.byKey(const ValueKey('omni:settings')));
    await tapVisible(t,find.text('Сеть и доступ'));
    await tapVisible(t,find.text('Уточнить причину паузы'));
    expect(find.text('Prowlarr сообщил об ошибке DNS.'),findsOneWidget);
    await tapVisible(t,find.text('Обновить состояние источника'));
    expect(find.text('Prowlarr сообщил об ошибке DNS.'),findsOneWidget);
    paused=false;
    await tapVisible(t,find.text('Обновить состояние источника'));
    expect(find.text('Пауза закончилась'),findsOneWidget);
    // Changing a title does not turn the confirmed cooldown expiry into a blind query.
    final q=find.byKey(const ValueKey('scoped-query'));
    await t.ensureVisible(q);await t.enterText(q,'Authorized example');await t.pumpAndSettle();
    expect(find.text('Подобрать подключение'),findsNothing);
    await tapVisible(t,find.text('Сравнить DNS Android и Linux'));
    expect(calls.where((c)=>c.method=='compareSourceDns'),isEmpty);
    await t.tap(find.text('Сравнить').last);await t.pumpAndSettle();
    expect(find.text('Android и Linux: разные наблюдения'),findsOneWidget);
    expect(find.text('Не проверка поиска.'),findsOneWidget);
    await t.tap(find.text('Закрыть').last);await t.pumpAndSettle();
    expect(calls.where((c)=>c.method=='compareSourceDns'),hasLength(1));
    expect(calls.where((c)=>c.method=='autoSelectConnection'),isEmpty);
    expect(calls.where((c)=>c.method=='scopedProxySearchCheck'),hasLength(1));
    // Local refresh retains the correlated DNS reason.
    await t.tap(find.byTooltip('Обновить состояние'));await t.pumpAndSettle();
    expect(find.text('Сравнить DNS Android и Linux'),findsOneWidget);
    // Same numeric source, replaced selection: no stale diagnosis.
    selection='new';
    await t.tap(find.byTooltip('Обновить состояние'));await t.pumpAndSettle();
    expect(find.text('Сравнить DNS Android и Linux'),findsNothing);
    expect(find.text('Проверить поиск'),findsOneWidget);
    expect(calls.where((c)=>c.method=='scopedProxySearchCheck'),hasLength(1));
    expect(t.takeException(),isNull);
    await t.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('Legacy or missing pause identity cannot retain a reason after refresh', (t) async {
    configure(t);
    final messenger=t.binding.defaultBinaryMessenger;
    var calls=0;
    messenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'networkRouteStamp':return 3;
        case 'networkReadiness':return readiness();
        case 'scopedProxyStatus':return inventory();
        case 'scopedProxySearchCheck':
          expect(call.arguments['diagnosticOnly'],true);calls++;
          return {'status':'backoff','sourceId':1,'mode':'direct','retryAfterSeconds':180,
            'searchDispatched':false,'failureCategory':'dns','failureEvidence':'local_log'};
        default:return null;
      }
    });
    addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
    await t.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native,cinemaEntry:true)));
    await t.pumpAndSettle();
    await tapVisible(t,find.text('Уточнить причину паузы'));
    expect(find.text('Prowlarr сообщил об ошибке DNS.'),findsOneWidget);
    await tapVisible(t,find.text('Обновить состояние источника'));
    expect(find.text('Prowlarr сообщил об ошибке DNS.'),findsNothing);
    expect(find.text('Уточнить причину паузы'),findsOneWidget);
    expect(calls,1);
    expect(t.takeException(),isNull);
    await t.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('Cinema initial guided failure remains explicit; a network change invalidates it', (t) async {
    configure(t);
    final messenger=t.binding.defaultBinaryMessenger;
    var guided=0,searches=0,epoch=4;
    messenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'networkRouteStamp':return epoch;
        case 'networkReadiness':return readiness(paused:false);
        case 'scopedProxyStatus':return inventory(paused:false);
        case 'scopedProxySearchCheck':searches++;return {'status':'transport_error','sourceId':1,'mode':'direct','searchDispatched':true,'failureEvidence':'local_log','failureCategory':'connect'};
        case 'autoSelectConnection':
          guided++;
          expect(call.arguments['connectionOnly'],true);
          return {...inventory(paused:false),'connectionOnly':true,'connectionState':'TCP','preflightSourceId':1,'searchDispatched':false};
        default:return null;
      }
    });
    addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
    await t.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native,cinemaEntry:true)));
    await t.pumpAndSettle();
    await tapVisible(t,find.text('Проверить поиск'));
    await t.tap(find.text('Проверить').last);await t.pumpAndSettle();
    expect(guided,0);expect(searches,1);
    await tapVisible(t,find.text('Подобрать подключение'));
    await t.tap(find.text('Проверить подключение').last);await t.pumpAndSettle();
    expect(find.text('Новый поиск не отправлен.'),findsOneWidget);
    expect(find.text('Повторить проверку подключения'),findsOneWidget);
    expect(find.text('Проверить поиск'),findsNothing);
    epoch++;
    await t.tap(find.byTooltip('Обновить состояние'));await t.pumpAndSettle();
    expect(find.text('Новый поиск не отправлен.'),findsNothing);
    expect(find.text('Проверить поиск'),findsOneWidget);
    expect(guided,1);expect(searches,1);
    expect(t.takeException(),isNull);
    await t.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('Comparison reports skipped sources instead of falsely reporting successful queries', (t) async {
    configure(t, height: 1550);
    final messenger = t.binding.defaultBinaryMessenger;
    final checks=<MethodCall>[];
    messenger.setMockMethodCallHandler(native, (call) async {
      if(call.method=='networkRouteStamp')return 2;
      if(call.method=='scopedProxySearchCheck'){
        checks.add(call);
        return {'status':'backoff','sourceId':call.arguments['sourceId'],'mode':'direct',
          'searchDispatched':false,'retryAfterSeconds':160};
      }
      return null;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(native, null));
    final targets = List.generate(3, (i) => <String,dynamic>{'id':i+1,'name':'Источник ${i+1}','scope':'direct','selection':'source-${i+1}','retryAfterSeconds':182});
    await t.pumpWidget(MaterialApp(home: SourceBatchScreen(native: native, targets: targets)));
    await t.pumpAndSettle();
    await t.enterText(find.byType(TextField), 'Big Buck Bunny');
    await t.pumpAndSettle();
    await tapVisible(t, find.text('Проверить выбранные'));
    expect(checks, isEmpty);
    await t.tap(find.text('Проверить'));await t.pumpAndSettle();
    expect(checks, hasLength(3));
    expect(find.textContaining('Ни один запрос поиска не отправлен.'), findsOneWidget);
    expect(find.textContaining('Пропущен: поиск не отправлен'), findsNWidgets(3));
    expect(find.textContaining('Найдено:'), findsNothing);
    expect(t.takeException(), isNull);
    await t.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('Installed linked TCL shows version check directly and requires explicit update', (t) async {
    configure(t, width: 360, height: 760);
    final calls=<MethodCall>[];
    final messenger = t.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native, (call) async {
      calls.add(call);
      switch(call.method){
        case 'load':
          return call.arguments['key']=='tvs'?jsonEncode([{'id':tv,'name':'TCL','host':'192.168.1.7','port':5555,'installed':true}]):'';
        case 'save': return true;
        case 'state': return {'ready':true,'active':true,'linked.$tv':true,'seen.$tv':0,'ack.$tv':'1:ok'};
        case 'checkTvClient': return {'status':'outdated','current':30,'target':31,'result':'checked'};
      }
      return null;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(native, null));
    await t.pumpWidget(const HomeCinema());await t.pumpAndSettle();
    await tapVisible(t, find.byKey(const ValueKey('omni:television')));
    if (const bool.fromEnvironment('NODE01_TV_TOOLKIT')) {
      // D1 intentionally has a read-only landing card. The actual legacy
      // management route is explicit, not a shortcut around TV selection.
      final card = find.byKey(const ValueKey('tv-toolkit-card'));
      expect(card, findsOneWidget);
      expect(find.byKey(const ValueKey('tv-version-check')), findsNothing);
      await tapVisible(t, find.descendant(of: card, matching: find.text('Подробнее')));
      await tapVisible(t, find.descendant(of: card, matching: find.text('Подключение')));
      expect(card, findsNothing);
    }
    // D0 stays direct; neither variant expands "Связь и диагностика" or installs on entry.
    await tapVisible(t, find.byKey(const ValueKey('tv-version-check')));
    expect(find.text('Клиент: сборка 30 · доступна 31'), findsOneWidget);
    expect(calls.where((c)=>c.method=='deploy'),isEmpty);
    await tapVisible(t, find.text('Обновить Lampa'));
    expect(find.text('Обновить · TCL'),findsOneWidget);
    await t.tap(find.text('Отмена').last);await t.pumpAndSettle();
    expect(calls.where((c)=>c.method=='checkTvClient'),hasLength(1));
    expect(calls.where((c)=>c.method=='deploy'),isEmpty);
    expect(t.takeException(),isNull);
    await t.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('Actual torrent search error has an explicit recovery entry', (t) async {
    configure(t);
    var opened=0;
    final messenger=t.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      if(call.method=='torrentOwnerSearch')return {'status':'source_backoff','items':[]};
      return null;
    });
    addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
    await t.pumpWidget(MaterialApp(home:TorrentCinemaScreen(native:native,tvId:tv,tvName:'TCL',onSearchStatus:()=>opened++)));
    await t.enterText(find.byType(TextField),'Big Buck Bunny');await t.pumpAndSettle();
    await tapVisible(t,find.text('Найти'));
    expect(find.textContaining('Поиск приостановлен Prowlarr'),findsOneWidget);
    await tapVisible(t,find.text('Состояние источников'));
    expect(opened,1);
    expect(t.takeException(),isNull);
    await t.pumpWidget(const SizedBox.shrink());
  });
}
