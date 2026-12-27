import 'package:flutter_test/flutter_test.dart';
import 'package:flutter/services.dart';
import 'package:homecinema/ui/personal_media.dart';
import 'package:homecinema/ui/torrent_cinema.dart';
import 'package:homecinema/ui/tv_fit.dart';
import 'package:material_ui/material_ui.dart';

void main(){
  testWidgets('Real test clip and useful route are not a file compatibility guarantee',(tester)async{
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:SingleChildScrollView(child:TvFit(report:{
      'testKind':'h264_hls_silent_10fps','testedHeight':2160,'testAgeMs':1000,
      'measuredPhoneTvMbps':10.0,'recommendedMbps':7.0,'measurementAgeMs':2000,
      'averageMbps':12.5,'networkStatus':'risk','compatibility':'unknown',
    })))));
    expect(find.textContaining('Не проверено'),findsOneWidget);
    expect(find.textContaining('ТВ декодировал тестовый ролик H.264, 2160p'),findsOneWidget);
    expect(find.textContaining('Телефон → ТВ: 10.0 Мбит/с'),findsOneWidget);
    expect(find.textContaining('попробуйте другое видео с меньшим средним битрейтом'),findsOneWidget);
    expect(find.textContaining('Выбор файла остаётся за вами'),findsOneWidget);
  });
  testWidgets('Torrent metadata stays compact and explains both legs when expanded',(tester)async{
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:SingleChildScrollView(child:TvFit(report:{},relay:true,compact:true)))));
    expect(find.textContaining('битрейт файлов неизвестен'),findsOneWidget);
    expect(find.textContaining('Источник → телефон'),findsNothing);
    await tester.tap(find.text('Подойдёт для этого ТВ?'));await tester.pumpAndSettle();
    expect(find.textContaining('Источник → телефон: не измерено'),findsOneWidget);
    expect(find.textContaining('Размер сам по себе не определяет'),findsOneWidget);
    expect(find.textContaining('ТВ декодировал'),findsNothing);
  });
  testWidgets('Expired snapshot values and unsupported route claims do not show evidence',(tester)async{
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:TvFit(report:{
      'testKind':'h264_hls_silent_10fps','testedHeight':2160,'testAgeMs':150001,
      'measuredPhoneTvMbps':10.0,'recommendedMbps':7.0,'measurementAgeMs':60001,
      'averageMbps':12.5,'networkStatus':'risk','compatibility':'supported',
    }))));
    expect(find.textContaining('Не проверено'),findsOneWidget);
    expect(find.textContaining('Нет свежего подтверждения'),findsOneWidget);
    expect(find.textContaining('замеров полезного потока недостаточно'),findsOneWidget);
    expect(find.textContaining('выше ориентира'),findsNothing);
  });
  testWidgets('Personal file inspection requests the exact selected TV only by tapping', (tester) async {
    const native=MethodChannel('tv-fit-personal-fixture');
    final calls=<MethodCall>[];
    final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call);
      switch(call.method){
        case 'personalMediaStatus':return {'selected':true,'permission':true};
        case 'personalPlaybackStatus':return {'status':'idle'};
        case 'personalMediaScan':return {'selected':true,'permission':true,'revision':'r1','files':[
          {'id':0,'name':'Fixture.mp4','mime':'video/mp4','bytes':1000},
        ]};
        case 'personalMediaInspect':
          expect(call.arguments,{'revision':'r1','id':0,'tvId':'selected-tv'});
          return {'status':'ok','averageMbps':12.5,'video':[{'codec':'H.264 / AVC','width':1280,'height':720}],
            'tvFit':{'compatibility':'unknown','testKind':'h264_hls_silent_10fps','testedHeight':1080,'testAgeMs':1000}};
        default:return null;
      }
    });
    await tester.pumpWidget(const MaterialApp(home:PersonalMediaScreen(native:native,tvId:'selected-tv',tvName:'Selected TV')));
    await tester.pumpAndSettle();
    expect(calls.where((c)=>c.method=='personalMediaInspect'),isEmpty);
    await tester.tap(find.text('Обновить список'));await tester.pumpAndSettle();
    final button=find.byTooltip('Проверить видео');
    await tester.scrollUntilVisible(button,150,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(button);await tester.tap(button);await tester.pumpAndSettle();
    expect(calls.where((c)=>c.method=='personalMediaInspect').length,1);
    await tester.scrollUntilVisible(find.textContaining('ТВ декодировал тестовый ролик'),100,scrollable:find.byType(Scrollable).last);
    expect(find.textContaining('ТВ декодировал тестовый ролик H.264, 1080p'),findsOneWidget);
    expect(calls.where((c)=>c.method=='personalPlaybackOffer'),isEmpty);
    await tester.tap(find.byTooltip('Закрыть проверку'));await tester.pumpAndSettle();
    expect(find.byTooltip('Смотреть на ТВ'),findsOneWidget);
    await tester.pumpWidget(const SizedBox());await tester.pumpAndSettle();
    messenger.setMockMethodCallHandler(native,null);
  });
  testWidgets('Torrent picker reveals diagnostics only on demand and retains manual offer',(tester)async{
    const native=MethodChannel('tv-fit-torrent-fixture');
    final calls=<MethodCall>[];
    final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call);
      switch(call.method){
        case 'torrentOwnerSearch':return {'status':'ready','searchId':'s','items':[{'id':'r','title':'Synthetic fixture','source':'Fixture'}]};
        case 'torrentOwnerMetadata':return {'status':'files_ready','files':[{'index':1,'title':'fixture.mp4','bytes':1024}],
          'tvFit':{'compatibility':'unknown','measuredPhoneTvMbps':10.0,'recommendedMbps':7.0,'measurementAgeMs':300}};
        case 'torrentOwnerPrepare':return {'status':'ready','title':'fixture.mp4','bytes':1024,'commandId':'c','resultId':'p','active':{}};
        case 'personalPlaybackOffer':return {'status':'ended'};
        default:return true;
      }
    });
    await tester.pumpWidget(const MaterialApp(home:TorrentCinemaScreen(native:native,tvId:'selected-tv',tvName:'Fixture TV')));
    await tester.enterText(find.byType(TextField),'Synthetic fixture');
    await tester.tap(find.text('Найти'));await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(ListTile,'Synthetic fixture'));await tester.pumpAndSettle();
    await tester.tap(find.text('Получить файлы'));await tester.pumpAndSettle();
    final heading=find.text('Подойдёт для этого ТВ?');
    await tester.ensureVisible(heading);await tester.tap(heading);await tester.pumpAndSettle();
    expect(find.textContaining('Телефон → ТВ: 10.0 Мбит/с'),findsOneWidget);
    expect(find.textContaining('Источник → телефон: не измерено'),findsOneWidget);
    expect(calls.map((c)=>c.method),['torrentOwnerSearch','torrentOwnerMetadata']);
    await tester.ensureVisible(heading);await tester.tap(heading);await tester.pumpAndSettle();
    final file=find.text('fixture.mp4');await tester.ensureVisible(file);await tester.tap(file);await tester.pumpAndSettle();
    expect(find.text('Смотреть на Fixture TV?'),findsOneWidget);
    expect(calls.last.method,'torrentOwnerPrepare');
    await tester.tap(find.text('Смотреть'));await tester.pumpAndSettle();
    expect(calls.where((c)=>c.method=='personalPlaybackOffer').length,1);
    await tester.pumpWidget(const SizedBox());await tester.pumpAndSettle();
    messenger.setMockMethodCallHandler(native,null);
  });
}
