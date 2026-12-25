import 'dart:convert';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/domain.dart';
import 'package:homecinema/main.dart';
import 'package:homecinema/ui/network_routes.dart';
import 'package:material_ui/material_ui.dart';

Future<void> visible(WidgetTester tester,Finder target) async {
  if(target.hitTestable().evaluate().isEmpty){
    await tester.scrollUntilVisible(target,220,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(target);await tester.pumpAndSettle();
  }
}

void main() {
  testWidgets('Network diagnosis entry point is explicit and shows separate timestamped evidence', (tester) async {
    tester.view.physicalSize=const Size(720,2400);tester.view.devicePixelRatio=2;
    final storage=<String,String>{'config':jsonEncode(defaults())};int checks=0,serviceCalls=0,stamp=10;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'load':return storage[call.arguments['key']]??'';
        case 'state':return {'ready':true,'active':true};
        case 'metrics':return {'ramFreeMb':1800,'ramTotalMb':4096};
        case 'networkRouteStamp':return stamp;
        case 'networkDoctor':
          checks++;return {'summary':'Alpine и независимый контроль отличаются','rows':[
            {'name':'Linux · HTTPS','detail':'Истекло время ожидания · завершённый этап: TCP','level':'error'},
            {'name':'Linux · независимый HTTPS','detail':'HTTPS · HTTP 204','level':'ok'},
            {'name':'Linux · IPv6 HTTPS','detail':'Не проверено: DNS не подтвердил адресное семейство Alpine','level':'warn'}
          ],'note':'Это не доказательство блокировки провайдером.'};
        case 'start':case 'stop':case 'save':serviceCalls++;return true;
        default:return null;
      }
    });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('omni:settings')));await tester.pumpAndSettle();
    final section=find.widgetWithText(ListTile,'Диагностика');await visible(tester,section);
    await tester.tap(section);await tester.pumpAndSettle();
    final entry=find.text('Сетевые маршруты и тесты');await visible(tester,entry);
    await tester.tap(entry);await tester.pumpAndSettle();
    expect(find.text('Сетевые маршруты'),findsOneWidget);
    expect(checks,0);final before=serviceCalls;
    final probe=find.text('Проверить сеть Android и Linux');await visible(tester,probe);
    await tester.tap(probe);await tester.pumpAndSettle();expect(checks,1);
    expect(find.text('Alpine и независимый контроль отличаются'),findsOneWidget);
    expect(find.text('Истекло время ожидания · завершённый этап: TCP'),findsOneWidget);
    expect(find.text('HTTPS · HTTP 204'),findsOneWidget);
    expect(find.text('Не проверено: DNS не подтвердил адресное семейство Alpine'),findsOneWidget);
    expect(find.text('Это не доказательство блокировки провайдером.'),findsOneWidget);
    expect(find.textContaining('Замер '),findsWidgets);
    stamp=11;await tester.tap(find.byTooltip('Обновить состояние сети'));await tester.pumpAndSettle();
    expect(find.textContaining('Сеть не подтверждена или изменилась после замера'),findsOneWidget);
    await tester.pump(const Duration(seconds:30));expect(checks,1);expect(serviceCalls,before);
    expect(tester.takeException(),isNull);await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Local proxy comparison and DoH are explicit, narrow and read-only', (tester) async {
    tester.view.physicalSize=const Size(720,2400);tester.view.devicePixelRatio=2;
    final ports=<int>[],providers=<int>[];
    int mutations=0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'networkRouteStamp':return 1;
        case 'dohDoctor':
          providers.add(call.arguments['provider'] as int);
          return {'summary':'DoH получил A-ответ','rows':[],'note':'DNS Android не изменён'};
        case 'localProxyDoctor':
          ports.add(call.arguments['port'] as int);expect((call.arguments as Map).keys.toList(),['port']);
          return {'summary':'Alpine ответил через SOCKS5','rows':[
            {'name':'Linux · напрямую','detail':'Истекло время ожидания','level':'error'},
            {'name':'Linux · локальный SOCKS5','detail':'HTTPS · HTTP 204','level':'ok'}
          ],'note':'Настройки источников не изменены.'};
        case 'save':case 'start':case 'stop':case 'openParserProxy':mutations++;return true;
        default:return null;
      }
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));await tester.pumpAndSettle();
    expect(providers,isEmpty);expect(ports,isEmpty);
    final doh=find.text('Сравнить DNS через HTTPS');await visible(tester,doh);await tester.tap(doh);await tester.pumpAndSettle();
    expect(providers,[1]);expect(find.text('DoH получил A-ответ'),findsOneWidget);
    final input=find.byKey(const Key('route-proxy-port'));await visible(tester,input);
    final action=find.widgetWithText(FilledButton,'Сравнить соединения SOCKS5');
    await visible(tester,action);expect(tester.widget<FilledButton>(action).onPressed,isNull);
    await tester.enterText(input,'65536');await tester.pumpAndSettle();expect(tester.widget<FilledButton>(action).onPressed,isNull);
    await tester.enterText(input,'18080');await tester.pumpAndSettle();expect(ports,isEmpty);
    await tester.tap(action);await tester.pumpAndSettle();expect(ports,[18080]);
    expect(find.text('Alpine ответил через SOCKS5'),findsOneWidget);
    expect(find.text('Настройки источников не изменены.'),findsOneWidget);
    expect(mutations,0);expect(tester.takeException(),isNull);await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('P2P asks for authorized active test, retains two manual observations and labels unavailable engines', (tester) async {
    tester.view.physicalSize=const Size(720,2400);tester.view.devicePixelRatio=2;
    final labels=<int>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(native,(call)async{
      if(call.method=='networkRouteStamp')return 1;
      if(call.method=='p2pMeasure'){
        final label=call.arguments['label'] as int;labels.add(label);
        return {'status':3,'summary':'Измерение завершено','rows':[],'bytes':label==1?300000:600000,'elapsedMs':3000};
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));await tester.pumpAndSettle();
    final action=find.widgetWithText(FilledButton,'Измерить P2P');
    await visible(tester,action);expect(tester.widget<FilledButton>(action).onPressed,isNull);
    final checkbox=find.text('Открыт один разрешённый тестовый материал');
    await visible(tester,checkbox);await tester.tap(checkbox);await tester.pumpAndSettle();
    final select=find.widgetWithText(DropdownButton<int>,'Текущая сеть');
    await visible(tester,select);await tester.tap(select);await tester.pumpAndSettle();
    await tester.tap(find.text('Вариант A (ручная метка)').last);await tester.pumpAndSettle();
    await visible(tester,action);await tester.tap(action);await tester.pumpAndSettle();
    expect(labels,[1]);
    final selected=find.widgetWithText(DropdownButton<int>,'Вариант A (ручная метка)');
    await visible(tester,selected);await tester.tap(selected);await tester.pumpAndSettle();
    await tester.tap(find.text('Вариант B (ручная метка)').last);await tester.pumpAndSettle();
    await visible(tester,action);await tester.tap(action);await tester.pumpAndSettle();
    expect(labels,[1,2]);expect(find.text('Ручное сравнение A / B'),findsOneWidget);
    final http=find.text('Локальный HTTP-прокси');await visible(tester,http);
    expect(find.text('Ещё не встроено / не подтверждено'),findsWidgets);
    final root=find.text('Устройства с root / NFQWS2');await visible(tester,root);
    expect(tester.takeException(),isNull);await tester.pumpWidget(const SizedBox.shrink());
  });
}
