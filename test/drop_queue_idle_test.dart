import 'dart:async';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:homecinema/ui/drop_queue.dart';

void main() {
  testWidgets('Idle receive queue polls without rebuilding; new data and errors remain visible', (tester) async {
    const channel = MethodChannel('queue-idle-fixture');
    int capacity = 1024 * 1024, calls = 0;
    bool fail = false;
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel,(call) async {
      expect(call.method, 'dropQueueInfo'); calls++;
      if(fail) throw PlatformException(code:'offline');
      return {'available':true,'capacity':capacity,'items':[],'receipts':[]};
    });
    addTearDown(()=>tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel,null));
    await tester.pumpWidget(const MaterialApp(home:DropQueueScreen(native:channel)));
    await tester.pumpAndSettle();
    Future<void> poll() async {
      await tester.pump(const Duration(seconds:2));
      await tester.pump();
    }
    // Changing the identity of this non-const Text is direct evidence of a screen
    // rebuild. Count polls independently so stopping observation cannot pass.
    final label=find.textContaining('Доступно:');
    final before=calls;
    var previous=tester.widget<Text>(label);
    int replacements=0;
    for(int i=0;i<10;i++){
      await poll();
      final next=tester.widget<Text>(label);
      if(!identical(previous,next))replacements++;
      previous=next;
    }
    print('NODE01_QUEUE_IDLE polls=${calls-before} rebuilt_rows=$replacements');
    expect(calls-before,10);
    expect(replacements,0,reason:'rebuilding identical receive queue on every timer tick');
    capacity*=2;
    await poll();
    expect(tester.widget<Text>(label).data,contains('2.0 МиБ'));
    fail=true;await poll();
    expect(find.textContaining('Не удалось получить очередь'),findsOneWidget);
    fail=false;await poll();
    expect(find.textContaining('Не удалось получить очередь'),findsNothing);
    await tester.pumpWidget(const SizedBox.shrink());
    final stopped=calls;await tester.pump(const Duration(seconds:10));expect(calls,stopped);
  });
  testWidgets('A late queue reply cannot wake the hidden screen or overwrite resumed state', (tester) async {
    const channel=MethodChannel('queue-lifecycle-fixture');
    final lateReply=Completer<Map<String,Object>>();
    int calls=0;
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel,(call) async {
      calls++;
      if(calls==2)return lateReply.future;
      return {'available':true,'capacity':calls==1?1048576:3145728,'items':[],'receipts':[]};
    });
    addTearDown(()=>tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel,null));
    await tester.pumpWidget(const MaterialApp(home:DropQueueScreen(native:channel)));await tester.pumpAndSettle();
    await tester.pump(const Duration(seconds:2));expect(calls,2);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    lateReply.complete({'available':true,'capacity':2097152,'items':[],'receipts':[]});
    await tester.pump();await tester.pump(const Duration(seconds:12));
    expect(calls,2);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pump();await tester.pump();
    expect(calls,3);expect(find.textContaining('3.0 МиБ'),findsOneWidget);
    expect(find.textContaining('2.0 МиБ'),findsNothing);
    await tester.pumpWidget(const SizedBox.shrink());expect(tester.takeException(),isNull);
  });

}
