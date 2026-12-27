import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:homecinema/ui/torrent_cinema.dart';

void main(){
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
        case 'personalPlaybackOffer':return {'status':'ended'};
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
    await tester.pumpWidget(const SizedBox());await tester.pumpAndSettle();
    expect(calls.last.method,'torrentOwnerCancel');
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(native,null);
  });
}
