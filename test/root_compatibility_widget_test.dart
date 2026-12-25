import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/main.dart';
import 'package:homecinema/ui/network_routes.dart';
import 'package:material_ui/material_ui.dart';

Future<void> _visible(WidgetTester tester,Finder target) async {
  if(target.hitTestable().evaluate().isEmpty){
    await tester.scrollUntilVisible(target,220,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(target);
    await tester.pumpAndSettle();
  }
}

void main(){
  testWidgets('External root profile is manual visibility only, preserves existing module and tests current network',(tester)async{
    tester.view.physicalSize=const Size(720,2400);tester.view.devicePixelRatio=2;
    int root=0,route=0,mutations=0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'networkRouteStamp':return 1;
        case 'networkReadiness':return {};
        case 'scopedProxyStatus':return {'status':'unavailable'};
        case 'byeDpiStatus':return {'available':false,'running':false};
        case 'rootCompatibilityCheck':
          root++;expect(call.arguments,isNull);
          return {'sdk':33,'abi':'arm64-v8a','controller':'visible','su':'unknown','queue':'not_visible'};
        case 'networkDoctor':
          route++;return {'summary':'Текущая контрольная сеть отвечает','rows':[]};
        default:mutations++;return null;
      }
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));await tester.pumpAndSettle();
    expect(root,0);expect(route,0);expect(mutations,0);
    final details=find.text('Подробная диагностика');await _visible(tester,details);
    await tester.tap(details);await tester.pumpAndSettle();
    expect(root,0);expect(route,0);
    final rootEntry=find.text('Проверка устройств с root');await _visible(tester,rootEntry);
    await tester.tap(rootEntry);await tester.pumpAndSettle();
    final check=find.text('Проверить признаки совместимости');
    await _visible(tester,check);await tester.tap(check);await tester.pumpAndSettle();
    expect(root,1);expect(route,0);
    expect(find.text('Архитектура: ARM64 · Android API 33'),findsOneWidget);
    expect(find.text('Признак виден'),findsOneWidget);expect(find.text('Не виден приложению'),findsOneWidget);
    expect(find.textContaining('не подтверждение root'),findsOneWidget);
    final guide=find.text('Как проверить внешний модуль');
    await _visible(tester,guide);await tester.tap(guide);await tester.pumpAndSettle();
    expect(find.textContaining('Откат выполняется в вашем root-менеджере'),findsOneWidget);
    final diagnose=find.text('Проверить текущую сеть после ручной настройки');
    await _visible(tester,diagnose);await tester.tap(diagnose);await tester.pumpAndSettle();
    expect(route,1);expect(root,1);expect(mutations,0);
    expect(find.text('Текущая контрольная сеть отвечает'),findsOneWidget);
    await tester.pump(const Duration(seconds:30));expect(root,1);expect(route,1);expect(mutations,0);
    expect(tester.takeException(),isNull);await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Compatibility error stays unknown and does not request root',(tester)async{
    tester.view.physicalSize=const Size(720,2400);tester.view.devicePixelRatio=2;
    final calls=<String>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call.method);return call.method=='networkRouteStamp'?1:null;
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));await tester.pumpAndSettle();
    final details=find.text('Подробная диагностика');await _visible(tester,details);
    await tester.tap(details);await tester.pumpAndSettle();
    final rootEntry=find.text('Проверка устройств с root');await _visible(tester,rootEntry);
    await tester.tap(rootEntry);await tester.pumpAndSettle();
    expect(calls.where((c)=>c=='rootCompatibilityCheck'||c=='rootPreflight'),isEmpty);
    final check=find.text('Проверить признаки совместимости');await _visible(tester,check);
    await tester.tap(check);await tester.pumpAndSettle();
    expect(find.textContaining('Root и состояние модуля не подтверждены'),findsOneWidget);
    expect(calls.where((c)=>c=='rootCompatibilityCheck').length,1);
    expect(calls.where((c)=>!['networkReadiness','networkRouteStamp','scopedProxyStatus','rootCompatibilityCheck'].contains(c)),isEmpty);
    expect(tester.takeException(),isNull);await tester.pumpWidget(const SizedBox.shrink());
  });
}
