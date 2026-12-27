import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:homecinema/ui/drop_queue.dart';

void main(){
  testWidgets('Queue phone confirms exact immutable manifest before approval',(tester)async{
    const channel=MethodChannel('queue-fixture');
    final calls=<MethodCall>[];
    bool approved=false;
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel,(call)async{
      calls.add(call);
      if(call.method=='dropQueueInfo')return {
        'available':true,'capacity':1024*1024,'id':'specific-manifest','bytes':256,'approved':approved,
        'items':[
          {'index':0,'name':'first.png','bytes':128,'status':approved?'ready':'pending'},
          {'index':1,'name':'next.png','bytes':128,'status':approved?'ready':'pending'}
        ],'receipts':[]
      };
      if(call.method=='dropQueueApprove'){approved=true;return true;}
      return true;
    });
    await tester.pumpWidget(const MaterialApp(home:DropQueueScreen(native:channel)));await tester.pumpAndSettle();
    expect(calls.where((c)=>c.method=='dropQueueApprove'),isEmpty);
    final button=find.text('Разрешить приём');await tester.ensureVisible(button);await tester.tap(button);await tester.pumpAndSettle();
    expect(find.text('Разрешить приём этих файлов?'),findsOneWidget);
    expect(find.textContaining('first.png ·'),findsOneWidget);
    expect(find.textContaining('next.png ·'),findsOneWidget);
    await tester.tap(find.text('Отмена'));await tester.pumpAndSettle();
    expect(calls.where((c)=>c.method=='dropQueueApprove'),isEmpty);
    await tester.tap(button);await tester.pumpAndSettle();
    await tester.tap(find.text('Подтвердить'));await tester.pumpAndSettle();
    expect(calls.where((c)=>c.method=='dropQueueApprove').single.arguments,{'id':'specific-manifest','confirmed':true});
    expect(find.text('Разрешить приём'),findsNothing);
    await tester.pumpWidget(const SizedBox.shrink());
    final before=calls.length;await tester.pump(const Duration(seconds:8));expect(calls.length,before);
    expect(tester.takeException(),isNull);
  });
}
