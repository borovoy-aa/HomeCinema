import 'dart:async';
import 'dart:convert';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/main.dart';
import 'package:homecinema/domain.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  const tv = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
  const query = 'Контрольный фильм';
  const chooser = 'Добавить источник';
  for(final mode in ['cancel','responded','unconfirmed','stale']) {
    testWidgets('Saved alternate TLS-only action $mode', (t) async {
      t.view.physicalSize=const Size(360,780);
      t.view.devicePixelRatio=1;
      addTearDown(t.view.resetPhysicalSize);
      addTearDown(t.view.resetDevicePixelRatio);
      final calls=<String>[];
      final stored=<String,String>{
        'config':jsonEncode({...defaults(),'managedParser':true}),
        'deviceScope':jsonEncode({'id':tv,'global':true}),
        'tvs':jsonEncode([{'id':tv,'name':'Fixture TV','host':'192.0.2.1','port':5555}]),
      };
      final gate=Completer<Map<String,dynamic>>();
      final messenger=t.binding.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(native,(call)async{
        calls.add(call.method);
        switch(call.method){
          case 'load':return stored[call.arguments['key']]??'';
          case 'save':stored[call.arguments['key']]=call.arguments['value'];return true;
          case 'state':return {'ready':true,'active':true,'parserReady':true,'torrReady':true,'indexersEnabled':2,'indexersPaused':0};
          case 'networkRouteStamp':return 1;
          case 'checkSources':return false;
          case 'networkReadiness':return {'parser':{'status':'ready'},'sourcesEnabled':2,'sourcesPaused':0};
          case 'torrentOwnerSearch':
            expect(call.arguments['tvId'],tv);
            expect(call.arguments['query'],query);
            return {'status':'no_sources'};
          case 'sourceCatalog':return jsonEncode([
            {'id':'fixture-a','name':'TLS fixture','installed':true,'enabled':true,
             'savedSourceId':7,'alternateTlsSelection':'bound-fixture','alternatePrimaryHost':'primary.example.invalid',
             'alternateTlsHost':'reserve.example.invalid','alternateSearchSupported':false},
            {'id':'fixture-b','name':'Other fixture','installed':false},
            {'id':'fixture-c','name':'Legacy fixture','installed':true,'enabled':true,'reserveSourceId':8,'reserveSelection':'strict-fixture'},
          ]);
          case 'diagnoseSavedAlternate':
            expect(call.arguments,{'sourceId':7,'selection':'bound-fixture','confirmed':true});
            return gate.future;
          default:return null;
        }
      });
      addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
      await t.pumpWidget(const HomeCinema());
      await t.pumpAndSettle();
      Future<void> tap(Finder f)async{
        if(f.evaluate().isEmpty)await t.scrollUntilVisible(f,140,scrollable:find.byType(Scrollable).first);
        await t.ensureVisible(f);await t.pumpAndSettle();
        expect(f.hitTestable(),findsOneWidget);
        await t.tap(f);await t.pumpAndSettle();
      }
      await tap(find.byKey(const ValueKey('omni:cinema')));
      await tap(find.text('Поиск торрентов').first);
      await t.enterText(find.byType(TextField).first,query);
      await tap(find.text('Найти'));
      await tap(find.text(chooser));
      expect(find.text('Включён · проверить резерв'),findsOneWidget);
      expect(t.widget<ListTile>(find.widgetWithText(ListTile,'TLS fixture')).enabled,isTrue);
      await tap(find.text('TLS fixture'));
      expect(calls.where((m)=>m=='diagnoseSavedAlternate'),isEmpty);
      expect(find.text('Проверить адрес резерва?'),findsOneWidget);
      expect(find.textContaining('primary.example.invalid'),findsWidgets);
      expect(find.textContaining('reserve.example.invalid'),findsWidgets);
      expect(find.textContaining('без названия фильма'),findsOneWidget);
      expect(find.textContaining('без HTTP'),findsOneWidget);
      expect(find.textContaining('не изменятся'),findsOneWidget);
      if(mode=='cancel'){
        await tap(find.text('Отмена').last);
        expect(calls.where((m)=>m=='diagnoseSavedAlternate'),isEmpty);
      }else{
        final confirm=t.getCenter(find.text('Проверить TLS').last);
        await t.tapAt(confirm);await t.tapAt(confirm);await t.pumpAndSettle();
        expect(calls.where((m)=>m=='diagnoseSavedAlternate'),hasLength(1));
        if(mode=='stale'){
          await t.binding.handlePopRoute();await t.pumpAndSettle();
        }
        gate.complete({'addressResponded':mode!='unconfirmed','tested':false,
          'searchVerified':false,'alternateSearchSupported':false,
          'message':'Untrusted detail must not grant readiness'});
        await t.pumpAndSettle();
        if(mode=='stale'){
          expect(find.text('Адрес отвечает. Поиск через него недоступен'),findsNothing);
        }else{
          expect(find.text(mode=='responded'?'Адрес отвечает. Поиск через него недоступен':'Ответ адреса не подтверждён'),findsOneWidget);
          expect(find.text('Резервный адрес проверен'),findsNothing);
          expect(find.text('Открыть Prowlarr'),findsNothing);
          final next=t.getCenter(find.text('Выбрать другой источник'));
          await t.tapAt(next);await t.tapAt(next);await t.pumpAndSettle();
          expect(calls.where((m)=>m=='sourceCatalog'),hasLength(2));
          await tap(find.text('Закрыть').last);
        }
      }
      expect(calls.where((m)=>m=='torrentOwnerSearch'),hasLength(1));
      expect(calls.where((m)=>['testSourceDraft','autoAddSource','addSource','scopedProxySearchCheck','openParser','autoSelectConnection'].contains(m)),isEmpty);
      if(mode!='stale'){
        expect(find.text(query),findsOneWidget);
        expect(find.textContaining('Выбранный ТВ: Fixture TV'),findsOneWidget);
      }
      expect(t.takeException(),isNull);
      await t.pumpWidget(const SizedBox.shrink());
    });
  }
}
