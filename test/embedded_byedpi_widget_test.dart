import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/ui/embedded_byedpi.dart';
import 'package:material_ui/material_ui.dart';

void main(){
  testWidgets('Selected profile is authoritative and comparisons reset on network change',(tester)async{
    tester.view.physicalSize=const Size(820,2400);tester.view.devicePixelRatio=2;
    addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
    const channel=MethodChannel('node01/byedpi-comparison');
    bool running=false;int active=1,epoch=1;final starts=<int>[];
    Map<String,dynamic> state()=>{'available':true,'running':running,'profile':active,'scoped':false,'remainingSeconds':running?599:0};
    final messenger=TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(channel,(call)async{
      switch(call.method){
        case 'byeDpiStatus':return state();
        case 'byeDpiStart':
          active=(call.arguments as Map)['profile'] as int;starts.add(active);running=true;return state();
        case 'byeDpiTest':
          return {'summary':'Контроль ответил','comparisonValid':true,'networkEpoch':epoch,'profile':active,
            'rows':[{'name':'Direct','detail':'DNS IPv4','elapsedMs':12,'level':'error'},
            {'name':'ByeDPI','detail':'HTTP 204','elapsedMs':25,'level':'ok'}]};
        case 'byeDpiStop':running=false;return state();
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:SingleChildScrollView(child:EmbeddedByeDpiCard(native:channel,canRun:true)))));
    await tester.pumpAndSettle();
    final toggle=find.byKey(const Key('byedpi-switch')),selector=find.byType(DropdownButton<int>),check=find.text('Проверить ByeDPI');
    Future<void> select(String label)async{
      await tester.ensureVisible(selector);await tester.tap(selector);await tester.pumpAndSettle();
      await tester.tap(find.text(label).last);await tester.pumpAndSettle();
    }
    Future<void> tap(Finder f)async{await tester.ensureVisible(f);await tester.tap(f);await tester.pumpAndSettle();}
    await select('TLS · отдельные записи');await tap(toggle);
    expect(starts,[3]);expect(tester.widget<DropdownButton<int>>(selector).onChanged,isNull);
    await tap(check);expect(find.text('Сравнение проверенных профилей'),findsOneWidget);
    expect(find.textContaining('Напрямую: DNS IPv4'),findsOneWidget);
    await tap(toggle);await select('TCP + TLS · комбинированный');await tap(toggle);await tap(check);
    expect(starts,[3,4]);expect(find.textContaining('Напрямую: DNS IPv4'),findsNWidgets(2));
    await tap(toggle);await select('TCP · середина SNI');epoch=2;await tap(toggle);await tap(check);
    expect(starts,[3,4,2]);expect(find.textContaining('Напрямую: DNS IPv4'),findsOneWidget);
    expect(tester.takeException(),isNull);await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(channel,null);
  });

  testWidgets('Embedded ByeDPI uses actual native state, opt-in start/test/stop', (tester)async{
    tester.view.physicalSize=const Size(820,2400);tester.view.devicePixelRatio=2;
    const channel=MethodChannel('node01/byedpi-test');
    bool running=false;int starts=0,stops=0,checks=0;
    Map<String,dynamic> state()=>{'available':true,'running':running,'profile':1,'scoped':false,'remainingSeconds':running?599:0};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel,(call)async{
      switch(call.method){
        case 'byeDpiStatus':return state();
        case 'byeDpiStart':
          expect(call.arguments,{'profile':1});starts++;running=true;return state();
        case 'byeDpiTest':
          checks++;return {'summary':'Контроль ответил','rows':[{'name':'Android · ByeDPI','detail':'HTTP 204','elapsedMs':25,'level':'ok'}]};
        case 'byeDpiStop':stops++;running=false;return state();
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:SingleChildScrollView(child:EmbeddedByeDpiCard(native:channel,canRun:true)))));
    await tester.pumpAndSettle();
    final toggle=find.byKey(const Key('byedpi-switch'));
    expect(tester.widget<SwitchListTile>(toggle).value,isFalse);expect(starts,0);
    await tester.ensureVisible(toggle);await tester.tap(toggle);await tester.pumpAndSettle();
    expect(starts,1);expect(tester.widget<SwitchListTile>(toggle).value,isTrue);
    final probe=find.text('Проверить ByeDPI');await tester.ensureVisible(probe);await tester.tap(probe);await tester.pumpAndSettle();
    expect(checks,1);expect(find.text('Контроль ответил'),findsOneWidget);
    await tester.ensureVisible(toggle);await tester.tap(toggle);await tester.pumpAndSettle();
    expect(stops,1);expect(tester.widget<SwitchListTile>(toggle).value,isFalse);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Unavailable engine is not a fake switch', (tester)async{
    const channel=MethodChannel('node01/byedpi-missing');
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel,(c)async=>{'available':false,'running':false});
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:SingleChildScrollView(child:EmbeddedByeDpiCard(native:channel,canRun:true)))));
    await tester.pumpAndSettle();
    final w=tester.widget<SwitchListTile>(find.byKey(const Key('byedpi-switch')));
    expect(w.value,isFalse);expect(w.onChanged,isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Embedded card opens separate authenticated scoped source workflow', (tester)async{
    tester.view.physicalSize=const Size(820,2400);tester.view.devicePixelRatio=2;
    const channel=MethodChannel('node01/byedpi-scoped');
    int statusCalls=0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel,(c)async{
      if(c.method=='byeDpiStatus')return {'available':true,'running':false,'remainingSeconds':0};
      if(c.method=='scopedProxyStatus'){statusCalls++;return {'status':'off','embeddedAvailable':true,'sources':[]};}
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:SingleChildScrollView(child:EmbeddedByeDpiCard(native:channel,canRun:true)))));
    await tester.pumpAndSettle();
    final entry=find.text('Назначить ByeDPI источнику');await tester.ensureVisible(entry);await tester.tap(entry);await tester.pumpAndSettle();
    expect(find.text('Подключение источника'),findsOneWidget);expect(statusCalls,1);
    expect(tester.takeException(),isNull);await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Unconfirmed failed-start process blocks new start until explicit stop',(tester)async{
    tester.view.physicalSize=const Size(820,2400);tester.view.devicePixelRatio=2;
    const channel=MethodChannel('node01/byedpi-cleanup');
    bool pending=true;int stops=0,starts=0;
    Map<String,dynamic> state()=>{'available':true,'running':false,'cleanupPending':pending};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel,(c)async{
      if(c.method=='byeDpiStart')starts++;
      if(c.method=='byeDpiStop'){pending=false;stops++;}
      return state();
    });
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:SingleChildScrollView(child:EmbeddedByeDpiCard(native:channel,canRun:true)))));
    await tester.pumpAndSettle();
    final toggle=find.byKey(const Key('byedpi-switch'));
    expect(tester.widget<SwitchListTile>(toggle).onChanged,isNull);
    final cleanup=find.text('Завершить незакрытую сессию');await tester.ensureVisible(cleanup);await tester.tap(cleanup);await tester.pumpAndSettle();
    expect(stops,1);expect(starts,0);expect(tester.widget<SwitchListTile>(toggle).onChanged,isNotNull);
    expect(tester.takeException(),isNull);await tester.pumpWidget(const SizedBox.shrink());
  });
}
