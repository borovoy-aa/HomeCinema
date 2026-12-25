import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:homecinema/ui/root_compatibility.dart';

void main(){
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel=MethodChannel('node01/root-preflight-test');
  testWidgets('root preflight requires explicit consent and never claims activation',(tester) async {
    final calls=<MethodCall>[];
    final messenger=TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(channel,(call) async {
      calls.add(call);
      return {'status':'checked','root':'yes','netAdmin':'yes','activation':'not_available'};
    });
    addTearDown(()=>messenger.setMockMethodCallHandler(channel,null));
    await tester.pumpWidget(MaterialApp(home:Scaffold(body:SingleChildScrollView(
      child:RootCompatibilityCard(native:channel,canRun:true,onNetworkTest:(){},networkResult:const SizedBox())))));
    final button=find.text('Проверить root и ядро (разрешение)');
    await tester.ensureVisible(button);
    await tester.tap(button);
    await tester.pumpAndSettle();
    expect(find.text('Проверка существующего root'),findsOneWidget);
    await tester.tap(find.text('Отмена'));
    await tester.pumpAndSettle();
    expect(calls,isEmpty);
    await tester.tap(button);
    await tester.pumpAndSettle();
    await tester.tap(find.text('Проверить'));
    await tester.pumpAndSettle();
    expect(calls.map((c)=>c.method),['rootPreflight']);
    expect(calls.single.arguments,{'consent':true});
    expect(find.text('Ответ root получен'),findsOneWidget);
    expect(find.textContaining('Встроенный запуск Zapret2 пока недоступен'),findsOneWidget);
  });
}
