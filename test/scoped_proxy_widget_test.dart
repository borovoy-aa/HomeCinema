import 'dart:io';
import 'dart:ui' as ui;
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/main.dart';
import 'package:homecinema/ui/network_routes.dart';
import 'package:homecinema/ui/scoped_proxy.dart';
import 'package:homecinema/ui/source_connections.dart';
import 'package:homecinema/ui/source_batch.dart';
import 'package:material_ui/material_ui.dart';

Future<void> visible(WidgetTester tester,Finder target) async {
  if(target.evaluate().isEmpty){
    await tester.scrollUntilVisible(target,180,scrollable:find.byType(Scrollable).first);
  }
  await tester.ensureVisible(target);await tester.pumpAndSettle();
  expect(target.hitTestable(),findsOneWidget);
}
Future<void> tap(WidgetTester t,Finder f)async{await visible(t,f);await t.tap(f);await t.pumpAndSettle();}
Map<String,dynamic> ready()=>{'hub':{'status':'ready','detail':'Сервер отвечает'},
  'guest':{'status':'ready','detail':'Среда готова'},
  'parser':{'status':'ready','detail':'Prowlarr отвечает'},
  'torrent':{'status':'ready','detail':'TorrServer отвечает'},'sourcesEnabled':1};
Map<String,dynamic> off()=>{'status':'off','message':'Профиль не назначен','canRevert':false,'embeddedAvailable':true,
  'sources':[
    {'id':1,'name':'Тестовый источник','eligible':true,'selection':'fixture-token',
      'embeddedEligible':true,'embeddedSelection':'embedded-token'},
    {'id':2,'name':'Другой источник','eligible':false},
  ]};
Map<String,dynamic> active(int profile)=>{'status':'active','message':'Назначение подтверждено','canRevert':true,
  'sourceName':'Тестовый источник','port':1080,'sourceId':1,'mode':'embedded','profile':profile,
  'searchSelection':'active-token'};

