import 'dart:async';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/ui/playback_status_poll.dart';

void main(){
  testWidgets('One in-flight read, late response to replaced command discarded',(tester)async{
    final first=Completer<Map<String,dynamic>?>(),second=Completer<Map<String,dynamic>?>();
    final calls=<String>[],shown=<Map<String,dynamic>>[];
    final poll=PlaybackStatusPoll(fetch:(id){calls.add(id);return id=='old'?first.future:second.future;},onStatus:shown.add);
    poll.select('old');unawaited(poll.refresh());unawaited(poll.refresh());
    expect(calls,['old']);
    poll.select('new');unawaited(poll.refresh());
    expect(calls,['old']);
    first.complete({'status':'playing','title':'OLD'});await tester.pump();
    expect(calls,['old','new']);expect(shown,isEmpty);
    second.complete({'status':'paused','title':'NEW'});await tester.pump();
    expect(shown.single['title'],'NEW');
    // A delayed acceptance must not replace an actual player report.
    poll.offer('new',{'status':'offered'});expect(shown.length,1);
    poll.dispose();
  });
  testWidgets('Deadline resolves a pending command without another launch',(tester)async{
    final shown=<Map<String,dynamic>>[];int reads=0;
    final commands=<String>[];
    final poll=PlaybackStatusPoll(fetch:(id)async{commands.add(id);reads++;return {'status':'loading'};},onStatus:shown.add);
    poll.select('same');poll.offer('same',{'status':'offered'});
    for(int i=0;i<60;i++){await tester.pump(const Duration(seconds:2));await tester.pump();}
    expect(shown.last['status'],'launch_unconfirmed');expect(reads,lessThanOrEqualTo(46));expect(commands,everyElement('same'));
    final count=reads;await tester.pump(const Duration(seconds:30));expect(reads,count);
    poll.dispose();
  });
  testWidgets('Transient unavailable status cannot strand a known launch',(tester)async{
    final shown=<Map<String,dynamic>>[];
    final poll=PlaybackStatusPoll(fetch:(_)async=>{'status':'unknown'},onStatus:shown.add);
    poll.select('same');poll.offer('same',{'status':'loading'});
    for(int i=0;i<50;i++){await tester.pump(const Duration(seconds:2));await tester.pump();}
    expect(shown.last['status'],'launch_unconfirmed');
    poll.dispose();
  });
  testWidgets('Last confirmed stage survives unavailable reply but cannot leak to next command',(tester)async{
    final shown=<Map<String,dynamic>>[];
    final poll=PlaybackStatusPoll(fetch:(_)async=>{'status':'unknown'},onStatus:shown.add);
    poll.select('one');poll.offer('one',{'status':'playing'});
    await poll.refresh();expect(shown.last['lastStage'],'playing');
    poll.select('two');await poll.refresh();expect(shown.last.containsKey('lastStage'),false);
    poll.dispose();
  });
  testWidgets('Clearing a TV selection invalidates old outstanding reads',(tester)async{
    final old=Completer<Map<String,dynamic>?>(),shown=<Map<String,dynamic>>[];
    final calls=<String>[];
    final poll=PlaybackStatusPoll(fetch:(id){calls.add(id);return old.future;},onStatus:shown.add);
    poll.select('old');unawaited(poll.refresh());
    poll.clearSelection();await poll.refresh();
    old.complete({'status':'playing'});await tester.pump();
    expect(calls,['old']);expect(shown,isEmpty);
    await tester.pump(const Duration(seconds:95));expect(calls,['old']);
    poll.dispose();
  });
  test('Status messages are safe and stale player state not asserted',(){
    expect(playbackStatusText({'status':'playing','playerFresh':false,'playerAgeMs':91000},'Идёт просмотр'),contains('устарел'));
    expect(playbackStatusText({'status':'failed','reason':'decode'},'Ошибка'),contains('декодировать'));
    expect(playbackStatusText({'status':'failed','reason':'network'},'Ошибка'),contains('соединение'));
    expect(playbackStatusText({'status':'failed','reason':'https://private.invalid/token'},'Ошибка'),'Ошибка');
  });
}
