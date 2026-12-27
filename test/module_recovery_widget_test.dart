import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/main.dart';
import 'package:material_ui/material_ui.dart';

Future<void> visible(WidgetTester tester,Finder target)async{
  if(target.hitTestable().evaluate().isEmpty){
    await tester.scrollUntilVisible(target,220,scrollable:find.byType(Scrollable).first);
  }
  await tester.ensureVisible(target);await tester.pumpAndSettle();
}

void main(){
  testWidgets('Transfer intent is independent and installation progress is actual bytes',(tester)async{
    tester.view.physicalSize=const Size(360,800);tester.view.devicePixelRatio=1;
    addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
    final messenger=tester.binding.defaultBinaryMessenger,calls=<MethodCall>[];
    bool wanted=true;
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call);
      if(call.method=='load')return '';
      if(call.method=='save')return true;
      if(call.method=='state')return {
        'ready':true,'active':true,'torrentWanted':wanted,'torrReady':wanted,'torrRunning':wanted,
        'parserBusy':true,'parserProgress':{'phase':'download','bytes':1048576,'total':10485760},
        'onlineReady':true,
      };
      if(call.method=='torrentWanted'){
        expect(call.arguments,{'wanted':false,'confirmed':true});wanted=false;return true;
      }
      return null;
    });
    addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('omni:cinema')));await tester.pumpAndSettle();
    final source=find.widgetWithText(ListTile,'Источники');await visible(tester,source);
    await tester.tap(source);await tester.pumpAndSettle();
    await visible(tester,find.textContaining('1.0 из 10.0 МБ'));
    final toggle=find.widgetWithText(SwitchListTile,'Передача торрентов (TorrServer)');
    await visible(tester,toggle);await tester.tap(toggle);await tester.pumpAndSettle();
    expect(calls.where((c)=>c.method=='torrentWanted'),isEmpty);
    await tester.tap(find.text('Выключить').last);await tester.pumpAndSettle();
    expect(calls.where((c)=>c.method=='torrentWanted').length,1);
    expect(calls.where((c)=>['start','stop','stopOnlineProbe','startOnlineProbe'].contains(c.method)),isEmpty);
    expect(tester.widget<SwitchListTile>(toggle).value,isFalse);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
}
