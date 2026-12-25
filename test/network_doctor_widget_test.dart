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
}
