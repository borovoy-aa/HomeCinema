import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:homecinema/ui/torrent_cinema.dart';

void main(){
  testWidgets('same-query refusal retains native selection; new query invalidates it',(t)async{
    const ch=MethodChannel('review525-selection');String? owner;int searches=0,metadata=0;
    t.binding.defaultBinaryMessenger.setMockMethodCallHandler(ch,(c)async{
      if(c.method=='torrentOwnerSearch'){
        searches++;
        if(searches==1){owner=c.arguments['clientId'];return {'status':'ready','searchId':'lease','items':[{'id':'candidate','title':'Example','source':'Local'}]};}
        expect(c.arguments['clientId'],owner);
        return {'status':'local_service_unavailable','detail':'Подождите','retryAfterSeconds':120,'retainedSearchId':'lease'};
      }
      if(c.method=='torrentOwnerMetadata'){
        expect(c.arguments['searchId'],'lease');expect(c.arguments['resultId'],'candidate');
        expect(c.arguments['clientId'],owner);metadata++;return {'status':'files_ready','files':[]};
      }
      return true;
    });
    addTearDown(()=>t.binding.defaultBinaryMessenger.setMockMethodCallHandler(ch,null));
    await t.pumpWidget(const MaterialApp(home:TorrentCinemaScreen(native:ch,tvId:'tv',tvName:'TV')));
    await t.enterText(find.byType(TextField),'example');await t.pumpAndSettle();
    for(var i=0;i<2;i++){await t.tap(find.text('Найти'));await t.pumpAndSettle();}
    await t.tap(find.text('Example'));await t.pumpAndSettle();await t.tap(find.text('Получить файлы'));await t.pumpAndSettle();
    expect(metadata,1);await t.enterText(find.byType(TextField),'new subject');await t.pumpAndSettle();
    expect(find.text('Example'),findsNothing);await t.tap(find.text('Найти'));await t.pumpAndSettle();
    expect(find.text('Example'),findsNothing);expect(find.text('Получить файлы'),findsNothing);expect(searches,2);
  });
}
