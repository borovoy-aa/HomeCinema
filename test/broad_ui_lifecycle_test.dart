import 'dart:async';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:homecinema/ui/candidate_lease.dart';
import 'package:homecinema/ui/online_cinema.dart';
import 'package:homecinema/ui/torrent_cinema.dart';
import 'package:homecinema/ui/playback_status_poll.dart';

void main() {
  testWidgets('Remaining lease: boundary is exclusive and retries never renew it',(t) async {
    final lease=CandidateLease();
    lease.observe('same',120000);
    await t.pump(const Duration(seconds:119));
    expect(lease.current('same'),isTrue);
    lease.observe('same',120000);
    await t.pump(const Duration(seconds:1));
    expect(lease.current('same'),isFalse);
    lease.observe('same',119999);
    await t.pump(const Duration(seconds:10));
    expect(lease.current('same'),isFalse);
    lease.observe('fresh',1400);
    await t.pump(const Duration(milliseconds:1399));
    expect(lease.current('fresh'),isTrue);
    await t.pump(const Duration(milliseconds:1));
    expect(lease.current('fresh'),isFalse);
    for(final invalid in [0,-5,120001,'120000']){
      lease.clear();lease.observe('new',invalid);
      expect(lease.current('new'),isFalse);
    }
    lease.clear();
  });
  testWidgets('Unreachable player after confirmed frame: bounded reads, then manual recovery', (t) async {
    var count=0,ended=false;
    final states=<Map<String,dynamic>>[];
    final poll=PlaybackStatusPoll(fetch:(_)async {
      count++; return ended?{'status':'ended'}:null;
    },onStatus:states.add);
    poll.select('old');poll.offer('old',{'status':'paused','playerFresh':true,'playerAgeMs':0});
    for(final sec in [15,2,5,15,100,100]){await t.pump(Duration(seconds:sec));await t.pump();}
    expect(count,4);
    expect(states.last['status'],'paused');
    expect(states.last['playerFresh'],isFalse);expect(states.last['lastStage'],'playing');
    expect(states.last.containsKey('playerAgeMs'),isFalse);
    ended=true;await poll.refresh();await t.pump(const Duration(minutes:2));
    expect(states.last['status'],'ended');expect(count,5);poll.dispose();
  });
  testWidgets('Late online response after title edit cannot replace later selection',(t)async {
    const ch=MethodChannel('broad40-late-online');
    final first=Completer<Map<String,dynamic>>();
    final calls=<MethodCall>[];
    t.binding.defaultBinaryMessenger.setMockMethodCallHandler(ch,(c)async{
      calls.add(c);
      if(c.method=='onlineOwnerSearch'){
        if(c.arguments['query']=='Old')return first.future;
        return {'status':'ready','searchId':'new','leaseRemainingMs':120000,'items':[{'id':'second','title':'Current film','source':'Local'}]};
      }
      return true;
    });
    addTearDown(()=>t.binding.defaultBinaryMessenger.setMockMethodCallHandler(ch,null));
    await t.pumpWidget(const MaterialApp(home:OnlineCinemaScreen(native:ch,tvId:'one',tvName:'First')));
    await t.enterText(find.byType(TextField).first,'Old');await t.enterText(find.byType(TextField).last,'2025');
    await t.tap(find.text('Найти онлайн'));await t.pump();
    await t.enterText(find.byType(TextField).first,'New');await t.pump();
    await t.tap(find.text('Найти онлайн'));await t.pumpAndSettle();
    first.complete({'status':'ready','searchId':'bad','items':[{'id':'stale','title':'Previous film','source':'Local'}]});
    await t.pumpAndSettle();expect(find.text('Current film'),findsOneWidget);expect(find.text('Previous film'),findsNothing);
    final requests=calls.where((e)=>e.method=='onlineOwnerSearch').toList();
    expect(requests,hasLength(2));
    final cancel=calls.singleWhere((e)=>e.method=='onlineOwnerCancel');
    expect(cancel.arguments['clientId'],requests.first.arguments['clientId']);
    expect(requests.last.arguments['clientId'],isNot(requests.first.arguments['clientId']));
    expect(calls.any((e)=>e.method=='onlinePlaybackOffer'),isFalse);
    await t.pumpWidget(const SizedBox.shrink());await t.pumpAndSettle();
  });
  for(final transition in ['background','target']){
    testWidgets('Close an open torrent confirmation across the lease boundary: $transition',(t)async{
      final channel=MethodChannel('broad40-dialog-$transition'),calls=<MethodCall>[];
      t.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel,(c)async{
        calls.add(c);
        if(c.method=='torrentOwnerSearch')return {
          'status':'ready','searchId':'lease','leaseRemainingMs':120000,
          'items':[{'id':'one','title':'Fixture title','source':'Local'}]};
        return true;
      });
      addTearDown(()=>t.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel,null));
      Widget app(String id)=>MaterialApp(home:TorrentCinemaScreen(native:channel,tvId:id,tvName:id));
      await t.pumpWidget(app('TV-A'));await t.pumpAndSettle();
      await t.enterText(find.byType(TextField).first,'Fixture title');
      await t.tap(find.text('Найти'));await t.pumpAndSettle();
      await t.pump(const Duration(seconds:119));
      await t.tap(find.widgetWithText(ListTile,'Fixture title'));await t.pumpAndSettle();
      expect(find.text('Получить список файлов?'),findsOneWidget);
      if(transition=='background'){
        t.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
        await t.pump(const Duration(seconds:1));
        t.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      }else{
        await t.pumpWidget(app('TV-B'));await t.pump(const Duration(seconds:1));
      }
      await t.pumpAndSettle();
      expect(find.text('Получить список файлов?'),findsNothing);
      expect(find.widgetWithText(ListTile,'Fixture title'),findsNothing);
      expect(calls.where((c)=>c.method=='torrentOwnerSearch'),hasLength(1));
      final cancelled=calls.singleWhere((c)=>c.method=='torrentOwnerCancel');
      expect(cancelled.arguments['tvId'],'TV-A');
      expect(calls.any((c)=>c.method=='torrentOwnerMetadata'||c.method=='personalPlaybackOffer'),isFalse);
      await t.pumpWidget(const SizedBox.shrink());await t.pumpAndSettle();
    });
  }
}
