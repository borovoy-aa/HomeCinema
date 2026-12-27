import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/domain.dart';
import 'package:homecinema/main.dart';
import 'package:homecinema/setup_journey.dart';
import 'package:material_ui/material_ui.dart';

const tv = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';

SetupJourney model(Map state, {bool fresh = true, String? id = tv, String? client}) =>
    viewingJourney(state:state, config:{...defaults(),'managedParser':true},
        fresh:fresh, tvId:id, clientStatus:client);

void main() {
  test('Readiness distinguishes current server, saved TV, recent response and current profile', () {
    final linked = {
      'ready':true, 'linked.$tv':true, 'seen.$tv':4, 'ack.$tv':'1:ok',
      'onlineReady':true,
    };
    final stale=model(linked,fresh:false);
    expect(stale.next, SetupNext.refresh);
    expect(stale.steps.take(4).every((s)=>s.mark==SetupMark.unknown),true);
    expect(stale.steps.last.mark,SetupMark.unchecked);
    expect(model({'ready':false,'active':true}).next,SetupNext.server);
    expect(model({'ready':false,'active':true}).steps.first.mark,SetupMark.waiting);
    expect(model({'ready':true},id:null).next,SetupNext.television);
    expect(model({'ready':true}).steps[1].mark,SetupMark.attention);
    expect(model({...linked,'seen.$tv':-1}).next,SetupNext.television);
    expect(model({...linked,'seen.$tv':151}).steps[2].mark,SetupMark.waiting);
    expect(model(linked,client:'absent').next,SetupNext.television);
    expect(model(linked,client:'outdated').next,SetupNext.television);
    final old=model({...linked,'ack.$tv':'0:ok'});
    expect(old.next,SetupNext.profile);
    expect(old.steps[2].mark,SetupMark.waiting);
    final error=model({...linked,'ack.$tv':'1:error'});
    expect(error.next,SetupNext.profile);
    expect(error.steps[2].mark,SetupMark.attention);
    final good=model(linked);
    expect(good.next,SetupNext.playback);
    expect(good.steps.map((s)=>s.mark),
        [SetupMark.ready,SetupMark.ready,SetupMark.ready,SetupMark.ready,SetupMark.unchecked]);
  });

  test('Source APIs are only route readiness; search needs both local services and configured indexers', () {
    final connected={'ready':true,'linked.$tv':true,'seen.$tv':1,'ack.$tv':'1:ok'};
    final empty=model({...connected,'parserReady':true,'torrReady':true,'indexersEnabled':0});
    expect(empty.next,SetupNext.sources);
    expect(empty.sourcesReady,false);
    expect(model({...connected,'parserReady':true,'torrReady':true,'indexersEnabled':-1}).sourcesReady,false);
    expect(model({...connected,'parserReady':true,'torrReady':false,'indexersEnabled':2}).sourcesReady,false);
    expect(model({...connected,'parserReady':false,'torrReady':true,'indexersEnabled':2}).sourcesReady,false);
    final search=model({...connected,'parserReady':true,'torrReady':true,'indexersEnabled':2});
    expect(search.next,SetupNext.playback);
    expect(search.steps[3].detail,contains('Доступность фильма не проверялась'));
    expect(search.steps.last.mark,SetupMark.unchecked);
    expect(model({...connected,'onlineReady':true}).sourcesReady,true);
    expect(model({...connected,'onlineProbeBusy':true}).sourcesReady,false);
  });

  testWidgets('First-run guide navigates to server without starting anything on a narrow screen', (tester) async {
    tester.view.physicalSize=const Size(360,740);
    tester.view.devicePixelRatio=1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    final calls=<String>[], storage=<String,String>{'config':jsonEncode(defaults())};
    final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call) async {
      calls.add(call.method);
      switch(call.method){
        case 'load':return storage[call.arguments['key']]??'';
        case 'save':storage[call.arguments['key']]=call.arguments['value'];return true;
        case 'state':return {'ready':false,'active':false};
        case 'metrics':return {'ramFreeMb':1800,'ramTotalMb':4096};
        default:return null;
      }
    });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('omni:television')));await tester.pumpAndSettle();
    expect(find.text('Настроить сервер'),findsOneWidget);
    expect(find.text('Найти телевизор'),findsOneWidget);
    expect(find.text('Добавить по IP'),findsOneWidget);
    final guide=find.byKey(const ValueKey('viewing-journey'));
    await tester.scrollUntilVisible(guide,150,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(guide);await tester.pumpAndSettle();
    if(guide.hitTestable().evaluate().isEmpty){
      await tester.drag(find.byType(Scrollable).first,const Offset(0,-180));
      await tester.pumpAndSettle();
    }
    expect(guide.hitTestable(),findsOneWidget);
    await tester.tap(guide);await tester.pumpAndSettle();
    expect(find.text('Проверить готовность просмотра'),findsWidgets);
    expect(find.text('Сервер на телефоне'),findsOneWidget);
    final playback=find.text('Воспроизведение');
    await tester.scrollUntilVisible(playback,150,scrollable:find.byType(Scrollable).last);
    expect(find.text('Не проверено'),findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('setup-guide-next')));
    await tester.pumpAndSettle();
    expect(find.text('Запустить сервер'),findsOneWidget);
    expect(calls.where((s)=>['start','stop','discover','deploy','checkTv','startOnlineProbe','sourceCatalog'].contains(s)),isEmpty);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('Confirmed TV with no source route gets direct settings link, not automatic start', (tester) async {
    tester.view.physicalSize=const Size(360,740);
    tester.view.devicePixelRatio=1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    final calls=<String>[], storage=<String,String>{
      'config':jsonEncode({...defaults(),'managedParser':true}),
      'tvs':jsonEncode([{'name':'TCL Demo','host':'192.168.0.7','port':5555,'id':tv,'installed':true}]),
    };
    bool online=false;
    final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call) async {
      calls.add(call.method);
      switch(call.method){
        case 'load':return storage[call.arguments['key']]??'';
        case 'save':storage[call.arguments['key']]=call.arguments['value'];return true;
        case 'state':return {'ready':true,'active':true,'torrReady':true,'parserReady':true,
            'indexersEnabled':0,'onlineReady':online,
            'linked.$tv':true,'seen.$tv':1,'ack.$tv':'1:ok'};
        case 'metrics':return {'ramFreeMb':1800,'ramTotalMb':4096};
        default:return null;
      }
    });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('omni:television')));await tester.pumpAndSettle();
    final source=find.text('Настроить источники');
    if(source.hitTestable().evaluate().isEmpty) await tester.scrollUntilVisible(source,150,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(source);await tester.pumpAndSettle();
    if(source.hitTestable().evaluate().isEmpty){
      await tester.drag(find.byType(Scrollable).first,const Offset(0,-180));
      await tester.pumpAndSettle();
    }
    expect(source.hitTestable(),findsOneWidget);
    await tester.tap(source);await tester.pumpAndSettle();
    expect(find.text('Назад к телевизорам'),findsOneWidget);
    expect(find.text('Источники'),findsOneWidget);
    expect(calls.where((s)=>['start','stop','discover','deploy','checkTv','startOnlineProbe','sourceCatalog'].contains(s)),isEmpty);
    online=true;
    await tester.tap(find.byKey(const ValueKey('omni:television')));await tester.pumpAndSettle();
    await tester.pump(const Duration(seconds:16));await tester.pumpAndSettle();
    expect(find.text('Открыть пульт'),findsOneWidget);
    expect(find.text('Расширения для этого ТВ'),findsOneWidget);
    expect(find.text('Настроить источники'),findsNothing);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('Guide refuses to run a different action when a fresh state arrives', (tester) async {
    final calls=<String>[];
    bool ready=false;
    final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call) async {
      calls.add(call.method);
      switch(call.method){
        case 'load':return '';
        case 'state':return {'ready':ready,'active':ready};
        case 'metrics':return {};
        default:return true;
      }
    });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('omni:television')));await tester.pumpAndSettle();
    final guide=find.byKey(const ValueKey('viewing-journey'));
    await tester.scrollUntilVisible(guide,150,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(guide);await tester.pumpAndSettle();
    if(guide.hitTestable().evaluate().isEmpty){
      await tester.drag(find.byType(Scrollable).first,const Offset(0,-180));
      await tester.pumpAndSettle();
    }
    expect(guide.hitTestable(),findsOneWidget);
    await tester.tap(guide);await tester.pumpAndSettle();
    ready=true;
    await tester.pump(const Duration(seconds:16));await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('setup-guide-next')));await tester.pumpAndSettle();
    expect(find.text('Состояние изменилось. Проверьте следующий шаг ещё раз.'),findsOneWidget);
    expect(calls.where((s)=>['start','stop','discover','deploy','checkTv'].contains(s)),isEmpty);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });
}
