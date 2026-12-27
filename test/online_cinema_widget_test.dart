import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:homecinema/ui/online_cinema.dart';

void main(){
  testWidgets('Online search explicit and launch requires selected TV and quality',(tester)async{
    const native=MethodChannel('online-fixture');
    final calls=<MethodCall>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call);
      switch(call.method){
        case 'onlineOwnerSearch':return {'status':'partial','searchId':'search','sources':[{'source':'V','status':'results','count':1},{'source':'R','status':'timeout'}],
          'items':[{'id':'result','title':'Synthetic result','source':'V','qualities':['1080p'],'subtitles':true}]};
        case 'onlineOwnerPrepare':return {'status':'ready','commandId':'command','resultId':'opaque','title':'Synthetic result','source':'V','qualities':[1080],'active':{}};
        case 'onlinePlaybackOffer':return {'status':'failed','lastStage':'loading','reason':'decode'};
        case 'personalPlaybackStatus':return {'status':'ended'};
        default:return true;
      }
    });
    await tester.pumpWidget(const MaterialApp(home:OnlineCinemaScreen(native:native,tvId:'tv',tvName:'Fixture TV')));
    await tester.pumpAndSettle();expect(calls,isEmpty);
    await tester.enterText(find.byType(TextField).at(0),'Title');await tester.enterText(find.byType(TextField).at(1),'2020');
    await tester.pumpAndSettle();expect(calls,isEmpty);
    await tester.tap(find.text('Найти онлайн'));await tester.pumpAndSettle();
    expect(calls.single.method,'onlineOwnerSearch');
    final result=find.widgetWithText(ListTile,'Synthetic result');
    await tester.ensureVisible(result);await tester.tap(result);await tester.pumpAndSettle();
    expect(find.text('Подготовить видео?'),findsOneWidget);expect(calls.length,1);
    await tester.tap(find.text('Подготовить'));await tester.pumpAndSettle();
    expect(calls.last.method,'onlineOwnerPrepare');expect(find.text('Смотреть на Fixture TV?'),findsOneWidget);
    expect(calls.where((x)=>x.method=='onlinePlaybackOffer'),isEmpty);
    await tester.tap(find.byType(DropdownButton<int>));await tester.pumpAndSettle();
    await tester.tap(find.text('Качество: 1080p').last);await tester.pumpAndSettle();
    await tester.tap(find.text('Смотреть'));await tester.pumpAndSettle();
    expect(calls.last.method,'onlinePlaybackOffer');expect(calls.last.arguments['quality'],1080);
    expect(calls.last.arguments['id'],'tv');expect(calls.last.arguments['confirmed'],true);
    final action=find.byKey(const ValueKey('playbackIssueAction'));
    await tester.scrollUntilVisible(action,200,scrollable:find.byType(Scrollable).first);
    expect(find.text('Почему не запустилось?'),findsOneWidget);
    expect(find.textContaining('ТВ подтвердил начало загрузки'),findsOneWidget);
    expect(find.textContaining('ошибке декодирования'),findsOneWidget);
    expect(find.text('К имеющимся вариантам'),findsOneWidget);
    final count=calls.length;await tester.tap(action);await tester.pumpAndSettle();
    expect(calls.length,count); // Existing choices only: no search, prepare or offer.
    await tester.pumpWidget(const SizedBox());await tester.pumpAndSettle();
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(native,null);
  });
}
