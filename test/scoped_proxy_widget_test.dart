import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/main.dart';
import 'package:homecinema/ui/network_routes.dart';
import 'package:homecinema/ui/scoped_proxy.dart';
import 'package:material_ui/material_ui.dart';

Future<void> visible(WidgetTester tester,Finder target) async {
  await tester.scrollUntilVisible(target,180,scrollable:find.byType(Scrollable).last);
  await tester.ensureVisible(target);await tester.pumpAndSettle();
  expect(target.hitTestable(),findsOneWidget);
}
Map<String,dynamic> off()=>{'status':'off','message':'Профиль не назначен','canRevert':false,
  'sources':[
    {'id':1,'name':'Authorized fixture','eligible':true,'selection':'fixture-token'},
    {'id':2,'name':'Other fixture','eligible':false},
  ]};
Map<String,dynamic> active()=>{'status':'active','message':'Назначение подтверждено','canRevert':true,
  'sourceName':'Authorized fixture','port':1080,'sourceId':1};

void main(){
  testWidgets('Network route entry opens scoped controls without mutation', (tester)async{
    tester.view.physicalSize=const Size(360,740);tester.view.devicePixelRatio=1;
    addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
    final calls=<String>[];final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call.method);
      if(call.method=='networkRouteStamp')return 1;
      if(call.method=='scopedProxyStatus')return off();
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:NetworkRoutesScreen(native:native)));await tester.pumpAndSettle();
    final link=find.text('Профиль SOCKS5 для источника');await visible(tester,link);
    await tester.tap(link);await tester.pumpAndSettle();
    expect(find.text('SOCKS5 для источника'),findsOneWidget);
    expect(find.text('Профиль отключён'),findsOneWidget);
    expect(calls.where((c)=>c.startsWith('scopedProxy')).toList(),['scopedProxyStatus']);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });
  testWidgets('Apply and revert require confirmation and use exact selected source and local port', (tester)async{
    tester.view.physicalSize=const Size(360,800);tester.view.devicePixelRatio=1;
    addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
    final mutations=<String>[];final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'scopedProxyStatus':return off();
        case 'scopedProxyApply':
          expect(call.arguments,{'sourceId':1,'port':1080,'selection':'fixture-token','confirmed':true});
          mutations.add('apply');return active();
        case 'scopedProxyRevert':
          expect(call.arguments,{'confirmed':true});mutations.add('revert');return off();
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:ScopedProxyScreen(native:native,initialPort:1080)));await tester.pumpAndSettle();
    final dropdown=find.byKey(const ValueKey('scoped-source-0'));await visible(tester,dropdown);
    await tester.tap(dropdown);await tester.pumpAndSettle();
    await tester.tap(find.text('Authorized fixture').last);await tester.pumpAndSettle();
    final apply=find.text('Применить профиль');await visible(tester,apply);
    await tester.tap(apply);await tester.pumpAndSettle();
    expect(find.text('Применить локальный SOCKS5?'),findsOneWidget);expect(mutations,isEmpty);
    await tester.tap(find.text('Отмена').last);await tester.pumpAndSettle();
    expect(mutations,isEmpty);
    await visible(tester,apply);await tester.tap(apply);await tester.pumpAndSettle();
    await tester.tap(find.text('Применить').last);await tester.pumpAndSettle();
    expect(mutations,['apply']);expect(find.text('Профиль назначен'),findsOneWidget);
    final revert=find.text('Убрать профиль NODE01');await visible(tester,revert);
    await tester.tap(revert);await tester.pumpAndSettle();
    expect(mutations,['apply']);
    await tester.tap(find.text('Убрать профиль').last);await tester.pumpAndSettle();
    expect(mutations,['apply','revert']);expect(find.text('Профиль отключён'),findsOneWidget);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });
  testWidgets('Conflict does not claim route available or offer destructive rollback', (tester)async{
    final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async=>{
      'status':'conflict','message':'Владение не подтверждено','hasProfile':true,'canRevert':false,
    });
    await tester.pumpWidget(const MaterialApp(home:ScopedProxyScreen(native:native)));await tester.pumpAndSettle();
    expect(find.text('Изменения заблокированы'),findsOneWidget);
    expect(find.text('Применить профиль'),findsNothing);
    expect(find.text('Убрать профиль NODE01'),findsNothing);
    expect(find.text('Профиль назначен'),findsNothing);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });
  testWidgets('Embedded source consent starts no external-port or credential route and offers rollback', (tester)async{
    tester.view.physicalSize=const Size(360,800);tester.view.devicePixelRatio=1;
    addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
    final calls=<String>[],checks=<String>[];final messenger=tester.binding.defaultBinaryMessenger;
    Map<String,dynamic> embeddedOff()=>{'status':'off','message':'Профиль не назначен','canRevert':false,'embeddedAvailable':true,
      'sources':[{'id':1,'name':'Authorized fixture','eligible':true,'selection':'external-token','embeddedEligible':true,'embeddedSelection':'embedded-token'},
        {'id':2,'name':'Unverified fixture','eligible':true,'selection':'two','embeddedEligible':false}]};
    messenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'scopedProxyStatus':return embeddedOff();
        case 'scopedProxyEmbeddedApply':
          expect(call.arguments,{'sourceId':1,'profile':4,'selection':'embedded-token','confirmed':true});
          calls.add('apply');return {...active(),'mode':'embedded','profile':4,'searchSelection':'active-token'};
        case 'scopedProxySearchCheck':
          final args=call.arguments as Map;final scope=args['scope'];
          expect(args,{'sourceId':1,'scope':scope,'selection':scope=='direct'?'external-token':'active-token','query':'synthetic fixture','confirmed':true});
          checks.add(scope as String);
          return scope=='direct'?{'status':'empty','count':0,'elapsedMs':10,'detail':'Ответ'}:
            {'status':'ok','count':2,'elapsedMs':20,'profile':4,'detail':'Ответ'};
        case 'scopedProxyRevert':expect(call.arguments,{'confirmed':true});calls.add('revert');return embeddedOff();
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:ScopedProxyScreen(native:native,embeddedMode:true)));await tester.pumpAndSettle();
    expect(find.text('ByeDPI для источника'),findsOneWidget);
    expect(find.byKey(const ValueKey('scoped-proxy-port')),findsNothing);
    final dropdown=find.byKey(const ValueKey('scoped-source-0'));await visible(tester,dropdown);
    await tester.tap(dropdown);await tester.pumpAndSettle();
    await tester.tap(find.text('Authorized fixture').last);await tester.pumpAndSettle();
    final q=find.byKey(const ValueKey('scoped-query-direct'));await visible(tester,q);
    await tester.enterText(q,'synthetic fixture');await tester.pumpAndSettle();
    final direct=find.text('Проверить без профиля');await visible(tester,direct);await tester.tap(direct);await tester.pumpAndSettle();
    expect(checks,isEmpty);await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
    expect(checks,['direct']);
    final profile=find.byKey(const ValueKey('scoped-byedpi-profile'));await visible(tester,profile);
    await tester.tap(profile);await tester.pumpAndSettle();
    await tester.tap(find.text('TCP + TLS · комбинированный').last);await tester.pumpAndSettle();
    final apply=find.text('Запустить и назначить');await visible(tester,apply);
    await tester.tap(apply);await tester.pumpAndSettle();
    expect(find.text('Запустить встроенный ByeDPI для источника?'),findsOneWidget);expect(calls,isEmpty);
    await tester.tap(find.text('Применить').last);await tester.pumpAndSettle();
    expect(calls,['apply']);expect(find.text('Профиль назначен'),findsOneWidget);
    final checked=find.text('Проверить с профилем');await visible(tester,checked);await tester.tap(checked);await tester.pumpAndSettle();
    expect(checks,['direct']);await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
    expect(checks,['direct','embedded']);expect(find.textContaining('Найдено: 2'),findsOneWidget);
    // The rollback control is above the newly displayed check results.
    tester.widget<ListView>(find.byType(ListView)).controller!.jumpTo(0);await tester.pumpAndSettle();
    final revert=find.text('Убрать профиль NODE01');await visible(tester,revert);await tester.tap(revert);await tester.pumpAndSettle();
    expect(calls,['apply']);await tester.tap(find.text('Убрать профиль').last);await tester.pumpAndSettle();
    expect(calls,['apply','revert']);expect(find.text('Профиль отключён'),findsOneWidget);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

}
