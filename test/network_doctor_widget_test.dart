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
    final entry=find.text('Сеть и доступ');await visible(tester,entry);
    await tester.tap(entry);await tester.pumpAndSettle();
    expect(find.text('Сеть и поиск'),findsOneWidget);
    expect(find.text('Проверка поиска'),findsOneWidget);
    final details=find.text('Подробная диагностика');await visible(tester,details);await tester.tap(details);await tester.pumpAndSettle();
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
    expect(find.byKey(const Key('route-proxy-port')),findsNothing);
    final details=find.text('Подробная диагностика');await visible(tester,details);await tester.tap(details);await tester.pumpAndSettle();
    final doh=find.text('Сравнить DNS через HTTPS');await visible(tester,doh);await tester.tap(doh);await tester.pumpAndSettle();
    expect(providers,[1]);expect(find.text('DoH получил A-ответ'),findsOneWidget);
    final advanced=find.text('Свой локальный прокси');await visible(tester,advanced);await tester.tap(advanced);await tester.pumpAndSettle();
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
  testWidgets('Speed is independent from search, no manual A/B or fake engines', (tester) async {
    tester.view.physicalSize=const Size(720,2400);tester.view.devicePixelRatio=2;
    final labels=<int>[];
    bool ready=false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'networkRouteStamp':return 1;
        case 'networkReadiness':return {
          'parser':{'status':'disabled','detail':'Выключен в профиле'},
          'torrent':{'status':ready?'ready':'stopped','detail':ready?'API отвечает':'Сервис остановлен'},
        };
        case 'scopedProxyStatus':return {'status':'unavailable'};
        case 'p2pMeasure':
          labels.add(call.arguments['label'] as int);
          return {'status':3,'reason':'complete','summary':'Измерение завершено','rows':[],'bytes':300000,'elapsedMs':3000};
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));await tester.pumpAndSettle();
    final action=find.widgetWithText(FilledButton,'Измерить скорость');
    await visible(tester,action);expect(tester.widget<FilledButton>(action).onPressed,isNull);
    expect(find.text('Сервис передачи не готов. Проверьте запуск сервера.'),findsOneWidget);
    ready=true;await tester.tap(find.byTooltip('Обновить состояние'));await tester.pumpAndSettle();
    await visible(tester,action);await tester.tap(action);await tester.pumpAndSettle();
    expect(labels,isEmpty);await tester.tap(find.text('Измерить').last);await tester.pumpAndSettle();
    expect(labels,[0]);
    expect(find.text('0.80 Мбит/с'),findsOneWidget);
    expect(find.text('Вариант A (ручная метка)'),findsNothing);
    expect(find.text('Локальный HTTP-прокси'),findsNothing);
    expect(tester.takeException(),isNull);await tester.pumpWidget(const SizedBox.shrink());
  });
}
