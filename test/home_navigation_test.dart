import 'dart:convert';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/main.dart';
import 'package:material_ui/material_ui.dart';

void main(){
  for(final size in [const Size(320,640),const Size(360,800),const Size(412,915)]){
    for(final scale in [1.0,1.3,2.0]){
      testWidgets('Home navigation at ${size.width} × ${size.height}, text $scale',(tester)async{
        tester.view.physicalSize=size;tester.view.devicePixelRatio=1;
        tester.platformDispatcher.textScaleFactorTestValue=scale;
        addTearDown(tester.view.resetPhysicalSize);
        addTearDown(tester.view.resetDevicePixelRatio);
        addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
        const id='aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
        final calls=<MethodCall>[];
        final messenger=tester.binding.defaultBinaryMessenger;
        messenger.setMockMethodCallHandler(native,(call)async{
          calls.add(call);
          if(call.method=='load'){
            if(call.arguments['key']=='tvs')return jsonEncode([{'id':id,'name':'Телевизор в гостиной с длинным названием','host':'192.168.1.7','port':5555,'installed':true}]);
            return '';
          }
          if(call.method=='save'||call.method=='saveNavigation')return true;
          if(call.method=='state')return {
            'ready':true,'active':true,'linked.$id':true,'seen.$id':0,'ack.$id':'1:ok',
            'torrReady':true,'onlineReady':true,'castSupported':true,'panelReady':false,
            'playback.$id':{'status':'presented','height':1080},
          };
          return null;
        });
        addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
        await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
        for(final key in ['home','cinema','television','streams','settings']){
          final tab=find.byKey(ValueKey('omni:$key'));
          expect(tab.hitTestable(),findsOneWidget);
          await tester.tap(tab);await tester.pumpAndSettle();
          expect(tester.takeException(),isNull);
          await tester.drag(find.byType(Scrollable).first,const Offset(0,-350));await tester.pumpAndSettle();
          expect(tester.takeException(),isNull);
        }
        await tester.tap(find.byKey(const ValueKey('omni:home')));await tester.pumpAndSettle();
        expect(find.textContaining('Идёт просмотр'),findsNothing);
        expect(calls.where((c)=>['start','stop','deploy','tvKey','scopedProxySearchCheck'].contains(c.method)),isEmpty);
        expect(tester.takeException(),isNull);
        await tester.pumpWidget(const SizedBox.shrink());
      });
    }
  }
  testWidgets('Home shows only the selected TV real playback session',(tester)async{
    const id='aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
    const other='bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb';
    final messenger=tester.binding.defaultBinaryMessenger;
    final calls=<MethodCall>[];
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call);
      if(call.method=='load'){
        if(call.arguments['key']=='tvs')return jsonEncode([{'id':id,'name':'TCL','host':'192.168.1.7','port':5555,'installed':true}]);
        return '';
      }
      if(call.method=='save'||call.method=='saveNavigation')return true;
      if(call.method=='state')return {
        'ready':true,'active':true,'linked.$id':true,'seen.$id':0,'ack.$id':'1:ok',
        'personalPlayback':{'tvId':id,'status':'paused','title':'Личный ролик','positionMs':15000,'durationMs':60000},
        'playback.$other':{'status':'presented','height':2160},
      };
      return null;
    });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    final player=find.text('Текущий просмотр · TCL');
    await tester.ensureVisible(player);await tester.pumpAndSettle();
    expect(player,findsOneWidget);expect(find.text('Личный ролик'),findsOneWidget);
    expect(find.text('Пауза'),findsOneWidget);
    expect(find.text('Идёт просмотр'),findsNothing);
    expect(calls.where((c)=>c.method=='personalPlaybackOffer'||c.method=='personalPlaybackControl'),isEmpty);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(native,null);
  });

}