void setupSize(WidgetTester t,[double height=900]){
  t.view.physicalSize=Size(360,height);t.view.devicePixelRatio=1;
  addTearDown(t.view.resetPhysicalSize);addTearDown(t.view.resetDevicePixelRatio);
}
void main(){

  testWidgets('Local pause state is not a successful search', (tester) async {
    setupSize(tester,1000);
    final calls=<MethodCall>[];
    final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call);
      if(call.method=='networkReadiness')return {...ready(),'sourcesPaused':1};
      if(call.method=='networkRouteStamp')return 1;
      if(call.method=='scopedProxyStatus')return {...off(),'sourcesEnabled':1};
      return null;
    });
    addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));
    await tester.pumpAndSettle();
    expect(find.text('Включено: 1 · на паузе: 1 (локальное состояние)'),findsOneWidget);
    expect(calls.where((call)=>call.method=='scopedProxySearchCheck'||call.method=='autoSelectConnection'),isEmpty);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  for(final change in [false,true]){
    testWidgets('Bounded exact mixed connection batch, network change=$change',(tester)async{
      setupSize(tester,1000);
      final messenger=tester.binding.defaultBinaryMessenger;
      final calls=<MethodCall>[];
      var epoch=1, searches=0;
      messenger.setMockMethodCallHandler(native,(call)async{
        calls.add(call);
        if(call.method=='networkRouteStamp')return epoch;
        if(call.method=='scopedProxySearchCheck'){
          searches++;
          final a=call.arguments as Map;
          expect(a['sourceSpecific'],true);expect(a['networkEpoch'],1);
          expect(a['confirmed'],true);expect(a['query'],'Authorized example');
          expect(a['sourceId'],searches);
          expect(a['scope'],searches==1?'embedded':'direct');
          expect(a['selection'],searches==1?'assigned-token':'direct-token');
          if(change)epoch=2;
          return {'sourceId':a['sourceId'],'mode':a['scope'],'status':'ok','count':2,'inlineCount':1};
        }
        return null;
      });
      addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
      await tester.pumpWidget(const MaterialApp(home:SourceBatchScreen(native:native,targets:[
        {'id':1,'name':'Первый','scope':'embedded','selection':'assigned-token'},
        {'id':2,'name':'Второй','scope':'direct','selection':'direct-token'},
      ])));
      await tester.pumpAndSettle();
      expect(searches,0);
      await tester.enterText(find.byType(TextField),'Authorized example');
      await tester.pumpAndSettle();
      await tap(tester,find.text('Проверить выбранные'));
      expect(searches,0);
      expect(find.textContaining('• Первый · встроенный прокси\n• Второй · напрямую'),findsOneWidget);
      await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
      expect(searches,change?1:2);
      expect(find.text('Найдено: 2 · готовых ссылок: 1'),change?findsNothing:findsNWidgets(2));
      if(change)expect(find.text('Сеть изменилась. Нужна новая проверка.'),findsOneWidget);
      expect(calls.where((c)=>c.method=='autoSelectConnection'||c.method=='scopedProxyEmbeddedApply'),isEmpty);
      expect(tester.takeException(),isNull);await tester.pumpWidget(const SizedBox.shrink());
    });
  }

  testWidgets('Independent source picker uses exact source and undo token, no automatic search', (tester) async {
    setupSize(tester,1200);
    final messenger=tester.binding.defaultBinaryMessenger;
    final calls=<MethodCall>[];
    bool removed=false;
    final sourceA={...active(1),'sourceName':'Источник A','revertSelection':'undo-a'};
    final sourceB={...active(3),'sourceId':2,'sourceName':'Источник B','searchSelection':'search-b','revertSelection':'undo-b'};
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call);
      switch(call.method){
        case 'networkRouteStamp':return 1;
        case 'networkReadiness':return ready();
        case 'scopedProxyInventory':return {'status':'ready','globalProxyState':'enabled','routes':[sourceA,if(!removed)sourceB],
          'sources':[{'id':3,'name':'Источник C','eligible':true,'selection':'direct-c'}]};
        case 'scopedProxyStatus':
          expect(call.arguments['sourceSpecific'],true);
          if(call.arguments['sourceId']==3)return {...off(),'capacityAvailable':true,'sources':[
            {'id':3,'name':'Источник C','eligible':true,'selection':'direct-c',
              'embeddedEligible':true,'embeddedSelection':'embedded-c'},
            {'id':1,'name':'Источник A','eligible':true,'selection':'direct-a'}
          ]};
          expect(call.arguments['sourceId'],2);
          return removed?{...off(),'sources':[{'id':2,'name':'Источник B','eligible':true,'selection':'direct-b'}]}:sourceB;
        case 'scopedProxyExactRevert':
          expect(call.arguments['sourceId'],2);expect(call.arguments['selection'],'undo-b');
          expect(call.arguments['confirmed'],true);
          removed=true;return off();
        case 'scopedProxySearchCheck':
          expect(call.arguments['sourceId'],3);expect(call.arguments['sourceSpecific'],true);
          expect(call.arguments['selection'],'direct-c');expect(call.arguments['scope'],'direct');
          expect(call.arguments['confirmed'],true);
          return {'status':'ok','mode':'direct','sourceId':3,'count':3,'inlineCount':2,'searchDispatched':true};
        default:return null;
      }
    });
    await tester.pumpWidget(const MaterialApp(home:SourceConnectionsScreen(native:native)));
    await tester.pumpAndSettle();
    expect(find.text('Профили NODE01: 2 (до 3 одновременно)'),findsOneWidget);
    expect(find.text('Общий прокси Prowlarr включён. Фактический маршрут запроса не подтверждён.'),findsOneWidget);
    expect(calls.where((c)=>c.method=='scopedProxySearchCheck'),isEmpty);
    await tap(tester,find.text('Источник B'));
    await tap(tester,find.text('Вернуть обычное подключение'));
    expect(removed,false);
    await tester.tap(find.text('Вернуть').last);await tester.pumpAndSettle();
    expect(removed,true);
    expect(calls.where((c)=>c.method=='scopedProxyExactRevert').length,1);
    expect(calls.where((c)=>c.method=='scopedProxySearchCheck'),isEmpty);
    await tester.pageBack();await tester.pumpAndSettle();
    expect(find.text('Профили NODE01: 1 (до 3 одновременно)'),findsOneWidget);
    expect(find.text('Источник A'),findsOneWidget);
    expect(find.text('Источник B'),findsNothing);
    await tap(tester,find.text('Источник C'));
    expect(calls.where((c)=>c.method=='autoSelectConnection'),isEmpty);
    await tap(tester,find.text('Проверить поиск'));
    expect(calls.where((c)=>c.method=='autoSelectConnection'),isEmpty);
    await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
    expect(calls.where((c)=>c.method=='autoSelectConnection'),isEmpty);
    expect(calls.where((c)=>c.method=='scopedProxySearchCheck').length,1);
    expect(calls.where((c)=>c.method=='scopedProxyExactRevert').length,1);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('Explicit multi-source check is bounded, sequential, read-only and invalidates changed network', (tester)async{
    setupSize(tester,1200);
    final messenger=tester.binding.defaultBinaryMessenger;
    int epoch=1;
    bool changeAfterFirst=false;
    final searches=<Map<String,dynamic>>[];
    final mutations=<String>[];
    final fixture={...off(),'sourcesEnabled':4,'sources':[
      for(int n=1;n<=4;n++){'id':n,'name':'Источник №$n','eligible':true,'selection':'token-$n'}
    ]};
    messenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'networkRouteStamp':return epoch;
        case 'networkReadiness':return ready();
        case 'scopedProxyStatus':return fixture;
        case 'scopedProxySearchCheck':
          final args=Map<String,dynamic>.from(call.arguments as Map);
          searches.add(args);
          if(changeAfterFirst){epoch++;}
          return args['sourceId']==1?
            {'status':'ok','mode':'direct','sourceId':1,'count':7,'inlineCount':4}:
            {'status':'empty','mode':'direct','sourceId':args['sourceId'],'count':0};
        case 'routeMemoryState':
          expect((call.arguments as Map)['confirmed'],isNull);return {'enabled':false,'permission':false,'current':false};
        default:mutations.add(call.method);return null;
      }
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native,cinemaEntry:true)));
    await tester.pumpAndSettle();
    expect(searches,isEmpty);
    await tap(tester,find.text('Проверить несколько источников'));
    for(var n=1;n<=3;n++)await tap(tester,find.widgetWithText(CheckboxListTile,'Источник №$n'));
    final fourth=find.widgetWithText(CheckboxListTile,'Источник №4');
    await visible(tester,fourth);
    expect(tester.widget<CheckboxListTile>(fourth).onChanged,isNull);
    await tap(tester,find.text('Проверить выбранные источники'));
    expect(searches,isEmpty);
    await tester.tap(find.text('Проверить выбранные'));await tester.pumpAndSettle();
    expect(searches.map((r)=>r['sourceId']).toList(),[1,2,3]);
    expect(searches.every((r)=>r['networkEpoch']==1&&r['scope']=='direct'&&r['confirmed']==true&&
      r['query']=='Big Buck Bunny'&&r['selection']=='token-${r['sourceId']}'),isTrue);
    await visible(tester,find.text('Найдено: 7 · готовых ссылок: 4'));
    expect(find.text('Нет результатов; доступность не подтверждена'),findsWidgets);
    changeAfterFirst=true;
    await tap(tester,find.text('Проверить выбранные источники'));
    await tester.tap(find.text('Проверить выбранные'));await tester.pumpAndSettle();
    expect(searches.length,4); // Changed epoch after first dispatch stops remaining two.
    expect(find.text('Найдено: 7 · готовых ссылок: 4'),findsNothing);
    expect(find.text('Сеть изменилась. Нужна новая проверка.'),findsOneWidget);
    expect(mutations,isEmpty);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('An interrupted ordinary comparison never sends the next request', (tester) async {
    setupSize(tester,1200);
    final messenger=tester.binding.defaultBinaryMessenger;
    final searches=<int>[];
    messenger.setMockMethodCallHandler(native,(call) async {
      switch(call.method){
        case 'networkRouteStamp':return 1;
        case 'networkReadiness':return ready();
        case 'scopedProxyStatus':return {...off(),'sourcesEnabled':2,'sources':[
          for(int n=1;n<=2;n++){'id':n,'name':'Источник №$n','eligible':true,'selection':'token-$n'}
        ]};
        case 'scopedProxySearchCheck':
          searches.add(call.arguments['sourceId'] as int);
          tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
          tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
          return {'sourceId':1,'mode':'direct','status':'ok','count':7,'inlineCount':4};
      }
      return null;
    });
    addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native,cinemaEntry:true)));
    await tester.pumpAndSettle();
    await tap(tester,find.text('Проверить несколько источников'));
    for(var n=1;n<=2;n++)await tap(tester,find.widgetWithText(CheckboxListTile,'Источник №$n'));
    await tap(tester,find.text('Проверить выбранные источники'));
    await tester.tap(find.text('Проверить выбранные'));await tester.pumpAndSettle();
    expect(searches,[1]);
    expect(find.textContaining('Найдено: 7'),findsNothing);
    expect(tester.takeException(),isNull);
  });

  testWidgets('Primary network page shows real search, not DNS or external port', (tester)async{
    setupSize(tester);
    final calls=<String>[];final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call.method);
      switch(call.method){
        case 'networkRouteStamp':return 1;
        case 'scopedProxyStatus':return off();
        case 'networkReadiness':return ready();
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));await tester.pumpAndSettle();
    expect(find.text('Сеть и поиск'),findsOneWidget);
    expect(find.text('Проверка поиска'),findsOneWidget);
    await visible(tester,find.byKey(const ValueKey('scoped-query')));
    expect(find.byKey(const ValueKey('scoped-query')),findsOneWidget);
    expect(find.byKey(const ValueKey('scoped-proxy-port')),findsNothing);
    expect(find.text('Другой способ подключения'),findsNothing);
    expect(find.text('Локальный HTTP-прокси'),findsNothing);
    expect(find.text('Проверить сеть Android и Linux'),findsNothing);
    expect(calls.where((c)=>c.startsWith('scopedProxy')).toList(),['scopedProxyStatus']);
    expect(calls,contains('networkReadiness'));
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('Local service and recent TV do not imply video readiness', (tester)async{
    setupSize(tester,1200);
    final calls=<String>[];final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call.method);
      switch(call.method){
        case 'networkRouteStamp':return 1;
        case 'scopedProxyStatus':return off();
        case 'networkReadiness':return {...ready(),
          'online':{'status':'ready','detail':'Локальный онлайн-модуль отвечает. Источники и запуск видео не проверены.'},
          'tv':{'status':'recent','detail':'Недавно ответили 1 из 1 ТВ. Воспроизведение отдельно не проверено.'}};
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));await tester.pumpAndSettle();
    expect(find.text('Онлайн · Служба отвечает'),findsOneWidget);
    expect(find.textContaining('Источники и запуск видео не проверены'),findsOneWidget);
    expect(find.text('Телевизор · Недавно на связи'),findsOneWidget);
    expect(find.textContaining('Наличие пиров и скорость проверяются отдельно'),findsOneWidget);
    await tap(tester,find.text('Как проверить видео'));
    expect(find.text('Проверка видео на ТВ'),findsOneWidget);
    expect(find.textContaining('NODE01 · Проверка видео'),findsOneWidget);
    expect(find.textContaining('Этот тест не проверяет внешние источники'),findsOneWidget);
    await tester.tap(find.text('Понятно'));await tester.pumpAndSettle();
    expect(calls.where((c)=>c=='scopedProxySearchCheck'||c=='p2pMeasure'||c=='startOnlineProbe'),isEmpty);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });
  testWidgets('Current transfer shows real peers and speed, stale data is hidden', (tester)async{
    setupSize(tester,1000);
    int epoch=1;final calls=<String>[];final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call.method);
      switch(call.method){
        case 'networkRouteStamp':return epoch;
        case 'scopedProxyStatus':return off();
        case 'networkReadiness':return ready();
        case 'p2pMeasure':return {'status':3,'reason':'complete','bytes':3000000,'elapsedMs':3000,'peers':5,'summary':'Есть полезные P2P-данные'};
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));await tester.pumpAndSettle();
    expect(calls.where((c)=>c=='p2pMeasure'),isEmpty);
    await tap(tester,find.text('Измерить скорость'));expect(calls.where((c)=>c=='p2pMeasure'),isEmpty);
    await tester.tap(find.text('Измерить').last);await tester.pumpAndSettle();
    expect(find.text('8.00 Мбит/с'),findsOneWidget);
    expect(find.text('Активные пиры: 5'),findsOneWidget);
    expect(calls.where((c)=>c=='p2pMeasure').length,1);
    epoch=2;
    await tester.tap(find.byTooltip('Обновить состояние'));await tester.pumpAndSettle();
    expect(find.text('8.00 Мбит/с'),findsNothing);
    expect(find.text('Активные пиры: 5'),findsNothing);
    expect(find.textContaining('Повторите замер'),findsOneWidget);
    expect(calls.where((c)=>c=='p2pMeasure').length,1);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('Stopped or disabled runtime is actionable; readiness never starts services', (tester)async{
    setupSize(tester);
    final calls=<String>[],opened=<bool>[];final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call.method);
      if(call.method=='networkReadiness')return {'hub':{'status':'ready'},'guest':{'status':'missing'},
        'parser':{'status':'disabled','detail':'Выключен в профиле'},'torrent':{'status':'stopped'}};
      if(call.method=='scopedProxyStatus')return {'status':'unavailable'};
      return 1;
    });
    await tester.pumpWidget(MaterialApp(home:Builder(builder:(ctx)=>Scaffold(body:TextButton(onPressed:()=>Navigator.push<void>(ctx,
      MaterialPageRoute<void>(builder:(_)=>NetworkRoutesScreen(native:native,onOpenSources:()=>opened.add(true)))),
      child:const Text('Открыть'))))));
    await tester.tap(find.text('Открыть'));await tester.pumpAndSettle();
    expect(find.text('Сервис поиска · Выключен'),findsOneWidget);
    expect(find.textContaining('Включите Prowlarr'),findsOneWidget);
    expect(find.text('Проверить поиск'),findsNothing);
    await tap(tester,find.text('Настройки поиска'));expect(opened,[true]);
    expect(calls.where((c)=>c=='save'||c=='start'||c=='scopedProxyApply'||c=='scopedProxySearchCheck'),isEmpty);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('Separate connection diagnosis recommends but never assigns until separately consented', (tester)async{
    setupSize(tester,1200);
    final calls=<String>[];final messenger=tester.binding.defaultBinaryMessenger;
    Map<String,dynamic> route=off();
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call.method);
      switch(call.method){
        case 'networkRouteStamp':return 1;
        case 'networkReadiness':return ready();
        case 'scopedProxyStatus':return route;
        case 'scopedProxySearchCheck':return call.arguments['scope']=='direct'?
          {'status':'transport_error','detail':'Нет ответа','searchDispatched':true,'failureEvidence':'local_log','failureCategory':'connect'}:
          {'status':'ok','count':2,'inlineCount':1,'detail':'Проверка поиска'};
        case 'autoSelectConnection':
          expect(call.arguments,{'sourceId':1,'selection':'embedded-token','query':'synthetic fixture','confirmed':true,'networkEpoch':1,'connectionOnly':true});
          return {...route,'connectionOnly':true,'preflightSourceId':1,'connectionState':'OK',
            'searchDispatched':false,'suggestedProfile':3};
        case 'scopedProxyEmbeddedApply':
          expect(call.arguments['profile'],3);route=active(3);return route;
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));await tester.pumpAndSettle();
    final q=find.byKey(const ValueKey('scoped-query'));await visible(tester,q);
    await tester.enterText(q,'synthetic fixture');await tester.pumpAndSettle();
    await tap(tester,find.text('Проверить поиск'));await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
    await tap(tester,find.text('Подобрать подключение'));
    expect(calls.where((c)=>c=='autoSelectConnection'),isEmpty);
    await tester.tap(find.text('Проверить подключение').last);await tester.pumpAndSettle();
    expect(calls.where((c)=>c=='autoSelectConnection').length,1);
    expect(calls.where((c)=>c=='scopedProxySearchCheck').length,1);
    expect(calls.where((c)=>c=='scopedProxyEmbeddedApply'),isEmpty);
    expect(find.text('Подключение проверено'),findsOneWidget);
    expect(find.textContaining('Назначение и поиск ещё не выполнены'),findsOneWidget);
    expect(find.text('Результаты поиска получены'),findsNothing);
    await tap(tester,find.text('Проверить через ByeDPI'));
    expect(calls.where((c)=>c=='scopedProxyEmbeddedApply'),isEmpty);
    await tester.tap(find.text('Отмена').last);await tester.pumpAndSettle();
    expect(calls.where((c)=>c=='scopedProxyEmbeddedApply'),isEmpty);
    await tap(tester,find.text('Проверить через ByeDPI'));
    await tester.tap(find.text('Применить и проверить').last);await tester.pumpAndSettle();
    expect(calls.where((c)=>c=='scopedProxyEmbeddedApply').length,1);
    expect(calls.where((c)=>c=='scopedProxySearchCheck').length,2);
    expect(find.text('Результаты поиска получены'),findsOneWidget);
    expect(find.textContaining('Из них с готовой ссылкой: 1'),findsOneWidget);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });
  testWidgets('Plain search and selected profiles share one workflow with explicit consent and exact route evidence', (tester)async{
    setupSize(tester,1200);
    int epoch=1;Map<String,dynamic> route=off();
    final mutations=<String>[],scopes=<String>[];final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'networkReadiness':return ready();
        case 'networkRouteStamp':return epoch;
        case 'scopedProxyStatus':return route;
        case 'autoSelectConnection':
          expect(call.arguments['connectionOnly'],true);
          return {...route,'connectionOnly':true,'preflightSourceId':1,'connectionState':'OK',
            'searchDispatched':false,'suggestedProfile':1};
        case 'scopedProxyEmbeddedApply':
          expect(call.arguments,{'sourceId':1,'profile':1,'selection':'embedded-token','confirmed':true,'networkEpoch':1});
          mutations.add('apply');route=active(1);return route;
        case 'scopedProxySearchCheck':
          final args=call.arguments as Map;final scope=args['scope'];
          expect(args,{'sourceId':1,'scope':scope,'selection':scope=='direct'?'fixture-token':'active-token','query':'synthetic fixture','confirmed':true,'networkEpoch':1});
          scopes.add(scope as String);
          return scope=='direct'?{'status':'timeout','elapsedMs':10,'detail':'Нет ответа','searchDispatched':true,'failureEvidence':'local_log','failureCategory':'timeout'}:
            {'status':'ok','count':2,'inlineCount':1,'elapsedMs':20,'profile':1,'detail':'Ответ'};
        case 'scopedProxyRevert':expect(call.arguments,{'confirmed':true});mutations.add('revert');route=off();return route;
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));await tester.pumpAndSettle();
    final q=find.byKey(const ValueKey('scoped-query'));await visible(tester,q);
    await tester.enterText(q,'synthetic fixture');await tester.pumpAndSettle();
    final check=find.text('Проверить поиск');
    await tap(tester,check);expect(scopes,isEmpty);await tester.tap(find.text('Отмена').last);await tester.pumpAndSettle();
    expect(scopes,isEmpty);await tap(tester,check);await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
    expect(scopes,['direct']);expect(find.textContaining('Нет ответа источника'),findsOneWidget);
    expect(find.text('Другой способ подключения'),findsOneWidget);
    expect(find.text('Проверить через ByeDPI'),findsNothing);
    await tap(tester,find.text('Подобрать подключение'));
    await tester.tap(find.text('Проверить подключение').last);await tester.pumpAndSettle();
    expect(mutations,isEmpty);expect(scopes,['direct']);
    final apply=find.text('Проверить через ByeDPI');await tap(tester,apply);
    expect(find.text('Проверить поиск через ByeDPI?'),findsOneWidget);expect(mutations,isEmpty);
    await tester.tap(find.text('Применить и проверить').last);await tester.pumpAndSettle();
    expect(mutations,['apply']);expect(scopes,['direct','embedded']);
    expect(find.text('Результаты поиска получены'),findsOneWidget);
    expect(find.textContaining('Найдено: 2'),findsOneWidget);
    expect(find.textContaining('Из них с готовой ссылкой: 1'),findsOneWidget);
    expect(find.textContaining('Воспроизведение ещё не проверено'),findsOneWidget);
    epoch=2;await tester.tap(find.byTooltip('Обновить состояние'));await tester.pumpAndSettle();
    expect(find.text('Нужна новая проверка'),findsOneWidget);
    expect(find.text('Результаты поиска получены'),findsNothing);
    expect(find.textContaining('Найдено: 2'),findsNothing);
    expect(scopes,['direct','embedded']);
    await tester.tap(find.byTooltip('Обновить состояние'));await tester.pumpAndSettle();
    expect(find.text('Нужна новая проверка'),findsOneWidget);
    expect(scopes,['direct','embedded']);
    await tap(tester,find.text('Вернуть обычное подключение'));expect(mutations,['apply']);
    await tester.tap(find.text('Вернуть').last);await tester.pumpAndSettle();
    expect(mutations,['apply','revert']);
    expect(find.text('Другой способ подключения'),findsNothing);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('External proxy is optional and cannot apply an invalid port', (tester)async{
    setupSize(tester,1200);final messenger=tester.binding.defaultBinaryMessenger;
    final changes=<String>[];
    messenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'networkReadiness':return ready();
        case 'networkRouteStamp':return 1;
        case 'scopedProxyStatus':return off();
        case 'scopedProxyApply':
          expect(call.arguments,{'sourceId':1,'port':1080,'selection':'fixture-token','confirmed':true,'networkEpoch':1});
          changes.add('apply');return {...active(1),'mode':'external'};
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('scoped-proxy-port')),findsNothing);
    await tap(tester,find.text('Подробная диагностика'));
    await tap(tester,find.text('Свой локальный прокси'));
    final advancedPort=find.byKey(const Key('route-proxy-port'));await visible(tester,advancedPort);
    final entry=find.widgetWithText(FilledButton,'Назначить свой прокси источнику');
    await visible(tester,entry);expect(tester.widget<FilledButton>(entry).onPressed,isNull);
    await tester.enterText(advancedPort,'65536');await tester.pumpAndSettle();expect(tester.widget<FilledButton>(entry).onPressed,isNull);
    await tester.enterText(advancedPort,'1080');await tester.pumpAndSettle();await tap(tester,entry);
    final port=find.byKey(const ValueKey('scoped-proxy-port'));await visible(tester,port);
    final apply=find.widgetWithText(FilledButton,'Применить профиль');await visible(tester,apply);
    await tester.enterText(port,'65536');await tester.pumpAndSettle();expect(tester.widget<FilledButton>(apply).onPressed,isNull);
    await tester.enterText(port,'1080');await tester.pumpAndSettle();await tap(tester,apply);
    expect(changes,isEmpty);await tester.tap(find.text('Применить').last);await tester.pumpAndSettle();
    expect(changes,['apply']);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('One search action guides success, valid zero, cooldown and unknown without offering profiles', (tester)async{
    setupSize(tester,1200);
    final messenger=tester.binding.defaultBinaryMessenger;
    String outcome='ok';
    int searchCalls=0,readinessCalls=0;
    messenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'networkReadiness':readinessCalls++;return ready();
        case 'networkRouteStamp':return 1;
        case 'scopedProxyStatus':return off();
        case 'scopedProxySearchCheck':
          searchCalls++;expect(call.arguments['scope'],'direct');
          return {'status':outcome,'count':outcome=='ok'?3:0,'elapsedMs':12,'detail':'fixture'};
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));await tester.pumpAndSettle();
    expect(searchCalls,0);expect(readinessCalls,1);
    expect(find.text('Другой способ подключения'),findsNothing);
    for(final scenario in ['ok','empty','error','backoff']){
      outcome=scenario;
      await tap(tester,find.text('Проверить поиск'));
      await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
      expect(find.text('Другой способ подключения'),findsNothing);
      expect(find.byKey(const ValueKey('scoped-method--1')),findsNothing);
      if(scenario=='ok')expect(find.textContaining('дополнительный профиль не нужен'),findsOneWidget);
      if(scenario=='empty')expect(find.textContaining('Попробуйте другой запрос'),findsOneWidget);
      if(scenario=='backoff')expect(find.text('Поиск временно приостановлен'),findsOneWidget);
      if(scenario=='error')expect(find.textContaining('Результат поиска не подтверждён'),findsOneWidget);
    }
    expect(searchCalls,4);expect(readinessCalls,5);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('Unknown pause and local API failures expose only refresh, no transport choice or retry', (tester)async{
    setupSize(tester,640);tester.view.physicalSize=const Size(320,640);
    final calls=<MethodCall>[];final messenger=tester.binding.defaultBinaryMessenger;
    bool unknown=true;String outcome='pause_unknown';
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call);
      switch(call.method){
        case 'networkRouteStamp':return 1;
        case 'networkReadiness':return ready();
        case 'scopedProxyStatus':return {...off(),'sources':[
          {'id':1,'name':'Тестовый источник','eligible':true,'selection':'fixture-token',
            'embeddedEligible':true,'embeddedSelection':'embedded-token','pauseChecked':!unknown}
        ]};
        case 'scopedProxySearchCheck':return {'status':outcome,'sourceId':1,'mode':'direct',
          'failureEvidence':'local_api','detail':'Локальный API не подтвердил проверку'};
      }
      return null;
    });
    addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native,cinemaEntry:true)));await tester.pumpAndSettle();
    expect(find.text('Статус паузы неизвестен'),findsOneWidget);
    expect(find.text('Проверить поиск'),findsNothing);
    await tap(tester,find.text('Обновить состояние источника'));
    expect(calls.where((c)=>c.method=='scopedProxySearchCheck'),isEmpty);
    unknown=false;await tap(tester,find.text('Обновить состояние источника'));
    for(final failure in ['pause_unknown','local_auth','local_access_denied','local_rate_limit','local_service_unavailable','local_http_rejected','timeout','transport_error']){
      outcome=failure;
      await tap(tester,find.text('Проверить поиск'));
      await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
      expect(find.text('Проверить поиск'),findsNothing);
      expect(find.text('Подобрать подключение'),findsNothing);
      expect(find.text('Сравнить DNS Android и Linux'),findsNothing);
      expect(find.text('Проверить через ByeDPI'),findsNothing);
      await tap(tester,find.text('Обновить состояние источника'));
    }
    expect(calls.where((c)=>c.method=='scopedProxySearchCheck').length,8);
    expect(calls.where((c)=>c.method=='autoSelectConnection'||c.method=='scopedProxyEmbeddedApply'||c.method=='compareSourceDns'),isEmpty);
    expect(tester.takeException(),isNull);await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('One search action rechecks readiness before sending a query', (tester)async{
    setupSize(tester);
    final messenger=tester.binding.defaultBinaryMessenger;
    bool readyNow=true;int searches=0;
    messenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'networkReadiness':return readyNow?ready():{'parser':{'status':'stopped'},'torrent':{'status':'ready'}};
        case 'networkRouteStamp':return 1;
        case 'scopedProxyStatus':return off();
        case 'scopedProxySearchCheck':searches++;return {'status':'empty','count':0};
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));await tester.pumpAndSettle();
    await tap(tester,find.text('Проверить поиск'));readyNow=false;
    await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
    expect(searches,0);
    expect(find.text('Сервис поиска · Остановлен'),findsOneWidget);
    expect(find.text('Проверить поиск'),findsNothing);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('Existing cooldown is visible before any search or network change', (tester)async{
    setupSize(tester,740);
    final messenger=tester.binding.defaultBinaryMessenger;
    int searches=0,mutations=0;
    messenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'networkReadiness':return ready();
        case 'networkRouteStamp':return 1;
        case 'scopedProxyStatus':return {...off(),'sources':[
          {'id':1,'name':'Test','eligible':true,'selection':'fixture-token',
            'embeddedEligible':true,'embeddedSelection':'embedded-token',
            'pauseChecked':true,'retryAfterSeconds':125}
        ]};
        case 'scopedProxySearchCheck':searches++;return {'status':'backoff','retryAfterSeconds':125};
        case 'scopedProxyEmbeddedApply':mutations++;return active(1);
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));await tester.pumpAndSettle();
    expect(find.text('Поиск временно приостановлен'),findsOneWidget);
    expect(find.textContaining('через 3 мин'),findsOneWidget);
    expect(find.text('Проверить поиск'),findsNothing);
    await tap(tester,find.text('Обновить состояние источника'));
    expect(find.text('Проверить через ByeDPI'),findsNothing);
    expect(searches,0);expect(mutations,0);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('Confirmed cooldown expiry offers a manual comparison, never bypasses active pause', (tester)async{
    setupSize(tester,740);
    final messenger=tester.binding.defaultBinaryMessenger;
    bool paused=false;int searches=0,mutations=0;
    messenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'networkReadiness':return ready();
        case 'networkRouteStamp':return 1;
        case 'scopedProxyStatus':return {...off(),'sources':[
          {'id':1,'name':'Test','eligible':true,'selection':'fixture-token','embeddedEligible':true,
           'embeddedSelection':'embedded-token','pauseChecked':true,if(paused)'retryAfterSeconds':120}
        ]};
        case 'scopedProxySearchCheck':searches++;paused=true;return {'status':'backoff','retryAfterSeconds':120,'searchDispatched':true};
        case 'scopedProxyEmbeddedApply':mutations++;return active(1);
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));await tester.pumpAndSettle();
    await tap(tester,find.text('Проверить поиск'));await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
    expect(searches,1);expect(mutations,0);expect(find.text('Проверить через ByeDPI'),findsNothing);
    paused=false;await tester.tap(find.byTooltip('Обновить состояние'));await tester.pumpAndSettle();
    expect(find.text('Пауза закончилась'),findsOneWidget);
    expect(find.text('Проверить через ByeDPI'),findsNothing);
    expect(find.text('Подобрать подключение'),findsNothing);
    expect(find.text('Проверить поиск'),findsOneWidget);
    expect(searches,1);expect(mutations,0);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('Unsupported built-in route explains reason instead of showing disabled choices', (tester)async{
    setupSize(tester,740);
    final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'networkReadiness':return ready();
        case 'networkRouteStamp':return 1;
        case 'scopedProxyStatus':return {...off(),'sources':[
          {'id':1,'name':'Test','eligible':true,'selection':'fixture-token',
          'embeddedEligible':false,'embeddedReason':'origin_unconfirmed'}
        ]};
        case 'scopedProxySearchCheck':return {'status':'timeout','elapsedMs':20};
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));await tester.pumpAndSettle();
    await tap(tester,find.text('Проверить поиск'));
    await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
    expect(find.text('Поиск не работает'),findsOneWidget);
    expect(find.textContaining('Адрес источника не подтверждён'),findsOneWidget);
    expect(find.text('Проверить через ByeDPI'),findsNothing);
    expect(find.byKey(const ValueKey('scoped-proxy-port')),findsNothing);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('Conflict does not claim route available or offer destructive rollback', (tester)async{
    final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      if(call.method=='networkReadiness')return ready();
      if(call.method=='networkRouteStamp')return 1;
      return {'status':'conflict','message':'Владение не подтверждено','hasProfile':true,'canRevert':false};
    });
    await tester.pumpWidget(const MaterialApp(home:ScopedProxyScreen(native:native)));await tester.pumpAndSettle();
    await visible(tester,find.text('Изменения заблокированы'));
    expect(find.text('Применить профиль'),findsNothing);
    expect(find.text('Вернуть обычное подключение'),findsNothing);
    expect(find.text('Проверить поиск'),findsNothing);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('Cinema starts one guided check and distinguishes source count from playback', (tester)async{
    setupSize(tester,900);
    tester.view.physicalSize=const Size(640,1800);
    tester.view.devicePixelRatio=2;
    tester.platformDispatcher.textScaleFactorTestValue=1.3;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    var epoch=1;var calls=0;var ordinary=0;
    final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'networkRouteStamp':return epoch;
        case 'networkReadiness':return ready();
        case 'scopedProxyStatus':return off();
        case 'autoSelectConnection':calls++;return null;
        case 'scopedProxySearchCheck':
          ordinary++;
          expect(call.arguments,{'sourceId':1,'scope':'direct','selection':'fixture-token',
            'query':'Big Buck Bunny','confirmed':true,'networkEpoch':1});
          return {'status':'ok','sourceId':1,'mode':'direct','searchDispatched':true,'count':12,'inlineCount':8};
      }
      return null;
    });
    final shots=Platform.environment.containsKey('HC_SHOTS');
    if(shots)await tester.runAsync(()async{
      await (FontLoader('Onest')..addFont(File('android/app/src/main/assets/panel/onest.ttf').readAsBytes().then(ByteData.sublistView))).load();
      final fonts="${Platform.environment['FLUTTER_ROOT']}/bin/cache/artifacts/material_fonts";
      await (FontLoader('MaterialIcons')..addFont(File('$fonts/MaterialIcons-Regular.otf').readAsBytes().then(ByteData.sublistView))).load();
    });
    final boundary=GlobalKey();
    await tester.pumpWidget(shots?RepaintBoundary(key:boundary,child:Builder(builder:(ctx){
      final app=const HomeCinema().build(ctx) as MaterialApp;
      return MaterialApp(debugShowCheckedModeBanner:false,theme:app.theme,
        home:const NetworkRoutesScreen(native:native,cinemaEntry:true));
    })):const MaterialApp(home:NetworkRoutesScreen(native:native,cinemaEntry:true)));
    Future<void> capture(String name)async{
      if(!shots)return;
      await tester.runAsync(()async{
        final image=await (boundary.currentContext!.findRenderObject() as RenderRepaintBoundary).toImage(pixelRatio:2);
        final bytes=await image.toByteData(format:ui.ImageByteFormat.png);
        File('build/$name.png').writeAsBytesSync(bytes!.buffer.asUint8List());image.dispose();
      });
    }
    await tester.pumpAndSettle();
    expect(calls,0);expect(ordinary,0);
    expect(find.widgetWithText(AppBar,'Поиск'),findsOneWidget);
    await capture('cinema-pdf-ready');
    await tap(tester,find.text('Проверить поиск'));
    expect(calls,0);
    await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
    expect(calls,0);expect(ordinary,1);
    expect(find.text('Результаты поиска получены'),findsOneWidget);
    expect(find.text('Найдено: 12'),findsOneWidget);
    expect(find.text('Готовые ссылки'),findsOneWidget);
    expect(find.text('8'),findsOneWidget);
    expect(find.text('Видео на ТВ'),findsOneWidget);
    expect(find.text('Не проверено'),findsOneWidget);
    expect(find.text('Проверить видео на ТВ'),findsOneWidget);
    expect(find.text('Проверить через ByeDPI'),findsNothing);
    expect(tester.takeException(),isNull);
    await capture('cinema-pdf-success');
    epoch=2;
    await tester.tap(find.byTooltip('Обновить состояние'));await tester.pumpAndSettle();
    expect(find.text('Найдено: 12'),findsNothing);
    expect(calls,0);expect(ordinary,1);
    await capture('cinema-pdf-stale');
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('A TCP preflight failure explains why ByeDPI was not tried and offers source choice without repeating search', (tester)async{
    setupSize(tester,1200);
    final calls=<MethodCall>[];
    final messenger=tester.binding.defaultBinaryMessenger;
    final route={...off(),'sources':[{'id':1,'name':'Тестовый источник','eligible':true,
      'selection':'fixture-token','embeddedEligible':true,'embeddedSelection':'embedded-token',
      'pauseChecked':true}]};
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call);
      switch(call.method){
        case 'networkRouteStamp':return 1;
        case 'networkReadiness':return ready();
        case 'scopedProxyStatus':return route;
        case 'scopedProxySearchCheck':return {'status':'transport_error','sourceId':1,'mode':'direct','searchDispatched':true,'failureEvidence':'local_log','failureCategory':'connect'};
        case 'autoSelectConnection':return {...route,'connectionOnly':true,'preflightSourceId':1,
          'connectionState':'TCP','connectionPhase':'TCP','connectionAttempts':1,
          'searchDispatched':false,'failureCategory':'connect','failureEvidence':'connection_probe'};
        case 'compareSourceDns':
          expect(call.arguments,{'sourceId':1,'selection':'embedded-token','networkEpoch':1,'confirmed':true});
          return {'valid':true,'summary':'Android и Linux: разные наблюдения','note':'Не проверка поиска.',
            'rows':[{'name':'Android · DNS источника','detail':'IPv4: 1'},{'name':'Linux · BusyBox DNS источника','detail':'Нет ответа'}]};
      }
      return null;
    });
    addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native,cinemaEntry:true)));
    await tester.pumpAndSettle();
    await tap(tester,find.text('Проверить поиск'));
    await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
    await tap(tester,find.text('Подобрать подключение'));
    await tester.tap(find.text('Проверить подключение').last);await tester.pumpAndSettle();
    expect(find.text('Подключение не подтверждено'),findsOneWidget);
    expect(find.text('Новый поиск не отправлен.'),findsOneWidget);
    expect(find.textContaining('Профили ByeDPI не проверялись'),findsOneWidget);
    expect(find.text('Повторить проверку подключения'),findsNothing);
    expect(find.text('Повторить после изменения подключения'),findsOneWidget);
    expect(find.text('Сравнить DNS Android и Linux'),findsNothing);
    expect(calls.where((c)=>c.method=='compareSourceDns'),isEmpty);
    await tap(tester,find.text('Посмотреть другие источники'));
    expect(find.widgetWithText(AppBar,'Подключения'),findsOneWidget);
    expect(calls.where((c)=>c.method=='autoSelectConnection').length,1);
    expect(calls.where((c)=>c.method=='scopedProxySearchCheck').length,1);
    expect(calls.where((c)=>c.method=='scopedProxyEmbeddedApply'),isEmpty);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  for(final scenario in ['rows','empty','changed','pause','unknown','alternate','otherSource','certificate','timeout','wrongReply','lateChange']){
    testWidgets('Android TCP comparison requires explicit consent and a valid route — $scenario', (tester)async{
      setupSize(tester,1000);
      final calls=<MethodCall>[];
      int epoch=1;
      final messenger=tester.binding.defaultBinaryMessenger;
      final route={...off(),'sources':[{'id':1,'name':'Тестовый источник','eligible':true,
        'selection':'fixture-token','embeddedEligible':true,'embeddedSelection':'embedded-token',
        'pauseChecked':true}]};
      messenger.setMockMethodCallHandler(native,(call)async{
        calls.add(call);
        switch(call.method){
          case 'networkRouteStamp':return epoch;
          case 'networkReadiness':return ready();
          case 'scopedProxyStatus':return route;
          case 'autoSelectConnection':return {...route,'connectionOnly':true,'preflightSourceId':scenario=='otherSource'?2:1,
            if(scenario=='unknown')'sources':[{...((route['sources'] as List).first as Map),'pauseChecked':false}],
            'connectionState':scenario=='certificate'?'CERTIFICATE':'TCP','connectionPhase':scenario=='certificate'?'TLS':'TCP',
            'tcpFailures':['timeout','no_route','connect'],'directTcpFailed':scenario!='alternate'&&scenario!='certificate','connectionAttempts':1,
            'searchDispatched':false,'failureCategory':'connect','failureEvidence':'connection_probe'};
          case 'scopedProxySearchCheck':
            if(call.arguments['comparisonOnly']!=true)return {'status':'transport_error','sourceId':1,'mode':'direct','searchDispatched':true,'failureEvidence':'local_log','failureCategory':'connect'};
            if(scenario=='lateChange')epoch++;
            return {
            'sourceId':scenario=='wrongReply'?2:1,'mode':'direct','elapsedMs':120,'searchDispatched':scenario!='pause',
            if(scenario=='pause')...{'status':'backoff','retryAfterSeconds':60}
            else if(scenario=='timeout')'status':'timeout'
            else ...{'status':scenario=='empty'?'empty':'ok','count':scenario=='empty'?0:2,'inlineCount':0}};
        }
        return null;
      });
      addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
      await tester.pumpWidget(MaterialApp(home:scenario=='rows'?
        const ScopedProxyScreen(native:native,networkEntry:true,cinemaEntry:true,exactSourceId:1):
        const NetworkRoutesScreen(native:native,cinemaEntry:true)));
      await tester.pumpAndSettle();
      await tap(tester,find.text('Проверить поиск'));
      await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
      await tap(tester,find.text('Подобрать подключение'));
      await tester.tap(find.text('Проверить подключение').last);await tester.pumpAndSettle();
      final compare=find.text('Проверить через Prowlarr');
      expect(calls.where((c)=>c.method=='scopedProxySearchCheck'&&c.arguments['comparisonOnly']!=true).length,1);
      final searches=calls.where((c)=>c.method=='scopedProxySearchCheck'&&c.arguments['comparisonOnly']==true);
      expect(searches,isEmpty);
      if(['unknown','alternate','otherSource','certificate'].contains(scenario)){
        expect(compare,findsNothing);
      }else{
        expect(find.textContaining('тайм-аут, нет маршрута, сбой соединения'),findsOneWidget);
        await tap(tester,compare);
        await tester.tap(find.text('Отмена').last);await tester.pumpAndSettle();
        expect(searches,isEmpty);
        await tap(tester,compare);
        if(scenario=='changed')epoch++;
        await tester.tap(find.text('Отправить один запрос').last);await tester.pumpAndSettle();
        if(scenario=='changed'){
          expect(searches,isEmpty);
        }else{
          expect(searches.single.arguments,{'sourceId':1,'scope':'direct','selection':'fixture-token',
            if(scenario=='rows')'sourceSpecific':true,'query':'Big Buck Bunny','confirmed':true,'networkEpoch':1,'comparisonOnly':true});
          expect(find.textContaining('После сбоя TCP на Android'),scenario=='rows'?findsOneWidget:findsNothing);
          if(scenario=='wrongReply'||scenario=='lateChange')expect(find.text('Результаты поиска получены'),findsNothing);
          if(scenario=='timeout')expect(find.textContaining('Истекло время ожидания Prowlarr'),findsOneWidget);
          if(scenario=='empty')expect(find.textContaining('Доступность источника не подтверждена'),findsOneWidget);
          if(scenario=='pause')expect(find.text('Поиск временно приостановлен'),findsOneWidget);
        }
      }
      expect(calls.where((c)=>c.method=='autoSelectConnection').length,1);
      expect(calls.where((c)=>c.method=='scopedProxyEmbeddedApply'||c.method=='scopedProxyApply'),isEmpty);
      await tester.pumpWidget(const SizedBox.shrink());
    });
  }

  testWidgets('Local video proof is separate from search and disappears on a new gateway', (tester) async{
    setupSize(tester,1000);int epoch=1;
    final messenger=tester.binding.defaultBinaryMessenger;
    final calls=<String>[];
    messenger.setMockMethodCallHandler(native,(call) async{
      calls.add(call.method);
      switch(call.method){
        case 'networkRouteStamp':return epoch;
        case 'networkReadiness':return {...ready(),'playbackChecks':epoch==1?[
          {'status':'presented','height':1080,'ageMs':50,'frames':3}
        ]:[]};
        case 'scopedProxyStatus':return off();
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native,cinemaEntry:true)));
    await tester.pumpAndSettle();
    expect(find.text('Поиск ещё не проверен'),findsOneWidget);
    expect(find.text('Тест: 1080p'),findsOneWidget);
    expect(find.textContaining('Результат только для локального ролика'),findsOneWidget);
    expect(calls.where((c)=>c=='autoSelectConnection'||c=='scopedProxySearchCheck'),isEmpty);
    epoch=2;
    await tester.tap(find.byTooltip('Обновить состояние'));await tester.pumpAndSettle();
    expect(find.text('Тест: 1080p'),findsNothing);
    expect(find.text('Не проверено'),findsOneWidget);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('Remembered home source is a suggestion, never a background search or route change',(tester)async{
    setupSize(tester,740);
    final messenger=tester.binding.defaultBinaryMessenger;
    final calls=<MethodCall>[];
    int epoch=1;
    bool known=true;
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call);
      switch(call.method){
        case 'networkReadiness':return ready();
        case 'networkRouteStamp':return epoch;
        case 'scopedProxyStatus':return off();
        case 'routeMemoryState':
          final args=call.arguments as Map;
          expect(args['sourceId'],1);expect(args['selection'],'fixture-token');
          return {'enabled':true,'permission':true,'current':known,
            if(known)'recommendation':{'profile':2,'successAt':1700000000000,'ageSeconds':3,'remembered':true}};
      }
      return null;
    });
    addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
    await tester.pumpWidget(const MaterialApp(home:ScopedProxyScreen(native:native,networkEntry:true)));
    await tester.pumpAndSettle();
    await visible(tester,find.textContaining('Ранее работало в этой сети'));
    expect(find.text('Проверить сохранённый способ'),findsOneWidget);
    expect(calls.where((c)=>c.method=='scopedProxyEmbeddedApply'||c.method=='scopedProxySearchCheck'||c.method=='autoSelectConnection'),isEmpty);
    await tap(tester,find.text('Проверить сохранённый способ'));
    expect(find.text('Проверить поиск через ByeDPI?'),findsOneWidget);
    // User switches network while consent dialog is open.
    epoch=2;known=false;
    await tester.tap(find.text('Применить и проверить').last);await tester.pumpAndSettle();
    expect(calls.where((c)=>c.method=='scopedProxyEmbeddedApply'||c.method=='scopedProxySearchCheck'||c.method=='autoSelectConnection'),isEmpty);
    await tester.tap(find.byTooltip('Обновить состояние'));await tester.pumpAndSettle();
    expect(find.textContaining('Ранее работало в этой сети'),findsNothing);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('Network search screen review', (tester)async{
    setupSize(tester,740);final messenger=tester.binding.defaultBinaryMessenger;
    String fixture='ready';
    messenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'networkReadiness':
          if(fixture=='no-sources')return {...ready(),'sourcesEnabled':0};
          if(fixture=='disabled')return {'hub':{'status':'ready'},'guest':{'status':'missing'},
            'parser':{'status':'disabled','detail':'Выключен в профиле'},'torrent':{'status':'ready'}};
          if(fixture=='unavailable')return null;
          return ready();
        case 'networkRouteStamp':return 1;
        case 'scopedProxyStatus':
          if(fixture=='no-sources')return {...off(),'sources':[],'sourcesEnabled':0,'searchState':'no_sources'};
          if(fixture=='disabled'||fixture=='unavailable')return {'status':'unavailable'};
          return off();
        case 'scopedProxySearchCheck':return fixture=='timeout'?
          {'status':'timeout','elapsedMs':180,'detail':'Нет ответа','searchDispatched':true,'failureEvidence':'local_log','failureCategory':'timeout'}:
          fixture=='success'?{'status':'ok','count':12,'inlineCount':8,'elapsedMs':180}:
          {'status':'empty','count':0,'elapsedMs':180,'detail':'Ответ получен'};
      }
      return null;
    });
    final shots=Platform.environment.containsKey('HC_SHOTS');
    if(shots)await tester.runAsync(() async{
      await (FontLoader('Onest')..addFont(File('android/app/src/main/assets/panel/onest.ttf').readAsBytes().then(ByteData.sublistView))).load();
      final fonts="${Platform.environment['FLUTTER_ROOT']}/bin/cache/artifacts/material_fonts";
      await (FontLoader('MaterialIcons')..addFont(File('$fonts/MaterialIcons-Regular.otf').readAsBytes().then(ByteData.sublistView))).load();
    });
    final boundary=GlobalKey();
    await tester.pumpWidget(RepaintBoundary(key:boundary,child:Builder(builder:(ctx){
      final app=const HomeCinema().build(ctx) as MaterialApp;
      final base=app.theme!;
      final style=base.filledButtonTheme.style!;
      final label=style.textStyle!.resolve({})!;
      return MaterialApp(debugShowCheckedModeBanner:false,theme:base.copyWith(
        filledButtonTheme:FilledButtonThemeData(style:style.copyWith(textStyle:WidgetStatePropertyAll(label.copyWith(fontFamily:'Onest')))),
      ),home:NetworkRoutesScreen(native:native,onOpenSources:(){}));
    })));
    await tester.pumpAndSettle();
    Future<void> capture(String name)async{
      if(!shots)return;
      await tester.runAsync(()async{
        final image=await (boundary.currentContext!.findRenderObject() as RenderRepaintBoundary).toImage(pixelRatio:2);
        final bytes=await image.toByteData(format:ui.ImageByteFormat.png);
        File('build/$name.png').writeAsBytesSync(bytes!.buffer.asUint8List());image.dispose();
      });
    }
    await capture('network-search');
    final q=find.byKey(const ValueKey('scoped-query'));await visible(tester,q);
    await tester.enterText(q,'Big Buck Bunny');await tester.pumpAndSettle();
    await tap(tester,find.text('Проверить поиск'));await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
    expect(find.textContaining('Найдено: 0'),findsOneWidget);
    await capture('network-search-result');
    expect(find.text('Другой способ подключения'),findsNothing);
    fixture='timeout';
    await tap(tester,find.text('Проверить поиск'));await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
    expect(find.textContaining('Нет ответа источника'),findsOneWidget);
    await visible(tester,find.text('Другой способ подключения'));
    await capture('network-search-timeout');
    fixture='success';
    await tap(tester,find.text('Проверить поиск'));await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
    expect(find.textContaining('Найдено: 12'),findsOneWidget);
    expect(find.textContaining('Из них с готовой ссылкой: 8'),findsOneWidget);
    expect(find.textContaining('Воспроизведение ещё не проверено'),findsOneWidget);
    await capture('network-search-success');
    for(final scenario in ['no-sources','disabled','unavailable']){
      fixture=scenario;
      await tester.tap(find.byTooltip('Обновить состояние'));await tester.pumpAndSettle();
      tester.widget<ListView>(find.byType(ListView)).controller!.jumpTo(0);await tester.pumpAndSettle();
      expect(find.text('Настройки поиска'),findsOneWidget);
      expect(find.text('Проверить поиск'),findsNothing);
      expect(find.byType(DropdownButtonFormField<int>),findsNothing);
      expect(find.text('Подключение'),findsNothing);
      if(scenario=='no-sources'){
        expect(find.textContaining('Нет включённых источников'),findsOneWidget);
        expect(find.text('Сервис поиска · Нет источников'),findsOneWidget);
        expect(find.text('Сервис поиска · Служба отвечает'),findsNothing);
      }
      if(scenario=='disabled')expect(find.text('Сервис поиска · Выключен'),findsOneWidget);
      if(scenario=='unavailable')expect(find.textContaining('Готовность сервера не подтверждена'),findsOneWidget);
      await capture('network-search-$scenario');
    }
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });
}
