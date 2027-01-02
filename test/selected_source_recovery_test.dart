import 'dart:async';
import 'dart:convert';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:homecinema/ui/torrent_cinema.dart';

void main(){
  const native=MethodChannel('selected-source-recovery-fixture');
  const film='Synthetic fixture';
  for(final mode in ['cancel','ready','empty','rate','service','group','auth','pause','timeout','bad_projection','resolver_limit','network','late_network','background','ambiguous','no_offer','existing','stale_lease']){
    testWidgets('Alternate independent source: $mode',(t)async{
      t.view.physicalSize=const Size(320,680);
      t.view.devicePixelRatio=1;
      t.platformDispatcher.textScaleFactorTestValue=1.5;
      addTearDown(t.view.resetPhysicalSize);
      addTearDown(t.view.resetDevicePixelRatio);
      addTearDown(t.platformDispatcher.clearTextScaleFactorTestValue);
      final calls=<MethodCall>[];
      final gate=Completer<String>();
      int stamp=8;
      final bridge=t.binding.defaultBinaryMessenger;
      bridge.setMockMethodCallHandler(native,(call)async{
        calls.add(call);
        switch(call.method){
          case 'torrentOwnerSearch': return {
            'status':mode=='existing'?'ready':'group_failure','searchId':'lease','leaseRemainingMs':120000,
            'items':mode=='existing'?[{'id':'prior','title':'Prior choice','source':'Fixture original'}]:[],
            if(mode!='no_offer')'recoverableSourceIds':[12,12,15,19,-2,'21'],
          };
          case 'torrentOwnerLeaseCurrent': return mode!='stale_lease';
          case 'networkRouteStamp': return stamp;
          case 'sourceCatalog':
            if(mode=='background')return gate.future;
            return jsonEncode([
              {'name':'Fixture independent','installed':true,'enabled':true,'savedSourceId':12,'savedSourceFingerprint':'fp12'},
              if(mode=='ambiguous'){'name':'Duplicate identity','installed':true,'enabled':true,'savedSourceId':12,'savedSourceFingerprint':'other'},
              {'name':'Not advertised','installed':true,'enabled':true,'savedSourceId':13,'savedSourceFingerprint':'fp13'},
              {'name':'Disabled fixture','installed':true,'enabled':false,'savedSourceId':15,'savedSourceFingerprint':'fp15'},
              {'name':'Missing identity','installed':true,'enabled':true,'savedSourceId':19},
            ]);
          case 'torrentOwnerSearchSelected':
            expect(call.arguments['tvId'],'tv');
            expect(call.arguments['clientId'],calls.first.arguments['clientId']);
            expect(call.arguments['searchId'],'lease');
            expect(call.arguments['query'],film);
            expect(call.arguments['savedSourceId'],12);
            expect(call.arguments['savedSourceFingerprint'],'fp12');
            expect(call.arguments['confirmed'],true);
            if(mode=='late_network')stamp++;
            if(mode=='resolver_limit')return {'status':'local_rate_limit','searchId':'lease','leaseRemainingMs':100000,'selectedSourceId':12,'input':4,'skipped':4,'resolverStatus':'local_rate_limit','resolverRetrySeconds':60,'items':[]};
            if(mode=='empty')return {'status':'empty','searchId':'lease','leaseRemainingMs':100000,'selectedSourceId':12,'input':0,'items':[]};
            if(mode=='ready'||mode=='late_network') return {'status':'ready','searchId':'lease','leaseRemainingMs':100000,'selectedSourceId':12,'input':1,'items':[{'id':'independent-result','title':'Approved result','source':'Fixture independent'}]};
            if(mode=='bad_projection')return {'status':'empty','searchId':'wrong','leaseRemainingMs':120000,'selectedSourceId':12,'input':0,'items':[]};
            final status=switch(mode){
              'rate'=>'local_rate_limit','service'=>'local_service_unavailable','group'=>'group_failure',
              'auth'=>'parser_auth','pause'=>'source_backoff',_=>'timeout',
            };
            return {'status':status,if(['rate','service','group'].contains(mode))...{'retryAfterSeconds':60,'retryScope':mode=='group'?'groups':'service'}};
          default:return null;
        }
      });
      addTearDown(()=>bridge.setMockMethodCallHandler(native,null));
      await t.pumpWidget(const MaterialApp(home:TorrentCinemaScreen(native:native,tvId:'tv',tvName:'Fixture TV')));
      await t.enterText(find.byType(TextField),film);
      Future<void> tapVisible(Finder f)async{
        if(f.evaluate().isEmpty)await t.scrollUntilVisible(f,120,scrollable:find.byType(Scrollable).first);
        await t.ensureVisible(f);await t.pumpAndSettle();
        expect(f.hitTestable(),findsOneWidget);
        await t.tap(f);await t.pumpAndSettle();
      }
      int count(String method)=>calls.where((x)=>x.method==method).length;
      await tapVisible(find.text('Найти'));
      expect(count('sourceCatalog'),0);expect(count('torrentOwnerSearchSelected'),0);
      final action=find.text('Искать в другом источнике');
      if(['no_offer','existing'].contains(mode)){
        expect(action,findsNothing);
        if(mode=='existing')expect(find.text('Prior choice'),findsOneWidget);
      }else{
        // Missing explicit action is the baseline product defect, not an accidental timeout.
        expect(action,findsOneWidget);
        await tapVisible(action);
        if(mode=='background'){
          for(final lifecycle in [AppLifecycleState.inactive,AppLifecycleState.hidden,AppLifecycleState.paused,
            AppLifecycleState.hidden,AppLifecycleState.inactive,AppLifecycleState.resumed]){
            t.binding.handleAppLifecycleStateChanged(lifecycle);await t.pump();
          }
          await t.pumpAndSettle();
          gate.complete(jsonEncode([{'name':'Fixture independent','installed':true,'enabled':true,'savedSourceId':12,'savedSourceFingerprint':'fp12'}]));
          await t.pumpAndSettle();
        }else if(!['ambiguous','stale_lease'].contains(mode)){
          expect(find.text('Выберите другой источник'),findsOneWidget);
          expect(find.textContaining('Один поисковый запрос «$film»'),findsOneWidget);
          expect(find.textContaining('Not advertised'),findsNothing);
          expect(find.textContaining('Disabled fixture'),findsNothing);
          expect(find.textContaining('Missing identity'),findsNothing);
          expect(count('torrentOwnerSearchSelected'),0);
          final selected=find.byKey(const ValueKey('selected-source-12'));
          if(mode=='cancel'){
            await tapVisible(find.text('Отмена').last);
            expect(action,findsOneWidget);
          }else{
            if(mode=='network')stamp++;
            if(selected.evaluate().isEmpty){
              final list=find.descendant(of:find.byType(AlertDialog),matching:find.byType(Scrollable));
              await t.scrollUntilVisible(selected,100,scrollable:list);
            }
            await t.ensureVisible(selected);await t.pumpAndSettle();
            expect(selected.hitTestable(),findsOneWidget);
            final at=t.getCenter(selected);
            await t.tapAt(at);await t.tapAt(at);await t.pumpAndSettle();
          }
        }
        if(mode=='stale_lease')expect(count('sourceCatalog'),0);
        final dispatched=!['cancel','network','background','ambiguous','stale_lease'].contains(mode);
        expect(count('torrentOwnerSearchSelected'),dispatched?1:0);
        if(dispatched){
          expect(action,findsNothing);
          if(mode=='ready'){expect(find.text('Approved result'),findsOneWidget);}
          else if(mode=='empty'){expect(find.textContaining('Получено 0'),findsOneWidget);}
          else if(mode=='resolver_limit'){
            expect(find.textContaining('Получено 4'),findsOneWidget);
            expect(find.textContaining('60 с.'),findsWidgets);
            expect(find.textContaining('Получено 0'),findsNothing);
          }
          else {
            expect(find.text('Approved result'),findsNothing);
            expect(find.textContaining('Получено 0'),findsNothing);
            expect(find.textContaining('Новый поиск не запускается автоматически'),findsOneWidget);
            if(['rate','service','group'].contains(mode))expect(find.textContaining('60 с.'),findsWidgets);
          }
        }else if(mode!='cancel'){expect(find.textContaining('Fixture independent'),findsNothing);}
      }
      expect(count('torrentOwnerSearch'),1);
      expect(calls.where((x)=>['applyScopedProxy','addSource','torrentOwnerMetadata','personalPlaybackOffer'].contains(x.method)),isEmpty);
      expect(t.takeException(),isNull);
      await t.pumpWidget(const SizedBox.shrink());await t.pumpAndSettle();
    });
  }
}
