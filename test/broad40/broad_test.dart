import 'dart:async';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:homecinema/ui/online_cinema.dart';
import 'package:homecinema/ui/torrent_cinema.dart';
import 'package:homecinema/ui/playback_status_poll.dart';
void main(){
 for(final stage in ['offered','accepted','loading','playing','paused']) {
  for(final failure in ['unknown','null','throw','ok']){
   testWidgets('status $stage $failure',(t)async{
    int n=0;
    final seen=<String>[];
    final p=PlaybackStatusPoll(fetch:(_)async{
      if(++n==1){
        if(failure=='unknown')return {'status':'unknown'};
        if(failure=='null')return null;
        if(failure=='throw')throw Exception();
      }
      return {'status':'ended'};
    }, onStatus:(r)=>seen.add(r['status']));
    p.select('C');p.offer('C',{'status':stage});
    for(int i=0;i<8;i++){await t.pump(const Duration(seconds:15));await t.pump();}
    p.dispose();print('OBS status $stage $failure n=$n last=${seen.last}');
    expect(seen.last,'ended');
   });
  }
 }
 for(final stage in ['loading','playing']){
 testWidgets('lifecycle $stage',(t)async{
   var n=0;var state='';
   final p=PlaybackStatusPoll(fetch:(_)async{n++;return {'status':'ended'};},onStatus:(r)=>state=r['status']);
   p.select('C');p.offer('C',{'status':stage});p.setVisible(false);
   await t.pump(const Duration(minutes:3));expect(n,0);p.setVisible(true);await t.pump();p.dispose();
   expect(state,'ended');print('OBS lifecycle $stage OK');
 });
 }
 for(final mode in ['online-title','online-year','online-invalid','online-back','online-late','torrent-title','torrent-back','torrent-late','online-timeout','torrent-timeout','online-switch','torrent-switch']){
  testWidgets(mode,(t)async{
    final online=mode.startsWith('online');
    final ch=MethodChannel('broad-$mode');
    final gate=Completer<bool>();
    final log=<String>[];
    t.binding.defaultBinaryMessenger.setMockMethodCallHandler(ch,(c)async{
      log.add(c.method);
      if(c.method.endsWith('OwnerSearch')){
        if(mode.endsWith('late'))await gate.future;
        return {'status':'ready','searchId':'lease','items':[{'id':'chosen','title':'Old film','source':'Local'}]};
      }
      return true;
    });
    addTearDown(()=>t.binding.defaultBinaryMessenger.setMockMethodCallHandler(ch,null));
    Widget app(String id)=>MaterialApp(home:online?OnlineCinemaScreen(native:ch,tvId:id,tvName:id):TorrentCinemaScreen(native:ch,tvId:id,tvName:id));
    await t.pumpWidget(app('TV1'));await t.pumpAndSettle();
    await t.enterText(find.byType(TextField).first,'Old');if(online)await t.enterText(find.byType(TextField).last,'2020');
    await t.pumpAndSettle();
    final btn=find.text(online?'Найти онлайн':'Найти');
    await t.tap(btn);await t.pump();
    if(!mode.endsWith('late')){await t.pumpAndSettle();expect(find.text('Old film'),findsOneWidget);}
    if(mode.endsWith('back')||mode.endsWith('late')){
      t.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);await t.pump();
      t.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);gate.complete(true);
    }else if(mode.endsWith('switch')){await t.pumpWidget(app('TV2'));}
    else if(mode.endsWith('timeout')){await t.pump(const Duration(seconds:130));}
    else if(mode.endsWith('title')){await t.enterText(find.byType(TextField).first,'Other');}
    else {await t.enterText(find.byType(TextField).last,mode.endsWith('invalid')?'0':'2022');if(mode.endsWith('invalid'))await t.tap(btn);}
    await t.pumpAndSettle();
    final old=find.text('Old film').evaluate().isNotEmpty;
    var active=false;
    if(old){
      await t.tap(find.text('Old film'));await t.pumpAndSettle();
      active=find.text(online?'Подготовить видео?':'Получить список файлов?').evaluate().isNotEmpty;
    }
    print('OBS $mode old=$old action=$active calls=$log');
    await t.pumpWidget(const SizedBox.shrink());await t.pumpAndSettle();
    expect(active,false);
  });
 }
}
