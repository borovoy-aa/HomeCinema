import 'dart:io';
import 'dart:ui' as ui;
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:homecinema/main.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:homecinema/viewing_check.dart';
import 'package:homecinema/ui/viewing_check.dart';

Map<String,Object?> snapshot({int epoch=2,int revision=5,int gateway=7,int? localId,String localState='presented',
    int total=3,int enabled=3,int paused=0,bool online=true,bool ready=true,bool linked=true,bool recent=true,String profile='confirmed'})=>{
  'schemaVersion':1,'status':'ok','networkEpoch':epoch,'profileRevision':revision,'gatewayGeneration':gateway,
  'checkedAt':1798310400000,'phoneVersion':'0.2.0-alpha.23','phoneCode':30,'tvCode':30,
  'serverReady':ready,'serverActive':ready,'parserEnabled':true,'parserReady':true,'torrentReady':true,'onlineReady':online,
  'sourcesTotal':total,'sourcesEnabled':enabled,'sourcesPaused':paused,'linked':linked,'tvRecent':recent,'profileState':profile,
  if(localId!=null)'localPlayback':{'schemaVersion':1,'attemptId':localId,'status':localState,'height':1080,
    'token':'must-not-leak','url':'https://secret.invalid/private'},
  'connection':'192.168.3.4','query':'private title',
};
void main(){
  test('read-only stages distinguish absent TV, stale profile, empty/disabled/unknown/paused sources',(){
    final m=ViewingCheckModel();
    void read(Map<String,Object?> s){expect(m.accept(m.beginRead(),s),true);}
    read(snapshot());expect(m.next(selected:false).action,ViewingAction.chooseTv);
    read(snapshot(ready:false));expect(m.next(selected:true).action,ViewingAction.server);
    read(snapshot(recent:false));expect(m.next(selected:true).title,'Нет свежей связи с ТВ');
    read(snapshot(profile:'stale'));expect(m.next(selected:true).title,'Настройки ещё не применены');
    read(snapshot(total:0,enabled:0));expect(m.next(selected:true).title,'Нет источников поиска');
    read(snapshot(total:3,enabled:0));expect(m.next(selected:true).title,'Источники выключены');
    read(snapshot(total:-1,enabled:-1,paused:-1));expect(m.next(selected:true).title,'Не удалось проверить источники');
    read(snapshot(paused:-1));expect(m.next(selected:true).action,ViewingAction.refresh);
    read(snapshot(paused:3));expect(m.next(selected:true).title,'Все источники на паузе');
    m.select(ViewingMode.sample);expect(m.next(selected:true).action,ViewingAction.localSample); // independent of source failures
    m.select(ViewingMode.online);expect(m.next(selected:true).title,'Онлайн-служба отвечает');
    expect(m.report(selected:true),contains('Внешний основной кадр: нет подтверждения'));
  });
  test('new local result only; cancellation, duplicate old answer, scope change, report allowlist',(){
    final m=ViewingCheckModel()..select(ViewingMode.sample);
    final a=m.beginRead(),b=m.beginRead();
    expect(m.accept(a,snapshot(localId:1)),false);
    expect(m.accept(b,snapshot(localId:2)),true);
    expect(m.accept(b,snapshot(localId:99)),false);
    expect(m.beginSample(selected:true),true);
    expect(m.sampleState,'unknown');
    expect(m.accept(m.beginRead(),snapshot(localId:2)),true);expect(m.sampleState,'unknown');
    m.accept(m.beginRead(),snapshot(localId:3,localState:'decoded'));expect(m.sampleState,'decoded');
    expect(m.next(selected:true).title,'Кадры декодированы');
    m.accept(m.beginRead(),snapshot(localId:3));expect(m.sampleState,'decoded');
    expect(m.beginSample(selected:true),true);m.accept(m.beginRead(),snapshot(localId:4));expect(m.sampleState,'presented');
    final report=m.report(selected:true);
    for(final secret in ['must-not-leak','https://','192.168','private title'])expect(report,isNot(contains(secret)));
    m.expire();expect(m.sampleState,'unknown');
    m.accept(m.beginRead(),snapshot(localId:4));expect(m.sampleState,'presented');
    m.accept(m.beginRead(),snapshot(localId:9));expect(m.sampleState,'stale');
    m.accept(m.beginRead(),snapshot(epoch:3,localId:4));expect(m.contextChanged,true);expect(m.sampleActive,false);
    expect(m.sampleState,'unknown');
    m.beginSample(selected:true);m.accept(m.beginRead(),snapshot(epoch:3,revision:6,localId:5));expect(m.sampleActive,false);
    m.beginSample(selected:true);m.accept(m.beginRead(),snapshot(epoch:3,revision:6,gateway:8,localId:6));expect(m.sampleActive,false);
    final late=m.beginRead();m.invalidate();expect(m.accept(late,snapshot()),false);expect(m.fresh,false);
  });
  test('online uses only a new scoped player attempt; external display is never certified',(){
    final m=ViewingCheckModel()..select(ViewingMode.online);
    Map<String,Object?> online(int id,String status,{int epoch=2})=>{...snapshot(epoch:epoch),'contentPlayback':{
      'attemptId':id,'status':status,'format':2,'stageMask':15,'frames':2,'width':1920,'height':1080,'elapsedMs':1200,
      'url':'https://secret.invalid',
    }};
    m.accept(m.beginRead(),online(4,'player_frames'));expect(m.beginOnline(selected:true),true);
    expect(m.onlineState,'unknown');m.accept(m.beginRead(),online(4,'player_frames'));expect(m.onlineState,'unknown');
    m.accept(m.beginRead(),online(5,'checking'));expect(m.onlineState,'checking');
    m.accept(m.beginRead(),online(5,'player_frames'));expect(m.next(selected:true).title,'Плеер сообщил о кадрах');
    expect(m.onlineStage(4),true);expect(m.observed('height'),1080);
    expect(m.report(selected:true),contains('Внешний основной кадр: нет подтверждения'));
    expect(m.report(selected:true),isNot(contains('https://')));
    m.accept(m.beginRead(),online(6,'player_frames',epoch:7));expect(m.onlineActive,false);
  });
  test('search evidence accepts only explicit fresh scoped counts; no secrets or fake success',(){
    final m=ViewingCheckModel();
    final now=DateTime.now();
    Map<String,dynamic> result({int count=12,int inline=0,int epoch=2,int source=1,String status='ok',DateTime? at})=>{
      'status':status,'sourceId':source,'mode':'direct','count':count,'inlineCount':inline,
      'elapsedMs':340,'_stamp':epoch,'_checkedAt':at??now,'url':'https://secret.invalid','query':'private title',
    };
    ViewingSearchEvidence? evidence(Map raw)=>ViewingSearchEvidence.from(raw,source:1,route:'direct',epoch:2,now:now);
    expect(evidence(result(source:2)),isNull);
    expect(evidence(result(epoch:3)),isNull);
    expect(evidence(result(inline:13)),isNull);
    expect(evidence(result(count:0)),isNull);
    expect(evidence(result(at:now.subtract(const Duration(seconds:61)))),isNull);
    expect(evidence(result(count:0,inline:0,status:'empty'))?.status,'empty');
    final pause=evidence({'status':'backoff','mode':'direct','sourceId':1,'elapsedMs':22,'retryAfterSeconds':80,'_stamp':2,'_checkedAt':now});
    expect(pause?.pauseAt(now.add(const Duration(seconds:10))),70);
    final failure=evidence({'status':'pause_unknown','mode':'direct','sourceId':1,'elapsedMs':22,
      'searchDispatched':false,'_stamp':2,'_checkedAt':now,'url':'https://secret.invalid'});
    expect(failure?.sourceSummary,'Пауза неизвестна · запрос не отправлен');
    expect(failure?.count,-1);
    expect(evidence({...result(),'status':'local_service_unavailable'}),isNull);
    final localError=evidence({'status':'local_service_unavailable','mode':'direct','sourceId':1,'elapsedMs':22,
      '_stamp':2,'_checkedAt':now,'localHttpStatus':503});
    expect(localError?.sourceSummary,'Локальный API не подтвердил запрос');

    expect(evidence({...result(),'mode':'external'}),isNull);
    m.accept(m.beginRead(),snapshot());
    final ticket=m.beginSearch(selected:true)!;
    m.accept(m.beginRead(),snapshot());
    expect(m.acceptSearch(ticket,evidence(result())),true);
    expect(m.next(selected:true).title,'Найдено 12. Пока нечего открыть');
    expect(m.report(selected:true),contains('готовых уникальных ссылок: 0'));
    expect(m.report(selected:true),isNot(contains('https://')));
    expect(m.acceptSearch(ticket,evidence(result(inline:3))),false);
    final second=m.beginSearch(selected:true)!;
    m.accept(m.beginRead(),snapshot(epoch:3));
    expect(m.acceptSearch(second,evidence(result(inline:3))),false);
    expect(m.searchEvidence,isNull);
    m.accept(m.beginRead(),snapshot());
    final third=m.beginSearch(selected:true)!;
    m.invalidate();m.accept(m.beginRead(),snapshot());
    expect(m.acceptSearch(third,evidence(result())),false);
    final fourth=m.beginSearch(selected:true)!;
    m.accept(m.beginRead(),snapshot());
    expect(m.acceptSearch(fourth,evidence(result(inline:4))),true);
    expect(m.next(selected:true).title,'Найдено: 12');
    m.select(ViewingMode.online);m.select(ViewingMode.torrents);
    expect(m.searchEvidence,isNull);
  });
  testWidgets('search returns to same viewing screen after consent and local-only recheck', (tester) async {
    tester.view.physicalSize=const Size(360,900);tester.view.devicePixelRatio=1;
    addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
    const channel=MethodChannel('node01/viewing-search');
    final calls=<MethodCall>[];
    final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(channel,(call)async{
      calls.add(call);
      switch(call.method){
        case 'viewingCheckSnapshot':return snapshot();
        case 'networkRouteStamp':return 2;
        case 'networkReadiness':return {'hub':{'status':'ready'},'guest':{'status':'ready'},'parser':{'status':'ready'},'torrent':{'status':'ready'},'sourcesEnabled':1};
        case 'scopedProxyStatus':return {'status':'off','sourcesEnabled':1,'sources':[{'id':1,'name':'Тестовый источник','eligible':true,'selection':'fixture-token'}]};
        case 'scopedProxySearchCheck':return {'status':'ok','mode':'direct','sourceId':1,'count':12,'inlineCount':0,'elapsedMs':340};
        default:return null;
      }
    });
    addTearDown(()=>messenger.setMockMethodCallHandler(channel,null));
    await tester.pumpWidget(const MaterialApp(home:ViewingCheckScreen(native:channel,tvId:'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',tvName:'TCL')));
    await tester.pumpAndSettle();
    Future<void> tapVisible(Finder f)async{
      if(f.evaluate().isEmpty)await tester.scrollUntilVisible(f,120,scrollable:find.byType(Scrollable).first);
      await tester.ensureVisible(f);await tester.pumpAndSettle();
      expect(f.hitTestable(),findsOneWidget);await tester.tap(f);await tester.pumpAndSettle();
    }
    await tapVisible(find.text('Проверить поиск'));
    expect(find.text('Поиск'),findsOneWidget);
    expect(calls.where((c)=>c.method=='scopedProxySearchCheck'),isEmpty);
    await tapVisible(find.text('Проверить поиск'));
    expect(calls.where((c)=>c.method=='scopedProxySearchCheck'),isEmpty);
    await tester.tap(find.text('Проверить'));await tester.pumpAndSettle();
    expect(calls.where((c)=>c.method=='scopedProxySearchCheck').length,1);
    await tapVisible(find.text('Вернуться с результатом'));
    expect(find.text('Проверить просмотр'),findsOneWidget);
    expect(find.text('Найдено 12. Пока нечего открыть'),findsOneWidget);
    expect(calls.where((c)=>c.method=='viewingCheckSnapshot').length,2);
    expect(calls.where((c)=>c.method=='scopedProxySearchCheck').length,1);
    expect(calls.where((c)=>c.method=='autoSelectConnection'||c.method=='p2pMeasure'),isEmpty);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  for(final changed in [false,true]) {
    testWidgets('batch returns bounded partial count-only result; changed identity=$changed',(tester)async{
      tester.view.physicalSize=const Size(320,640);tester.view.devicePixelRatio=1;
      addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
      const channel=MethodChannel('node01/viewing-batch');
      final calls=<MethodCall>[];int statusReads=0;
      final messenger=tester.binding.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(channel,(call)async{
        calls.add(call);
        switch(call.method){
          case 'viewingCheckSnapshot':return snapshot();
          case 'networkRouteStamp':return 2;
          case 'networkReadiness':return {'hub':{'status':'ready'},'guest':{'status':'ready'},'parser':{'status':'ready'},'torrent':{'status':'ready'},'sourcesEnabled':3};
          case 'scopedProxyStatus':
            statusReads++;
            return {'status':'off','sourcesEnabled':3,'sources':[for(var id=1;id<=3;id++)
              {'id':id,'name':'Тест №$id','eligible':true,'selection':changed&&statusReads>1&&id==1?'new-token':'secret-token-$id'}]};
          case 'scopedProxySearchCheck':
            final id=call.arguments['sourceId'];
            return id==1?{'status':'ok','mode':'direct','sourceId':id,'count':12,'inlineCount':3,'elapsedMs':340}:
              {'status':'error','mode':'direct','sourceId':id,'elapsedMs':120};
          default:return null;
        }
      });
      addTearDown(()=>messenger.setMockMethodCallHandler(channel,null));
      await tester.pumpWidget(MaterialApp(builder:(c,child)=>MediaQuery(data:MediaQuery.of(c).copyWith(textScaler:TextScaler.linear(1.3)),child:child!),
        home:const ViewingCheckScreen(native:channel,tvId:'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',tvName:'TCL')));
      await tester.pumpAndSettle();
      Future<void> tapVisible(Finder f)async{
        if(f.evaluate().isEmpty)await tester.scrollUntilVisible(f,100,scrollable:find.byType(Scrollable).first);
        await tester.ensureVisible(f);await tester.pumpAndSettle();
        expect(f.hitTestable(),findsOneWidget);await tester.tap(f);await tester.pumpAndSettle();
      }
      await tapVisible(find.text('Проверить поиск'));
      await tapVisible(find.text('Проверить несколько источников'));
      for(var id=1;id<=3;id++)await tapVisible(find.widgetWithText(CheckboxListTile,'Тест №$id'));
      await tapVisible(find.text('Проверить выбранные источники'));
      expect(calls.where((c)=>c.method=='scopedProxySearchCheck'),isEmpty);
      await tester.tap(find.text('Проверить выбранные'));await tester.pumpAndSettle();
      final searches=calls.where((c)=>c.method=='scopedProxySearchCheck').toList();
      expect(searches.map((c)=>c.arguments['sourceId']),[1,2]); // unknown error stops the third dispatch
      await tapVisible(find.text('Вернуться с результатами сравнения'));
      expect(calls.where((c)=>c.method=='scopedProxySearchCheck').length,2);
      if(changed){
        expect(find.text('Поиск'),findsOneWidget);
        expect(find.text('Вернуться с результатами сравнения'),findsNothing);
      }else{
        expect(find.text('Проверить просмотр'),findsOneWidget);
        expect(find.text('Источники с готовыми ссылками: 1 из 3'),findsOneWidget);
        await tapVisible(find.text('Поделиться отчётом'));
        final report=tester.widget<SelectableText>(find.byType(SelectableText)).data!;
        expect(report,contains('Сравнение: 2 из 3 источников'));
        expect(report,contains('Источник 1: Найдено: 12 · готовых ссылок: 3'));
        expect(report,contains('Остальные: нет подтверждённого ответа'));
        for(final secret in ['secret-token','new-token','Тест №','Big Buck Bunny'])expect(report,isNot(contains(secret)));
        await tester.tap(find.text('Отмена'));await tester.pumpAndSettle();
      }
      expect(tester.takeException(),isNull);
      await tester.pumpWidget(const SizedBox.shrink());
    });
  }
  test('transfer evidence separates metadata, peers, bytes and ambiguity; scoped result only',(){
    final m=ViewingCheckModel(),now=DateTime.now();
    Map<String,dynamic> transfer({int status=3,int metadata=2,int peers=2,int bytes=100,int stage=2,int preloaded=40,int target=200})=>{
      'label':0,'status':status,'metadataState':metadata,'peers':peers,'bytes':bytes,'elapsedMs':3000,
      'preloadedBytes':preloaded,'preloadTarget':target,'transferState':stage,'hash':'SECRET_HASH','url':'SECRET_URL',
    };
    ViewingTransferEvidence? evidence(Map raw)=>ViewingTransferEvidence.from(raw,now);
    expect(evidence(transfer(status:2))?.title,'Несколько активных раздач');
    expect(evidence(transfer(status:1))?.title,'Нет активной раздачи');
    expect(evidence(transfer(metadata:1,peers:0,bytes:0))?.title,'Ожидаем метаданные');
    expect(evidence(transfer(peers:0,bytes:0))?.title,'За замер нет новых данных · в конце пиров нет');
    expect(evidence(transfer(bytes:0))?.title,'Пиры есть · за замер нет новых данных');
    final buffered=evidence(transfer(bytes:0,peers:0,preloaded:200))!;
    expect(buffered.title,'Предзагрузка набрана · прироста за замер нет');
    expect(buffered.observationNote,contains('это не подтверждает кэш всего файла'));
    expect(buffered.observationNote,contains('не доказывает блокировку'));
    expect(evidence(transfer(metadata:1,peers:0,bytes:20))?.title,'Есть новые P2P-данные');
    expect(evidence(transfer(bytes:0))?.observationNote,contains('не доказывает блокировку'));
    expect(evidence({...transfer(),'elapsedMs':2000}),isNull);
    expect(evidence(transfer())?.title,'Есть новые P2P-данные');
    expect(evidence({...transfer(),'bytes':-1}),isNull);
    m.accept(m.beginRead(),snapshot());
    final searchTicket=m.beginSearch(selected:true)!;
    final search=ViewingSearchEvidence.from({'status':'ok','sourceId':1,'mode':'direct','count':3,'inlineCount':2,
      'elapsedMs':340,'_stamp':2,'_checkedAt':now},source:1,route:'direct',epoch:2,now:now);
    expect(m.acceptSearch(searchTicket,search),true);
    final t=m.beginTransfer(selected:true)!;
    m.accept(m.beginRead(),snapshot());
    expect(m.acceptTransfer(t,evidence(transfer())),true);
    expect(m.report(selected:true),contains('Полезные байты: 100 за 3000 мс'));
    expect(m.report(selected:true),contains('Поиск не подтверждает'));
    expect(m.report(selected:true),isNot(contains('передача и кадр не проверены')));
    expect(m.next(selected:true).detail,contains('Поиск не подтверждает передачу и кадр'));
    expect(m.next(selected:true).detail,isNot(contains('Передача и кадр ещё не проверены')));
    expect(m.report(selected:true),contains('полная загрузка и кадр не подтверждены'));
    expect(m.report(selected:true),isNot(contains('SECRET')));
    expect(m.report(selected:true),contains('Принадлежность раздачи выбранному ТВ и кадр не подтверждены'));
    expect(m.acceptTransfer(t,evidence(transfer())),false);
    final bad=m.beginTransfer(selected:true)!;
    m.accept(m.beginRead(),snapshot(epoch:3));
    expect(m.acceptTransfer(bad,evidence(transfer())),false);
    expect(m.transferEvidence,isNull);
    final next=m.beginTransfer(selected:true)!;
    m.invalidate();m.accept(m.beginRead(),snapshot(epoch:3));
    expect(m.acceptTransfer(next,evidence(transfer())),false);
  });
  testWidgets('manual transfer measurement never launches search or playback',(tester)async{
    tester.view.physicalSize=const Size(320,640);tester.view.devicePixelRatio=1;
    addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
    const channel=MethodChannel('node01/viewing-transfer'); final calls=<MethodCall>[];
    final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(channel,(call)async{
      calls.add(call);
      if(call.method=='viewingCheckSnapshot')return snapshot();
      if(call.method=='p2pMeasure')return {'label':0,'status':3,'metadataState':2,'peers':3,'bytes':0,'elapsedMs':3000,'preloadedBytes':100,'preloadTarget':200,'transferState':2};
      return null;
    });
    addTearDown(()=>messenger.setMockMethodCallHandler(channel,null));
    await tester.pumpWidget(MaterialApp(builder:(c,child)=>MediaQuery(data:MediaQuery.of(c).copyWith(textScaler:TextScaler.linear(1.3)),child:child!),
      home:const ViewingCheckScreen(native:channel,tvId:'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',tvName:'TCL')));
    await tester.pumpAndSettle();
    Future<void> tapVisible(Finder f)async{
      if(f.evaluate().isEmpty)await tester.scrollUntilVisible(f,100,scrollable:find.byType(Scrollable).first);
      await tester.ensureVisible(f);await tester.pumpAndSettle();
      expect(f.hitTestable(),findsOneWidget);await tester.tap(f);await tester.pumpAndSettle();
    }
    await tapVisible(find.text('Проверить передачу'));
    expect(calls.map((c)=>c.method),['viewingCheckSnapshot']);
    await tester.tap(find.text('Измерить'));await tester.pumpAndSettle();
    expect(calls.map((c)=>c.method),['viewingCheckSnapshot','p2pMeasure','viewingCheckSnapshot']);
    expect(calls[1].arguments['label'],0);
    expect(find.text('Пиры есть · за замер нет новых данных'),findsOneWidget);
    expect(find.textContaining('Это не доказывает блокировку'),findsOneWidget);
    expect(find.text('Метаданные'),findsOneWidget);
    expect(find.text('Воспроизведение'),findsOneWidget);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('viewing outcome review screens at 320px',(tester)async{
    tester.view.physicalSize=const Size(320,640);tester.view.devicePixelRatio=1;
    addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
    const channel=MethodChannel('node01/viewing-review');
    final calls=<MethodCall>[];
    final messenger=tester.binding.defaultBinaryMessenger;
    Map<String,Object?> response=snapshot();
    messenger.setMockMethodCallHandler(channel,(call)async{
      calls.add(call);if(call.method=='viewingCheckSnapshot')return response;
      return null;
    });
    addTearDown(()=>messenger.setMockMethodCallHandler(channel,null));
    final shots=Platform.environment.containsKey('HC_SHOTS'),boundary=GlobalKey();
    if(shots)await tester.runAsync(()async{
      await (FontLoader('Onest')..addFont(File('android/app/src/main/assets/panel/onest.ttf').readAsBytes().then(ByteData.sublistView))).load();
      final fonts="${Platform.environment['FLUTTER_ROOT']}/bin/cache/artifacts/material_fonts";
      await (FontLoader('MaterialIcons')..addFont(File('$fonts/MaterialIcons-Regular.otf').readAsBytes().then(ByteData.sublistView))).load();
    });
    Future<void> mount({bool selected=true})async{
      await tester.pumpWidget(const SizedBox.shrink());await tester.pumpAndSettle();
      await tester.pumpWidget(RepaintBoundary(key:boundary,child:Builder(builder:(ctx){
        final app=const HomeCinema().build(ctx) as MaterialApp;
        return MaterialApp(theme:app.theme,builder:(context,child)=>MediaQuery(data:MediaQuery.of(context).copyWith(textScaler:TextScaler.linear(1.3)),child:child!),
          home:ViewingCheckScreen(native:channel,tvId:selected?'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa':null,tvName:selected?'TCL':null));
      })));
      await tester.pumpAndSettle();
    }
    Future<void> visible(Finder target)async{
      if(target.evaluate().isEmpty)await tester.scrollUntilVisible(target,100,scrollable:find.byType(Scrollable).first);
      await tester.ensureVisible(target);await tester.pumpAndSettle();
      expect(target.hitTestable(),findsOneWidget);
    }
    Future<void> capture(String name,String title)async{
      final target=find.text(title);await visible(target);
      expect(tester.takeException(),isNull);
      if(shots)await tester.runAsync(()async{
        final image=await (boundary.currentContext!.findRenderObject() as RenderRepaintBoundary).toImage(pixelRatio:2);
        final data=await image.toByteData(format:ui.ImageByteFormat.png);
        File('build/node01-31-$name.png').writeAsBytesSync(data!.buffer.asUint8List());image.dispose();
      });
    }
    final cases=<({String key,String title,Map<String,Object?> data,bool selected})>[
      (key:'select-tv',title:'Телевизор не выбран',data:snapshot(),selected:false),
      (key:'server',title:'Сервер ещё не готов',data:snapshot(ready:false),selected:true),
      (key:'link',title:'Нет свежей связи с ТВ',data:snapshot(recent:false),selected:true),
      (key:'profile',title:'Настройки ещё не применены',data:snapshot(profile:'pending'),selected:true),
      (key:'no-sources',title:'Нет источников поиска',data:snapshot(total:0,enabled:0),selected:true),
      (key:'disabled',title:'Источники выключены',data:snapshot(enabled:0),selected:true),
      (key:'unknown',title:'Не удалось проверить источники',data:snapshot(total:-1,enabled:-1,paused:-1),selected:true),
      (key:'paused',title:'Все источники на паузе',data:snapshot(paused:3),selected:true),
    ];
    for(final c in cases){
      response=c.data;await mount(selected:c.selected);await capture(c.key,c.title);
    }
    Future<void> tapVisible(Finder target)async{await visible(target);await tester.tap(target);await tester.pumpAndSettle();}
    response=snapshot();await mount();
    await tapVisible(find.widgetWithText(ChoiceChip,'Онлайн'));
    await capture('online-ready','Онлайн-служба отвечает');
    await tapVisible(find.text('Начать проверку онлайн'));
    await tester.tap(find.text('Понятно'));await tester.pumpAndSettle();
    response={...snapshot(),'contentPlayback':{'attemptId':1,'status':'failed','format':2,'stageMask':3,'failure':6,'http':503,'elapsedMs':900}};
    await tapVisible(find.text('Обновить результат'));await capture('online-fragment','Онлайн не запустился');
    await tapVisible(find.text('Новая онлайн-попытка'));
    await tester.tap(find.text('Понятно'));await tester.pumpAndSettle();
    response={...snapshot(),'contentPlayback':{'attemptId':2,'status':'player_frames','format':2,'stageMask':15,'frames':2,'height':1080,'width':1920,'elapsedMs':1400}};
    await tapVisible(find.text('Обновить результат'));await capture('online-frame','Плеер сообщил о кадрах');
    expect(calls.every((c)=>c.method=='viewingCheckSnapshot'),true);
    await tester.pumpWidget(const SizedBox.shrink());await tester.pumpAndSettle();
  });
  testWidgets('small screen: only local snapshot, choose local test and refresh, no auto search', (tester) async {
    tester.view.physicalSize=const Size(320,640);tester.view.devicePixelRatio=1;
    addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
    const channel=MethodChannel('node01/viewing-test');
    final calls=<MethodCall>[];int local=1;
    final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(channel,(call)async{
      calls.add(call);if(call.method=='viewingCheckSnapshot')return snapshot(localId:local);
      if(call.method=='shareViewingReport')return true;return null;
    });
    final shots=Platform.environment.containsKey('HC_SHOTS'),boundary=GlobalKey();
    if(shots)await tester.runAsync(()async{
      await (FontLoader('Onest')..addFont(File('android/app/src/main/assets/panel/onest.ttf').readAsBytes().then(ByteData.sublistView))).load();
      final fonts="${Platform.environment['FLUTTER_ROOT']}/bin/cache/artifacts/material_fonts";
      await (FontLoader('MaterialIcons')..addFont(File('$fonts/MaterialIcons-Regular.otf').readAsBytes().then(ByteData.sublistView))).load();
    });
    await tester.pumpWidget(RepaintBoundary(key:boundary,child:Builder(builder:(ctx){
      final app=const HomeCinema().build(ctx) as MaterialApp;
      return MaterialApp(theme:app.theme,builder:(context,child)=>MediaQuery(data:MediaQuery.of(context).copyWith(textScaler:TextScaler.linear(1.3)),child:child!),
        home:const ViewingCheckScreen(native:channel,tvId:'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',tvName:'Длинное имя телевизора для проверки интерфейса'));
    })));
    Future<void> capture(String name)async{
      if(!shots)return;
      await tester.runAsync(()async{
        final image=await (boundary.currentContext!.findRenderObject() as RenderRepaintBoundary).toImage(pixelRatio:2);
        final bytes=await image.toByteData(format:ui.ImageByteFormat.png);
        File('build/$name.png').writeAsBytesSync(bytes!.buffer.asUint8List());image.dispose();
      });
    }
    await tester.pumpAndSettle();expect(calls.map((x)=>x.method),['viewingCheckSnapshot']);await capture('node01-31-viewing-ready');
    Future<void> tapVisible(Finder target)async{
      if(target.evaluate().isEmpty)await tester.scrollUntilVisible(target,120,scrollable:find.byType(Scrollable).first);
      await tester.ensureVisible(target);await tester.pumpAndSettle();
      expect(target.hitTestable(),findsOneWidget);await tester.tap(target);await tester.pumpAndSettle();
    }
    await tapVisible(find.widgetWithText(ChoiceChip,'Тестовое видео'));
    await tapVisible(find.text('Начать локальный тест'));
    expect(find.text('Ожидаем новый тест на ТВ'),findsOneWidget);expect(calls.length,1);
    local=2;await tapVisible(find.text('Обновить результат'));
    expect(find.text('Тестовое видео работает'),findsOneWidget);expect(calls.length,2);
    await tester.ensureVisible(find.text('Тестовое видео работает'));await tester.pumpAndSettle();await capture('node01-31-viewing-local');
    expect(calls.last.arguments['refreshSources'],false);
    await tapVisible(find.text('Поделиться отчётом'));
    expect(calls.length,2);expect(find.text('Отчёт о проверке'),findsOneWidget);
    await tester.tap(find.text('Отмена'));await tester.pumpAndSettle();
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(channel,null);
  });
}
