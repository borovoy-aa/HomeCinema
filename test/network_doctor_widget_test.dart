import 'dart:convert';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/domain.dart';
import 'package:homecinema/main.dart';
import 'package:material_ui/material_ui.dart';

Future<void> goServerSection(WidgetTester tester,String title) async {
  final section = find.widgetWithText(ListTile, title);
  await tester.scrollUntilVisible(section, 220, scrollable: find.byType(Scrollable).first);
  await tester.ensureVisible(section);
  await tester.pumpAndSettle();
  await tester.tap(section);
  await tester.pumpAndSettle();
}
void main() {
  testWidgets('Network diagnosis runs only on explicit request and shows distinct evidence', (tester) async {
    tester.view.physicalSize = const Size(720, 2400);
    tester.view.devicePixelRatio = 2;
    final storage = <String,String>{'config':jsonEncode(defaults())};
    int checks=0,serviceCalls=0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native,(call) async {
      switch(call.method){
        case 'load': return storage[call.arguments['key']] ?? '';
        case 'state': return {'ready':true,'active':true};
        case 'metrics': return {'ramFreeMb':1800,'ramTotalMb':4096};
        case 'networkDoctor':
          checks++;
          return {'summary':'Alpine и независимый контроль отличаются',
            'rows':[
              {'name':'Linux · HTTPS','detail':'Истекло время ожидания · завершённый этап: TCP','level':'error'},
              {'name':'Linux · независимый HTTPS','detail':'HTTPS · HTTP 204','level':'ok'},
              {'name':'Linux · IPv6 HTTPS','detail':'Не проверено: DNS не подтвердил адресное семейство Alpine','level':'warn'},
            ],'note':'Это не доказательство блокировки провайдером.'};
        case 'start': case 'stop': case 'save': serviceCalls++;return true;
        default:return null;
      }
    });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await tester.tap(find.text('Сервер').last);await tester.pumpAndSettle();
    await goServerSection(tester,'Диагностика');
    expect(checks,0);
    final before=serviceCalls;
    final probe=find.text('Проверить сеть Android и Linux');
    await tester.ensureVisible(probe);await tester.pumpAndSettle();
    await tester.tap(probe);await tester.pumpAndSettle();
    expect(checks,1);
    expect(find.text('Проверка сети'),findsOneWidget);
    expect(find.text('Alpine и независимый контроль отличаются'),findsOneWidget);
    expect(find.text('Истекло время ожидания · завершённый этап: TCP'),findsOneWidget);
    expect(find.text('HTTPS · HTTP 204'),findsOneWidget);
    expect(find.text('Не проверено: DNS не подтвердил адресное семейство Alpine'),findsOneWidget);
    expect(find.text('Это не доказательство блокировки провайдером.'),findsOneWidget);
    expect(find.text('Копировать результат'),findsOneWidget);
    await tester.tap(find.text('Закрыть').last);await tester.pumpAndSettle();
    await tester.pump(const Duration(seconds:30));
    expect(checks,1);
    expect(serviceCalls,before);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Local proxy comparison is opt-in, port-only and read-only', (tester) async {
    tester.view.physicalSize=const Size(720,2400);
    tester.view.devicePixelRatio=2;
    final calls=<int>[];
    final storage=<String,String>{'config':jsonEncode(defaults())};
    int mutations=0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'load':return storage[call.arguments['key']]??'';
        case 'state':return {'ready':true,'active':true};
        case 'metrics':return {'ramFreeMb':1800,'ramTotalMb':4096};
        case 'localProxyDoctor':
          calls.add(call.arguments['port'] as int);
          expect((call.arguments as Map).keys.toList(),['port']);
          return {'summary':'Alpine ответил через SOCKS5','rows':[
            {'name':'Linux · напрямую','detail':'Истекло время ожидания','level':'error'},
            {'name':'Linux · локальный SOCKS5','detail':'HTTPS · HTTP 204','level':'ok'}
          ],'note':'Настройки источников не изменены.'};
        case 'save':case 'start':case 'stop':case 'openParserProxy':mutations++;return true;
        default:return null;
      }
    });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await tester.tap(find.text('Сервер').last);await tester.pumpAndSettle();
    await goServerSection(tester,'Диагностика');
    final before=mutations;
    final button=find.text('Проверить локальный SOCKS5');
    await tester.ensureVisible(button);await tester.pumpAndSettle();
    await tester.tap(button);await tester.pumpAndSettle();
    final action=find.widgetWithText(FilledButton,'Сравнить соединения');
    expect(tester.widget<FilledButton>(action).onPressed,isNull);
    expect(find.text('Адрес фиксирован: 127.0.0.1'),findsOneWidget);
    final field=find.byType(TextField).last;
    await tester.enterText(field,'65536');await tester.pumpAndSettle();
    expect(tester.widget<FilledButton>(action).onPressed,isNull);
    await tester.enterText(field,'18080');await tester.pumpAndSettle();
    expect(calls,isEmpty);
    await tester.tap(action);await tester.pumpAndSettle();
    expect(calls,[18080]);
    expect(find.text('Сравнение SOCKS5'),findsOneWidget);
    expect(find.text('Alpine ответил через SOCKS5'),findsOneWidget);
    expect(find.text('Настройки источников не изменены.'),findsOneWidget);
    await tester.tap(find.text('Закрыть').last);await tester.pumpAndSettle();
    expect(mutations,before);
    await tester.pumpWidget(const SizedBox.shrink());
  });
}
