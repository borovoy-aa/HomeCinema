import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:homecinema/ui/torrent_cinema.dart';

void main(){
  for(final code in [429,503]){
    testWidgets('Prowlarr link HTTP $code preserves valid rows and gives a manual wait, not a provider diagnosis',(tester)async{
      const native=MethodChannel('torrent-resolver-fixture');
      int searches=0;
      tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(native,(call)async{
        if(call.method!='torrentOwnerSearch')return true;
        searches++;
        return {'status':'partial','groupsPartial':false,'resolverStatus':code==429?'local_rate_limit':'local_service_unavailable',
          'resolverRetrySeconds':120,'groups':2,'responded':2,'input':5,'skipped':3,'conversionFailed':1,
          'searchId':'fixture','items':[{'id':'one','title':'Available fixture','source':'Local'}]};
      });
      await tester.pumpWidget(const MaterialApp(home:TorrentCinemaScreen(native:native,tvId:'tv',tvName:'TV')));
      await tester.enterText(find.byType(TextField),'fixture');await tester.pumpAndSettle();
      await tester.tap(find.text('Найти'));await tester.pumpAndSettle();
      expect(find.textContaining('($code)'),findsOneWidget);expect(find.textContaining('120 с.'),findsOneWidget);
      expect(find.textContaining('Не проверено групп'),findsNothing);
      expect(find.textContaining('выполните новый поиск'),findsNothing);
      expect(find.text('Available fixture'),findsOneWidget);expect(find.text('Проверить ещё'),findsNothing);
      await tester.tap(find.text('Найти'));await tester.pumpAndSettle();
      expect(searches,1);expect(find.text('Available fixture'),findsOneWidget);
      await tester.pumpWidget(const SizedBox());await tester.pumpAndSettle();
      tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(native,null);
    });
  }
  testWidgets('Search is explicit, metadata and playback have distinct confirmations',(tester)async{
    const native=MethodChannel('torrent-fixture');
    final calls=<MethodCall>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call);
      switch(call.method){
        case 'torrentOwnerSearch':return {'status':'ready','searchId':'search','items':[
          {'id':'result','title':'Synthetic fixture','source':'Fixture','bytes':128,'seeders':1}
        ]};
        case 'torrentOwnerMetadata':return {'status':'files_ready','files':[{'index':3,'title':'sample.mp4','bytes':128}]};
        case 'torrentOwnerPrepare':return {'status':'ready','title':'sample.mp4','bytes':128,'commandId':'command','resultId':'playback-result','active':{}};
        case 'personalPlaybackOffer':return {'status':'failed','lastStage':'loading','reason':'network'};
        case 'personalPlaybackStatus':return {'status':'ended'};
        default:return true;
      }
    });
    await tester.pumpWidget(const MaterialApp(home:TorrentCinemaScreen(native:native,tvId:'tv',tvName:'Fixture TV')));
    await tester.pumpAndSettle();
    expect(calls,isEmpty);
    await tester.enterText(find.byType(TextField),'Synthetic fixture');
    await tester.pumpAndSettle();expect(calls,isEmpty);
    await tester.tap(find.text('Найти'));await tester.pumpAndSettle();
    expect(calls.single.method,'torrentOwnerSearch');
    await tester.tap(find.widgetWithText(ListTile,'Synthetic fixture'));await tester.pumpAndSettle();
    expect(find.text('Получить список файлов?'),findsOneWidget);
    expect(calls.length,1);
    await tester.tap(find.text('Отмена'));await tester.pumpAndSettle();
    expect(calls.length,1);
    await tester.tap(find.widgetWithText(ListTile,'Synthetic fixture'));await tester.pumpAndSettle();
    await tester.tap(find.text('Получить файлы'));await tester.pumpAndSettle();
    expect(calls.last.method,'torrentOwnerMetadata');
    expect(calls.last.arguments['confirmed'],true);
    expect(calls.last.arguments['clientId'],calls.first.arguments['clientId']);
    final file=find.text('sample.mp4');await tester.ensureVisible(file);await tester.tap(file);await tester.pumpAndSettle();
    expect(find.text('Смотреть на Fixture TV?'),findsOneWidget);
    expect(calls.last.method,'torrentOwnerPrepare');
    expect(calls.where((x)=>x.method=='personalPlaybackOffer'),isEmpty);
    await tester.tap(find.text('Смотреть'));await tester.pumpAndSettle();
    expect(calls.last.method,'personalPlaybackOffer');
    expect(calls.last.arguments['confirmed'],true);
    expect(calls.last.arguments['id'],'tv');
    final action=find.byKey(const ValueKey('playbackIssueAction'));
    await tester.scrollUntilVisible(action,200,scrollable:find.byType(Scrollable).first);
    expect(find.text('Почему не запустилось?'),findsOneWidget);
    expect(find.textContaining('не получил данные'),findsOneWidget);
    expect(find.text('Проверить состояние'),findsOneWidget);
    final count=calls.length;await tester.tap(action);await tester.pumpAndSettle();
    expect(calls.length,count+1);expect(calls.last.method,'personalPlaybackStatus');
    expect(calls.last.arguments,{'id':'tv','commandId':'command'});
    await tester.pumpWidget(const SizedBox());await tester.pumpAndSettle();
    expect(calls.last.method,'torrentOwnerCancel');
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('Ordinary search counts distinguish empty, failed, rejected and selectable; more is explicit',(tester)async{
    const native=MethodChannel('torrent-counts-fixture');
    final calls=<MethodCall>[];
    int attempt=0;
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call);
      if(call.method=='torrentOwnerSearch'){
        attempt++;
        if(attempt==1)return {'status':'empty','searchId':'empty','input':0,'items':[]};
        if(attempt==2)return {'status':'empty','searchId':'six','input':6,'items':[],'conversionFailed':4,'skipped':2,'moreToken':'one'};
        if(attempt==3)return {'status':'empty','searchId':'reject','input':1,'items':[],'finalRejected':1};
        return {'status':'ready','searchId':'one','input':1,'items':[{'id':'result','title':'Fixture','source':'Local'}]};
      }
      if(call.method=='torrentOwnerMore'){
        expect(call.arguments['searchId'],'six');
        expect(call.arguments['moreToken'],'one');
        return {'status':'empty','searchId':'six','input':6,'items':[],'conversionFailed':6,'skipped':0};
      }
      return true;
    });
    await tester.pumpWidget(const MaterialApp(home:TorrentCinemaScreen(native:native,tvId:'tv',tvName:'Fixture TV')));
    await tester.enterText(find.byType(TextField),'Synthetic');
    Future<void> search()async{await tester.tap(find.text('Найти'));await tester.pumpAndSettle();}
    await search();expect(find.textContaining('Получено 0. Открыть пока нечего'),findsOneWidget);
    await search();expect(find.textContaining('Получено 6. Открыть пока нечего'),findsOneWidget);
    expect(find.textContaining('Ссылки не получены: 4'),findsOneWidget);
    expect(find.textContaining('Не проверены: 2'),findsOneWidget);
    expect(calls.where((c)=>c.method=='torrentOwnerMore'),isEmpty);
    await tester.tap(find.text('Проверить ещё'));await tester.pumpAndSettle();
    expect(find.textContaining('Ссылки не получены: 6'),findsOneWidget);
    expect(find.text('Проверить ещё'),findsNothing);
    await search();expect(find.textContaining('Не поддерживаются: 1'),findsOneWidget);
    await search();expect(find.textContaining('Доступно для выбора: 1'),findsOneWidget);
    await tester.pumpWidget(const SizedBox());await tester.pumpAndSettle();
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(native,null);
  });

  testWidgets('Comparison uses manual arm/read, shows first gateway divergence and unknown TV display',(tester)async{
    const native=MethodChannel('torrent-comparison-fixture');
    final calls=<MethodCall>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call);
      switch(call.method){
        case 'torrentOwnerSearch': return {'status':'empty','searchId':'fixture','input':3,'items':[],'compareAvailable':true};
        case 'torrentOwnerCompare':
          if(call.arguments['arm']==true)return {'status':'waiting','phone':{'outcome':'answered','ageSeconds':2,'input':3,'returned':0}};
          return {'status':'complete','firstDifference':'projection','phone':{'outcome':'answered','ageSeconds':5,'input':3,'returned':0},
            'tvGateway':{'outcome':'answered','ageSeconds':1,'input':3,'returned':2},'tvDisplay':'unknown'};
        default:return true;
      }
    });
    await tester.pumpWidget(const MaterialApp(home:TorrentCinemaScreen(native:native,tvId:'tv',tvName:'Fixture TV')));
    await tester.enterText(find.byType(TextField),'Synthetic fixture');
    await tester.tap(find.text('Найти'));await tester.pumpAndSettle();
    expect(calls.where((x)=>x.method=='torrentOwnerCompare'),isEmpty);
    await tester.ensureVisible(find.text('Сравнить с ТВ'));await tester.tap(find.text('Сравнить с ТВ'));await tester.pumpAndSettle();
    expect(calls.last.arguments['arm'],true);
    expect(find.textContaining('Теперь выполните на ТВ поиск'),findsOneWidget);
    // No timer/poll/hidden additional source request.
    await tester.pump(const Duration(seconds:20));
    expect(calls.where((x)=>x.method=='torrentOwnerCompare').length,1);
    await tester.ensureVisible(find.text('Посмотреть результат'));await tester.tap(find.text('Посмотреть результат'));await tester.pumpAndSettle();
    expect(calls.last.arguments['arm'],false);
    expect(calls.where((x)=>x.method=='torrentOwnerSearch').length,1);
    expect(find.textContaining('Первое расхождение: Подготовка ссылок'),findsOneWidget);
    expect(find.textContaining('Список на экране ТВ: неизвестно'),findsOneWidget);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    await tester.pump();
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
    await tester.pump();
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    await tester.pumpAndSettle();
    expect(calls.last.method,'torrentOwnerCancel');
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
    await tester.pump();
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    await tester.pump();
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pumpAndSettle();
    expect(find.textContaining('Сравнение с ТВ'),findsNothing);
    await tester.pumpWidget(const SizedBox());await tester.pumpAndSettle();
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(native,null);
  });
}
