import 'dart:convert';
import 'dart:async';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/main.dart';
import 'package:homecinema/ui/tv_toolkit_card.dart';
import 'package:material_ui/material_ui.dart';

const a = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
const b = 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb';
Map<String, dynamic> scoped(String id, int time) => {
  'id':id, 'generation':3, 'scope':8, 'epoch':12, 'revision':1, 'phoneVersion':'40',
  'inbound':{'source':'authenticated_profile','tvCode':40,'observedAt':time},
};

// Scrollable.ensureVisible can jump the scroll position before the render
// viewport has had its next layout. A tap at the old coordinate is not proof
// of an unreachable control; wait for layout, assert hit testing, then tap.
Future<void> revealAndTap(WidgetTester tester, Finder finder) async {
  await tester.ensureVisible(finder);
  await tester.pumpAndSettle();
  expect(finder.hitTestable(),findsOneWidget);
  await tester.tap(finder);
  await tester.pumpAndSettle();
}

void main() {
  test('only attributable historical inbound is displayed, never generic ACK or ADB', () {
    final t = DateTime.utc(2027,1,1);
    final ms = t.millisecondsSinceEpoch;
    final good = scoped(a,ms);
    expect(toolkitInboundTime(good,a,'40',t)?.millisecondsSinceEpoch,ms);
    for (final k in ['generation','scope','epoch','revision']) {
      expect(toolkitInboundTime({...good,k:0},a,'40',t),isNull,reason:k);
    }
    expect(toolkitInboundTime(good,b,'40',t),isNull);
    expect(toolkitInboundTime(good,a,'41',t),isNull);
    expect(toolkitInboundTime(good,a,'40',t.add(const Duration(milliseconds:150001))),isNull);
    expect(toolkitInboundTime(scoped(a,ms+1),a,'40',t),isNull);
    expect(toolkitInboundTime({...good,'inbound':{'source':'adb','observedAt':ms,'tvCode':40}},a,'40',t),isNull);
  });
  testWidgets('320dp at 200%: distinct actions; a one-way receipt never unlocks remote, file or film', (tester) async {
    tester.view.physicalSize=const Size(320,640);tester.view.devicePixelRatio=1;
    tester.platformDispatcher.textScaleFactorTestValue=2;
    addTearDown(tester.view.resetDevicePixelRatio);addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    final pressed=<String>[];
    final state={'toolkit':scoped(a,DateTime.now().millisecondsSinceEpoch),
      'version':'40','toolkitSourceCount':0,'parserReady':true};
    await tester.pumpWidget(MaterialApp(home:Scaffold(body:ListView(children:[TvToolkitCard(
      id:a, name:'Длинное название телевизора в гостиной', state:state, fresh:true,
      onRemote:()=>pressed.add('help'), onFiles:()=>pressed.add('files'), onCheck:()=>pressed.add('check'),
      onApps:null, onHistory:null, onConnect:()=>pressed.add('connect'), onSources:()=>pressed.add('sources'),
    )]))));
    expect(find.textContaining('телевизор обратился к приложению'),findsOneWidget);
    expect(find.textContaining('Пульт работает'),findsNothing);
    expect(find.textContaining('Файл сохранён'),findsNothing);
    expect(find.textContaining('Видео идёт'),findsNothing);
    for (final text in ['Пульт','Отправить файл','Проверить работу','Подробнее']) {
      await revealAndTap(tester,find.text(text));
    }
    expect(find.text('Приложения'),findsOneWidget);expect(find.text('Подключение'),findsOneWidget);
    expect(find.text('История и восстановление'),findsOneWidget);
    await revealAndTap(tester,find.text('Настроить источники'));
    expect(pressed,['help','files','check','sources']);expect(tester.takeException(),isNull);
  });

  testWidgets('actual dashboard separates a delayed card read from a new TV selection', (tester) async {
    final messenger=tester.binding.defaultBinaryMessenger;
    final calls=<String>[], reads=<String>[], remoteHistory=<String>[];
    final delayed=Completer<Map>();
    final waitingForA=Completer<void>();
    final base={'ready':true,'active':true,'version':'40','linked.$a':true,'linked.$b':true};
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call.method);
      if(call.method=='load'){
        final key=call.arguments['key'];
        if(key=='tvs')return jsonEncode([for(final id in [a,b]){'id':id,'name':'TCL','host':'192.0.2.1','port':5555,'installed':true}]);
        if(key=='deviceScope')return jsonEncode({'id':a,'global':false});
        return '';
      }
      if(call.method=='save'||call.method=='saveNavigation')return true;
      if(call.method=='tvChangeHistory'){
        remoteHistory.add(call.arguments['id'] as String);
        return <String,Object>{};
      }
      if(call.method=='state'){
        final args=call.arguments;
        final id=args is Map?args['toolkitTv']:null;
        if(id is String){
          reads.add(id);
          if(id==a&&!delayed.isCompleted){
            if(!waitingForA.isCompleted)waitingForA.complete();
            return delayed.future;
          }
        }
        return base;
      }
      return null;
    });
    addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('omni:television')));await tester.pumpAndSettle();
    if(tvToolkitEnabled){
      expect(waitingForA.isCompleted,isTrue);
      await revealAndTap(tester,find.text('Сменить'));
      expect(find.textContaining('Запись 1 из 2'),findsWidgets);
      expect(find.textContaining('Запись 2 из 2'),findsOneWidget);
      final second=find.byType(ListTile).evaluate().where((e){
        final w=e.widget as ListTile;
        return w.title is Text&&(w.title as Text).data=='TCL'&&!w.selected;
      }).single;
      await revealAndTap(tester,find.byWidget(second.widget));
      delayed.complete({...base,'toolkit':scoped(a,DateTime.now().millisecondsSinceEpoch)});
      await tester.pumpAndSettle();
      expect(reads,containsAllInOrder([a,b]));
      expect(find.textContaining('телевизор обратился к приложению'),findsNothing);
      final card=find.byKey(const ValueKey('tv-toolkit-card'));
      final remote=find.descendant(of:card,matching:find.text('Пульт'));
      await revealAndTap(tester,remote);
      expect(find.byKey(const ValueKey('remote-$b')),findsNothing,
          reason:'Opening the Toolkit remote choice must not silently enter legacy ADB.');
      expect(remoteHistory,isEmpty);
      final legacy=find.descendant(of:card,matching:find.text('Открыть пульт ADB'));
      expect(legacy, findsOneWidget);
      expect(find.textContaining('Личность ТВ не проверена'),findsOneWidget);
      // Collapse without choosing a route, then select the explicitly labelled one.
      await revealAndTap(tester,remote);
      expect(legacy,findsNothing);
      expect(remoteHistory,isEmpty);
      await revealAndTap(tester,remote);
      await revealAndTap(tester,legacy);
      expect(find.byKey(const ValueKey('remote-$b')),findsOneWidget);
      expect(find.byKey(const ValueKey('remote-$a')),findsNothing);
      expect(remoteHistory,[b]);
    }else{
      expect(reads,isEmpty);expect(calls, isNot(contains('toolkitClose')));
    }
    expect(calls.where((m)=>['tvRemoteOpen','tvKey','tvInspect','tvFileOffer','deploy','repair'].contains(m)),isEmpty);
    await tester.pumpWidget(const SizedBox.shrink());
  });
}
