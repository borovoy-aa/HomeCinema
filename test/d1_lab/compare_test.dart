import 'dart:convert';
import 'dart:io';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/main.dart';
import 'package:material_ui/material_ui.dart';

void main(){
  const id='aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
  for(final size in [const Size(360,800),const Size(412,915)]){
    for(final scale in [1.0,2.0]){
      if(size.width==360 && scale!=1.0)continue;
      testWidgets('measured navigation ${size.width} @ $scale',(t)async{
        t.view.physicalSize=size;t.view.devicePixelRatio=1;
        t.platformDispatcher.textScaleFactorTestValue=scale;
        addTearDown(t.view.resetPhysicalSize);addTearDown(t.view.resetDevicePixelRatio);
        addTearDown(t.platformDispatcher.clearTextScaleFactorTestValue);
        final calls=<String,int>{};
        final messenger=t.binding.defaultBinaryMessenger;
        messenger.setMockMethodCallHandler(native,(c)async{
          calls.update(c.method,(n)=>n+1,ifAbsent:()=>1);
          if(c.method=='load')return switch(c.arguments['key']){
            'tvs'=>jsonEncode([{'id':id,'name':'Телевизор в гостиной с очень длинным названием','host':'192.0.2.8','port':5555,'installed':true}]),
            'deviceScope'=>jsonEncode({'id':id}),'reduceMotion'=>'true',_=>'',
          };
          if(c.method=='state')return {'ready':true,'active':true,'linked.$id':true,'seen.$id':0,'ack.$id':'1:ok','onlineReady':true};
          if(c.method=='save'||c.method=='saveNavigation')return true;
          return null;
        });
        addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
        await t.runAsync(()async{await (FontLoader('Onest')..addFont(
          File('android/app/src/main/assets/panel/onest.ttf').readAsBytes().then(ByteData.sublistView))).load();});
        Future<void> settle()async{await t.pump();await t.pump(const Duration(milliseconds:350));await t.pump();expect(t.takeException(),isNull);}
        await t.pumpWidget(const HomeCinema());await settle();
        final f=find.text('Найти фильм');
        final scroll=find.byType(Scrollable).first;
        var gestures=0;
        while(f.hitTestable().evaluate().isEmpty && gestures<25){
          await t.drag(scroll,const Offset(0,-150));await settle();gestures++;
        }
        expect(f.hitTestable(),findsOneWidget);
        await t.drag(scroll,const Offset(0,8000));await settle();
        const sequence=['cinema','television','streams','settings','home'];
        final times=<int>[];
        final timer=Stopwatch();
        for(var i=0;i<25;i++){
          for(final tab in sequence){
            final target=find.byKey(ValueKey('omni:$tab'));expect(target.hitTestable(),findsOneWidget);
            timer..reset()..start();await t.tap(target);await settle();timer.stop();
            if(i>0)times.add(timer.elapsedMicroseconds);
          }
        }
        final mutations=calls.keys.where({'start','stop','deploy','discover','personalPlaybackOffer','connectRemote','tvKey','scopedProxySearchCheck'}.contains).toList();
        expect(mutations,isEmpty);expect(times.length,120);
        final obs={'sha':Platform.environment['SUT_SHA'],'mode':const bool.fromEnvironment('NODE01_TV_TOOLKIT'),
          'viewport':size.width,'scale':scale,'firstActionScrolls':gestures,'warmHopWallUs':times,
          'warmup':5,'hops':120,'methodCounts':calls,'mutations':mutations,'kind':'host widget test, not physical end-to-end'};
        File('${Platform.environment['NODE01_PERF_OUT']}/nav-${size.width}-$scale.json')
          .writeAsStringSync(jsonEncode(obs));
        await t.pumpWidget(const SizedBox.shrink());
      });
    }
  }
}
