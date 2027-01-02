import 'dart:async';
import 'dart:convert';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/main.dart';
import 'package:homecinema/domain.dart';
import 'package:homecinema/ui/torrent_cinema.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  const tv = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
  const query = 'Контрольный фильм';
  for (final (width, scale, code, action) in [
    (320.0, 1.3, 'no_sources', 'Добавить источник'),
    (360.0, 2.0, 'sources_disabled', 'Включить источник'),
    (320.0, 1.3, 'search_error', 'Состояние источников'),
    (320.0, 1.0, 'search_error', 'Состояние источников'),
    (360.0, 1.0, 'search_error', 'Состояние источников'),
    (412.0, 1.0, 'search_error', 'Состояние источников'),
    (360.0, 1.0, 'pause_unknown', 'Обновить состояние'),
    (360.0, 1.0, 'group_failure', 'Показать причины'),
    (360.0, 1.0, 'local_service_unavailable', 'Проверить сервер'),
    (320.0, 1.3, 'local_rate_limit', 'Показать срок ожидания'),
  ]) {
    testWidgets('Real cinema recovery $code at $width / $scale', (tester) async {
      tester.view.physicalSize = Size(width, 720);
      tester.view.devicePixelRatio = 1;
      tester.platformDispatcher.textScaleFactorTestValue = scale;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
      final nested=code=='search_error' && !(width==320 && scale==1.3);
      final calls = <String>[];
      final stored = <String,String>{
        'config': jsonEncode({...defaults(), 'managedParser': true}),
        'deviceScope': jsonEncode({'id': tv, 'global': true}),
        'tvs': jsonEncode([{'id':tv,'name':'Fixture TV','host':'192.0.2.1','port':5555}]),
      };
      var catalog = Completer<String>();
      final messenger = tester.binding.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(native, (c) async {
        calls.add(c.method);
        switch (c.method) {
          case 'load': return stored[c.arguments['key']] ?? '';
          case 'save': stored[c.arguments['key']] = c.arguments['value']; return true;
          case 'state': return {'ready':true,'active':true,'parserReady':true,'torrReady':true,'indexersEnabled':2,'indexersPaused':0};
          case 'sourceCatalog': return catalog.future;
          case 'addSource': return null;
          case 'parserLogin': return '';
          case 'checkSources': return c.arguments['onlyIfReturned'] != true;
          case 'networkReadiness': return {'parser':{'status':'ready'},'sourcesEnabled':2,'sourcesPaused':0};
          case 'networkRouteStamp': return 1;
          case 'scopedProxyStatus': return {'status':'off','sourcesEnabled':2,'sources':[
            {'id':1,'name':'Fixture one','eligible':!nested,'selection':'a','pauseChecked':true},
            {'id':2,'name':'Fixture two','eligible':!nested,'selection':'b','pauseChecked':true}]};
          case 'torrentOwnerSearch':
            expect(c.arguments['tvId'], tv);
            if (code=='search_error' && width==360 && c.arguments['query']=='Новый контрольный фильм') return {'status':'empty'};
            expect(c.arguments['query'], query);
            return {'status':code, if (code=='group_failure') ...{'groups':2,'responded':0},
              if(code=='local_rate_limit') ...{'retryAfterSeconds':40,'retryScope':'service'}};
          default: return null;
        }
      });
      addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
      await tester.pumpWidget(const HomeCinema());
      await tester.pumpAndSettle();
      Future<void> tapVisible(Finder f) async {
        if (f.evaluate().isEmpty) await tester.scrollUntilVisible(f, 140, scrollable:find.byType(Scrollable).first);
        await tester.ensureVisible(f);
        await tester.pumpAndSettle();
        expect(f.hitTestable(),findsOneWidget);
        await tester.tap(f);
        await tester.pumpAndSettle();
      }
      await tester.tap(find.byKey(const ValueKey('omni:cinema')));
      await tester.pumpAndSettle();
      await tapVisible(find.text('Поиск торрентов').first);
      await tester.enterText(find.byType(TextField).first,query);
      await tapVisible(find.text('Найти'));
      final recovery = find.text(action);
      expect(recovery,findsOneWidget);
      await tester.ensureVisible(recovery);
      await tester.pumpAndSettle();
      expect(recovery.hitTestable(),findsOneWidget);
      final atRecovery = calls.length;
      await tester.tap(recovery);
      await tester.pump();
      if(code=='no_sources') {
        await tester.tap(recovery,warnIfMissed:false);
        await tester.pump();
        expect(calls.where((m)=>m=='sourceCatalog').length,1);
        catalog.complete(jsonEncode([{'name':'Fixture source','id':'fixture','installed':false}]));
        await tester.pumpAndSettle();
        expect(find.text('Fixture source'),findsOneWidget);
        await tester.tap(find.text('Закрыть').last);
        await tester.pumpAndSettle();
        expect(find.text(query),findsOneWidget);
        expect(calls.where((m)=>m=='addSource'),isEmpty);
        await tapVisible(recovery);
        await tester.ensureVisible(find.text('Fixture source'));
        await tester.pumpAndSettle();
        expect(find.text('Fixture source').hitTestable(),findsOneWidget);
        await tester.tap(find.text('Fixture source'));
        await tester.pumpAndSettle();
        expect(calls.where((m)=>m=='addSource'),hasLength(1));
      } else if(code=='sources_disabled') {
        await tester.pumpAndSettle();
        expect(find.text('Включить источник в Prowlarr'),findsOneWidget);
        expect(find.textContaining('Включите Enable'),findsOneWidget);
        await tester.tap(find.text('Отмена').last);
        await tester.pumpAndSettle();
        expect(calls.where((m)=>m=='openParser'),isEmpty);
        await tapVisible(recovery);
        await tester.tap(find.text('Открыть настройки').last);
        await tester.pumpAndSettle();
        expect(calls.where((m)=>m=='openParser'),hasLength(1));
      }
      await tester.pumpAndSettle();
      if(code=='search_error') {
        expect(find.textContaining('Предыдущий поиск фильма не завершён'),findsOneWidget);
        expect(calls.where((m)=>m=='scopedProxySearchCheck'),isEmpty);
        await tester.binding.handlePopRoute();
        await tester.pumpAndSettle();
      }
      if(code=='pause_unknown' || code=='local_service_unavailable') {
        expect(calls.skip(atRecovery).where((m)=>m=='checkSources').length,1);
        expect(find.textContaining(code=='pause_unknown'?'На паузе: 0 из 2':'Сервис поиска отвечает'),findsOneWidget);
      }
      if(code=='group_failure') expect(find.textContaining('Ответили групп: 0 из 2'),findsOneWidget);
      if(code=='local_rate_limit') expect(find.textContaining('локального сервиса'),findsWidgets);
      expect(calls.where((m)=>m=='torrentOwnerSearch').length,1);
      expect(calls.where((m)=>['scopedProxySearchCheck','autoSelectConnection','autoAddSource'].contains(m)),isEmpty);
      expect(find.text(query),findsOneWidget);
      expect(find.textContaining('Выбранный ТВ: Fixture TV'),findsOneWidget);
      expect(tester.takeException(),isNull);
      if(code=='no_sources') {
        catalog = Completer<String>();
        await tester.tap(recovery);
        await tester.pump();
        await tester.binding.handlePopRoute();
        await tester.pumpAndSettle();
        catalog.complete(jsonEncode([{'name':'Must not appear','id':'b','installed':false}]));
        await tester.pumpAndSettle();
        expect(find.text('Must not appear'),findsNothing);
        expect(calls.where((m)=>m=='addSource'),hasLength(1));
      }
      if(nested) {
        await tapVisible(recovery);
        final settings=find.text('Настройки поиска');
        await tapVisible(settings);
        expect(calls.where((m)=>m=='sourceCatalog'),hasLength(1));
        if(width==360) {
          await tester.enterText(find.byType(TextField).first,'Новый контрольный фильм');
          await tapVisible(find.text('Найти'));
          expect(calls.where((m)=>m=='torrentOwnerSearch'),hasLength(2));
        } else if(width==412) {
          for(final lifecycle in [AppLifecycleState.inactive,AppLifecycleState.hidden,AppLifecycleState.paused,
            AppLifecycleState.hidden,AppLifecycleState.inactive,AppLifecycleState.resumed]){
            tester.binding.handleAppLifecycleStateChanged(lifecycle);
            await tester.pump();
          }
          await tester.pumpAndSettle();
          expect(find.text(query),findsOneWidget);
        }
        final name=width==320?'Current catalog':'Must not appear';
        catalog.complete(jsonEncode([{'name':name,'id':'b','installed':false}]));
        await tester.pumpAndSettle();
        if(width==320) {
          expect(find.text(name),findsOneWidget);
          await tester.tap(find.text('Закрыть').last);
          await tester.pumpAndSettle();
        } else {
          expect(find.text('Must not appear'),findsNothing);
        }
        expect(find.text(width==360?'Новый контрольный фильм':query),findsOneWidget);
        expect(calls.where((m)=>m=='addSource'),isEmpty);
      }
      await tester.pumpWidget(const SizedBox.shrink());
    });
  }
  testWidgets('A late explicit refresh cannot publish to another television', (t) async {
    final gate=Completer<bool>();
    final reads=<String>[];
    t.binding.defaultBinaryMessenger.setMockMethodCallHandler(native,(call)async{
      reads.add(call.method);
      if(call.method=='torrentOwnerSearch')return {'status':'pause_unknown'};
      if(call.method=='networkRouteStamp')return 1;
      if(call.method=='checkSources')return gate.future;
      return null;
    });
    addTearDown(()=>t.binding.defaultBinaryMessenger.setMockMethodCallHandler(native,null));
    Widget screen(String id)=>MaterialApp(home:TorrentCinemaScreen(native:native,tvId:id,tvName:id));
    await t.pumpWidget(screen('first'));
    await t.enterText(find.byType(TextField),query);
    await t.tap(find.text('Найти')); await t.pumpAndSettle();
    await t.tap(find.text('Обновить состояние')); await t.pump();
    expect(reads.where((m)=>m=='checkSources'),hasLength(1));
    await t.pumpWidget(screen('second'));await t.pump();
    gate.complete(true);await t.pumpAndSettle();
    expect(reads.where((m)=>m=='networkReadiness'),isEmpty);
    expect(reads.where((m)=>m=='torrentOwnerSearch'),hasLength(1));
    expect(find.textContaining('Выбранный ТВ: second'),findsOneWidget);
    expect(find.textContaining('На паузе:'),findsNothing);
    expect(t.takeException(),isNull);
  });
}
