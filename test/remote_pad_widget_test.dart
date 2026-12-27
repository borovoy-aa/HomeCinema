import 'dart:async';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/main.dart';
import 'package:homecinema/ui/remote_pad.dart';
import 'package:material_ui/material_ui.dart';

void main(){
  testWidgets('Remote entry remains tappable and serializes rapid keys on one session',(tester)async{
    tester.view.physicalSize=const Size(720,1480);tester.view.devicePixelRatio=2;
    final presses=<String>[],tokens=<String>[],closes=<String>[];
    final responses=<Completer<Map<String,dynamic>>>[];
    var opens=0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(native,(call)async{
      if(call.method=='tvRemoteOpen'){opens++;expect(call.arguments['id'],'TV-A');return 'session';}
      if(call.method=='tvRemoteClose'){closes.add(call.arguments['session'] as String);return true;}
      if(call.method=='tvKey'){
        presses.add(call.arguments['key'] as String);tokens.add(call.arguments['session'] as String);
        final c=Completer<Map<String,dynamic>>();responses.add(c);return c.future;
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:RemotePad(native:native,id:'TV-A',
      enabled:true,openStorage:null,openApps:null))));await tester.pump();
    expect(opens,0);
    expect(find.byType(Scrollable),findsNothing);
    for(final label in ['Вверх','Вниз','OK','Домой','Пауза','Громче','Без звука','Назад','Влево','Вправо','Тише']) {
      expect(find.text(label).hitTestable(),findsOneWidget,reason:label);
    }
    final position=tester.getCenter(find.byKey(const ValueKey('remote-key:UP')));
    await tester.tap(find.text('Вверх'));await tester.pump();
    await tester.tap(find.text('Вправо'));await tester.pump();
    await tester.tap(find.text('OK'));await tester.pump();
    expect(presses,['UP']);expect(opens,1);
    expect(tester.getCenter(find.byKey(const ValueKey('remote-key:UP'))),position);
    responses[0].complete({'sent':true,'warm':false,'connectMs':500,'commandMs':80});await tester.pump();
    expect(presses,['UP','RIGHT']);
    responses[1].complete({'sent':true,'warm':true,'connectMs':0,'commandMs':70});await tester.pump();
    expect(presses,['UP','RIGHT','OK']);expect(tokens,['session','session','session']);
    responses[2].complete({'sent':true,'warm':true,'connectMs':0,'commandMs':70});await tester.pumpAndSettle();
    expect(find.textContaining('Ответ ADB ·'),findsOneWidget);
    expect(tester.getCenter(find.byKey(const ValueKey('remote-key:UP'))),position);
    expect(find.textContaining('команда 70 мс'),findsOneWidget);
    await tester.pumpWidget(const SizedBox.shrink());await tester.pump();
    expect(closes,['session']);expect(tester.takeException(),isNull);
  });
  testWidgets('Remote queue bounded, uncertain acknowledgement never replays and closes session',(tester)async{
    tester.view.physicalSize=const Size(720,1480);tester.view.devicePixelRatio=2;
    final presses=<String>[],closes=<String>[];final result=Completer<Map<String,dynamic>>();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(native,(call)async{
      if(call.method=='tvRemoteOpen')return 'test';
      if(call.method=='tvRemoteClose'){closes.add(call.arguments['session'] as String);return true;}
      if(call.method=='tvKey'){presses.add(call.arguments['key'] as String);return result.future;}
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:RemotePad(native:native,id:'TV-A',
      enabled:true,openStorage:null,openApps:null))));await tester.pump();
    await tester.tap(find.text('Вверх'));await tester.pump();
    for(var i=0;i<7;i++){await tester.tap(find.text('Вниз'));await tester.pump();}
    expect(presses,['UP']);expect(find.textContaining('в очереди 4'),findsOneWidget);
    expect(find.textContaining('Не отправлено устаревших / лишних нажатий: 3'),findsOneWidget);
    result.complete({'sent':false});await tester.pumpAndSettle();
    expect(presses,['UP']);expect(closes,['test']);expect(find.textContaining('Повтор не отправлен'),findsOneWidget);
    expect(tester.takeException(),isNull);await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('30 explicit taps and five navigation holds; release stops repeats',(tester)async{
    tester.view.physicalSize=const Size(720,1480);tester.view.devicePixelRatio=2;
    addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
    final presses=<String>[];var opens=0;
    final messenger=TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      if(call.method=='tvRemoteOpen'){opens++;return 'session';}
      if(call.method=='tvRemoteClose')return true;
      if(call.method=='tvKey'){presses.add(call.arguments['key'] as String);return {'sent':true,'warm':true,'commandMs':40};}
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:RemotePad(native:native,id:'TV-A',enabled:true,openStorage:null,openApps:null))));
    for(var i=0;i<30;i++){
      await tester.tap(find.byKey(ValueKey('remote-key:${i.isEven?'UP':'RIGHT'}')));
      await tester.pump(const Duration(milliseconds:60));
    }
    expect(presses,List.generate(30,(i)=>i.isEven?'UP':'RIGHT'));expect(opens,1);
    for(var i=0;i<5;i++){
      final gesture=await tester.startGesture(tester.getCenter(find.byKey(const ValueKey('remote-key:DOWN'))));
      final before=presses.length;
      await tester.pump(const Duration(milliseconds:520));
      for(var j=0;j<3;j++){await tester.pump(const Duration(milliseconds:150));}
      expect(presses.length,greaterThan(before+1));
      await gesture.up();await tester.pump();
      final after=presses.length;
      await tester.pump(const Duration(milliseconds:600));
      expect(presses.length,after,reason:'release must stop repeats');
      expect(presses.sublist(before).every((key)=>key=='DOWN'),true);
    }
    final ok=await tester.startGesture(tester.getCenter(find.byKey(const ValueKey('remote-key:OK'))));
    final before=presses.length;await tester.pump(const Duration(milliseconds:900));await ok.up();await tester.pumpAndSettle();
    expect(presses.length,before+1);expect(presses.last,'OK');
    await tester.pumpWidget(const SizedBox.shrink());await tester.pump();messenger.setMockMethodCallHandler(native,null);
  });

}
