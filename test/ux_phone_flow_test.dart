import 'dart:convert';
import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/domain.dart';
import 'package:homecinema/main.dart';
import 'package:homecinema/ui/online_cinema.dart';
import 'package:material_ui/material_ui.dart';

const _id = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
const _name = 'Телевизор в гостиной с очень длинным названием';
const _roots = {'home':'Главная','cinema':'Кино','television':'ТВ','streams':'Медиа','settings':'Настройки'};
const _mutations = {'start','stop','discover','deploy','connectRemote','tvKey','dropOfferToTv','personalPlaybackOffer','personalCopyOffer','scopedProxySearchCheck','onlineOwnerSearch','torrentOwnerSearch','onlinePlaybackOffer','startCast'};

Future<void> _mount(WidgetTester t, {required String route, String mode='empty',
    Size size=const Size(360,800), double scale=1, bool sources=false, GlobalKey? capture}) async {
  t.view.physicalSize=size;t.view.devicePixelRatio=1;
  t.platformDispatcher.textScaleFactorTestValue=scale;
  addTearDown(t.view.resetPhysicalSize);addTearDown(t.view.resetDevicePixelRatio);
  addTearDown(t.platformDispatcher.clearTextScaleFactorTestValue);
  final calls=<String>[];
  final messenger=t.binding.defaultBinaryMessenger;
  messenger.setMockMethodCallHandler(native,(call)async{
    calls.add(call.method);
    if(call.method=='load'){
      return switch(call.arguments['key']){
        'tvs' when mode!='empty'=>jsonEncode([{'id':_id,'name':_name,'installed':true,'host':'192.168.1.8','port':5555}]),
        'deviceScope' when mode!='empty'=>jsonEncode({'id':_id}),
        'config' when sources=>jsonEncode({...defaults(),'managedParser':true}),
        'navigationRoute'=>jsonEncode({'page':route}),
        _=>'',
      };
    }
    if(call.method=='state'){
      return mode=='stale'?null:{
        'ready':mode=='linked','active':mode=='linked','onlineReady':true,
        'linked.$_id':true,'seen.$_id':0,'ack.$_id':'1:ok','castSupported':mode=='linked','parserReady':sources,'indexersEnabled':sources?2:0,'indexersPaused':0,
      };
    }
    if(call.method=='save'||call.method=='saveNavigation')return true;
    return null;
  });
  addTearDown((){messenger.setMockMethodCallHandler(native,null);expect(calls.where(_mutations.contains),isEmpty);});
  // Use the shipped typeface, not Flutter's Ahem square glyphs, for geometry and PNG evidence.
  await t.runAsync(() async {
    await (FontLoader('Onest')..addFont(File('android/app/src/main/assets/panel/onest.ttf')
      .readAsBytes().then(ByteData.sublistView))).load();
  });
  await t.pumpWidget(RepaintBoundary(key:capture,child:const HomeCinema()));await t.pumpAndSettle();
}
Future<void> _shot(WidgetTester t, GlobalKey key,String tag) async {
  if(Platform.environment['UX_CAPTURE']!='1')return;
  await t.runAsync(() async {
    final image=await (key.currentContext!.findRenderObject()! as RenderRepaintBoundary).toImage();
    try{
      final bytes=(await image.toByteData(format:ui.ImageByteFormat.png))!;
      final dir=Directory('build/ux-phone')..createSync(recursive:true);
      File('${dir.path}/$tag.png').writeAsBytesSync(bytes.buffer.asUint8List(bytes.offsetInBytes,bytes.lengthInBytes));
    }finally{image.dispose();}
  });
}
Future<void> _reveal(WidgetTester t, Finder f)async{
  if(f.hitTestable().evaluate().isEmpty){
    await t.scrollUntilVisible(f,180,scrollable:find.byType(Scrollable).first);
    await t.ensureVisible(f);await t.pumpAndSettle();
  }
}
void main(){
  for(final pair in {'empty':'Добавить телевизор','linked':'Найти фильм','stale':'Обновить состояние'}.entries){
    testWidgets('M1 first viewport ${pair.key}: 320x640 at 200%',(t)async{
      final key=GlobalKey();
      await _mount(t,route:'home',mode:pair.key,size:const Size(320,640),scale:2,capture:key);
      await _shot(t,key,'home-${pair.key}');
      final primary=find.ancestor(of:find.text(pair.value), matching:find.byWidgetPredicate((w)=>w is FilledButton));
      expect(primary.hitTestable(),findsOneWidget,reason:'Primary must be reachable without any scroll.');
      expect(find.byKey(const ValueKey('station-monitor-entry')).hitTestable(),findsOneWidget);
      if(pair.key!='empty'){
        final picker=find.byKey(const ValueKey('home-tv-picker'));
        expect(picker.hitTestable(),findsOneWidget);
        expect(find.descendant(of:picker,matching:find.text(_name)),findsOneWidget);
      }
      expect(t.takeException(),isNull);
      await t.pumpWidget(const SizedBox.shrink());
    });
  }
  testWidgets('M1 all five named roots are visible tap targets at 200%',(t)async{
    await _mount(t,route:'home',size:const Size(320,640),scale:2);
    for(final root in _roots.entries){
      final tab=find.byKey(ValueKey('omni:${root.key}'));
      expect(tab.hitTestable(),findsOneWidget);
      final label=find.descendant(of:tab,matching:find.text(root.value));
      expect(label.hitTestable(),findsOneWidget,reason:root.value);
      expect(t.getSize(tab).width,greaterThanOrEqualTo(48));expect(t.getSize(tab).height,greaterThanOrEqualTo(48));
      await t.tap(tab);await t.pumpAndSettle();expect(t.takeException(),isNull);
    }
    await t.pumpWidget(const SizedBox.shrink());
  });
  for(final entry in {'televisions':'Настроить сервер','browser':'К запуску сервера'}.entries){
    testWidgets('M2 ${entry.key} server action opens actual server and Back restores origin',(t)async{
      await _mount(t,route:entry.key);
      final link=find.text(entry.value);await _reveal(t,link);await t.tap(link);await t.pumpAndSettle();
      expect(find.byKey(const ValueKey('page:station')),findsOneWidget);
      await t.binding.handlePopRoute();await t.pumpAndSettle();
      expect(find.byKey(ValueKey('page:${entry.key}')),findsOneWidget);
      expect(t.takeException(),isNull);await t.pumpWidget(const SizedBox.shrink());
    });
  }
  testWidgets('M3 personal library entry is not a misleading playback-only action',(t)async{
    await _mount(t,route:'files');
    // The previous entry is also inside this card; reveal the same card before asserting.
    final title=find.text('Личные медиа');await _reveal(t,title);
    final entry=find.text('Открыть медиатеку');
    expect(entry,findsOneWidget);await _reveal(t,entry);
    expect(entry.hitTestable(),findsOneWidget);
    expect(find.text('Смотреть с телефона'),findsNothing);
    expect(t.takeException(),isNull);await t.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('M4 ready Home film action reaches a query without starting any search',(t)async{
    await _mount(t,route:'home',mode:'linked');
    final action=find.text('Найти фильм');await _reveal(t,action);await t.tap(action);await t.pumpAndSettle();
    final screen=find.byType(OnlineCinemaScreen);expect(screen,findsOneWidget);
    expect(find.descendant(of:screen,matching:find.byType(TextField)).first.hitTestable(),findsOneWidget);
    await t.binding.handlePopRoute();await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('page:home')),findsOneWidget);
    await t.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('M4 media clearly separates file and cast actions before pipeline instructions',(t)async{
    await _mount(t,route:'streams',mode:'linked');
    final files=find.widgetWithText(ListTile,'Файлы');
    final cast=find.byKey(const ValueKey('media-cast-guide'));
    expect(files.hitTestable(),findsOneWidget);
    final toggle=find.descendant(of:cast,matching:find.text('Трансляции'));
    expect(toggle.hitTestable(),findsOneWidget);
    expect(find.text('1. Подключите оба устройства'),findsNothing);
    await t.tap(toggle);await t.pumpAndSettle();
    expect(find.text('1. Подключите оба устройства'),findsOneWidget);
    await t.tap(toggle);await t.pumpAndSettle();
    expect(find.text('1. Подключите оба устройства'),findsNothing);
    await t.tap(files);await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('page:files')),findsOneWidget);
    await t.binding.handlePopRoute();await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('page:streams')),findsOneWidget);
    await t.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('M4 a ready cinema offers both modes before technical details',(t)async{
    await _mount(t,route:'cinema',mode:'linked',sources:true);
    for(final text in ['Поиск онлайн','Поиск торрентов']){
      final cta=find.ancestor(of:find.text(text),matching:find.byWidgetPredicate((w)=>w is FilledButton));
      expect(cta.hitTestable(),findsOneWidget,reason:'A supported mode must be available without scrolling: $text');
    }
    expect(t.takeException(),isNull);await t.pumpWidget(const SizedBox.shrink());
  });
}
