import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:homecinema/after_update.dart';
import 'package:homecinema/ui/after_update.dart';
import 'package:homecinema/ui/remote_pad.dart';

final identity=List.filled(64,'a').join(),clip=List.filled(64,'b').join();
Map<String,Object> snapshot({int phone=31,int tv=31,int epoch=2,int? marker,int time=400,int age=10,int stalls=1,
    String? device,String? fixture,bool full=true})=>{
  'status':'ok','identity':device??identity,'clip':fixture??clip,'phoneCode':phone,'tvCode':tv,
  'networkEpoch':epoch,'profileRevision':5,'gatewayGeneration':7,'phonePssKb':81920,
  if(marker!=null)'localPlayback':{'attemptId':marker,'benchmarkVersion':full?1:0,'status':'presented','height':360,
    'frames':2,'manifestPrepared':true,'segmentPrepared':true,'ageMs':age,'firstFrameMs':time,
    'stallCount':stalls,'stallMs':stalls==0?0:100,'tvPssKb':40960,'url':'https://private.invalid','token':'private'},
};
UpdateScope scope({int phone=31,int tv=31,int epoch=2,int? marker,int time=400,int age=10,String? device,String? fixture,bool full=true})=>
  UpdateScope.parse(snapshot(phone:phone,tv:tv,epoch:epoch,marker:marker,time:time,age:age,device:device,fixture:fixture,full:full))!;

void main(){
  test('only new full fresh exact visit; median never conflates versions or missing values',(){
    final history=UpdateHistory(),old=scope(phone:31,tv:31);
    expect(UpdateSample.video(old,scope(marker:1,full:false)),isNull);
    expect(UpdateSample.video(old,scope(marker:1,age:60001)),isNull);
    expect(UpdateSample.video(old,scope(marker:1,epoch:3)),isNull);
    expect(UpdateSample.video(scope(marker:1),scope(marker:1)),isNull);
    for(var i=1;i<=3;i++){
      final row=UpdateSample.video(old,scope(marker:i,time:[900,200,400][i-1]))!;
      expect(history.add(row),true);
      expect(history.add(row),false);
    }
    final fresh=scope(phone:32,tv:32);
    expect(UpdateHistory.median(history.previous(fresh),'firstFrameMs'),400);
    expect(UpdateHistory.median(history.latest(fresh),'firstFrameMs'),isNull);
    expect(history.previous(scope(phone:32,tv:32,device:clip)),isEmpty);
    expect(history.previous(scope(phone:32,tv:32,fixture:identity)),isEmpty);
    for(var i=4;i<=6;i++){
      history.add(UpdateSample.video(fresh,scope(phone:32,tv:32,marker:i,time:[100,300,200][i-4]))!);
    }
    final parsed=UpdateHistory.parse(history.json);
    expect(UpdateHistory.median(parsed.latest(fresh),'firstFrameMs'),200);
    expect(UpdateHistory.median(parsed.latest(fresh),'stallCount'),1);
    expect(UpdateHistory.median(parsed.latest(fresh),'phonePssKb'),81920);
    expect(parsed.json,isNot(contains('private')));
    expect(parsed.json,isNot(contains('url')));
    expect(parsed.json,isNot(contains('networkEpoch')));
  });
  test('manual warm ACK metrics separately observed, bounded store and absent old data',(){
    final history=UpdateHistory(),s=scope();
    final measurement={'clientMs':100,'queueMs':10,'invokeMs':90,'workerQueueMs':5,'nativeDispatchMs':10,'sessionMs':70,'adbMs':60};
    expect(UpdateSample.remote(s,s,{...measurement,'clientMs':99},1),isNull);
    expect(UpdateSample.remote(s,s,{...measurement,'adbMs':71},1),isNull);
    expect(UpdateSample.remote(s,scope(epoch:3),measurement,1),isNull);
    for(var i=1;i<20;i++)history.add(UpdateSample.remote(s,s,measurement,i)!);
    expect(history.samples.length,5);
    expect(history.previous(s),isEmpty);
    expect(UpdateHistory.median(history.latest(s),'adbMs'),60);
    expect(UpdateHistory.median(history.latest(s),'firstFrameMs'),isNull);
    expect(UpdateHistory.parse(history.json).samples.length,5);
  });
  testWidgets('explicit local capture, no background reader and no automatic source/start requests',(tester)async{
    const channel=MethodChannel('after-update-widget');
    final calls=<String>[];
    bool complete=false;
    var saved='';
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel,(call)async{
      calls.add(call.method);
      if(call.method=='afterUpdateRead')return saved;
      if(call.method=='afterUpdateSnapshot')return snapshot(marker:complete?2:1,full:complete);
      if(call.method=='afterUpdateSave'){saved=call.arguments['data'] as String;return true;}
      throw PlatformException(code:'unexpected');
    });
    await tester.pumpWidget(const MaterialApp(home:AfterUpdateScreen(native:channel,tvId:'id',tvName:'TCL')));
    await tester.pumpAndSettle();
    expect(calls,['afterUpdateRead','afterUpdateSnapshot']);
    await tester.pump(const Duration(minutes:2));
    expect(calls.length,2);
    complete=true;
    await tester.ensureVisible(find.text('Сохранить новый замер'));
    await tester.tap(find.text('Сохранить новый замер'));
    await tester.pumpAndSettle();
    expect(calls,['afterUpdateRead','afterUpdateSnapshot','afterUpdateSnapshot','afterUpdateSave']);
    expect(UpdateHistory.parse(saved).samples.length,1);
    await tester.tap(find.text('Сохранить новый замер'));
    await tester.pumpAndSettle();
    expect(calls.last,'afterUpdateSnapshot');
    expect(UpdateHistory.parse(saved).samples.length,1);

    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel,null);
  });
  testWidgets('remote benchmark ignores cold reply and accepts only explicit warm DOWN', (tester) async {
    const channel=MethodChannel('after-update-remote-widget');
    final observed=<Map<String,int>>[];
    final keys=<String>[];
    var count=0;
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel,(call)async{
      if(call.method=='tvRemoteOpen')return 'session';
      if(call.method=='tvRemoteClose')return true;
      if(call.method=='tvKey'){
        keys.add(call.arguments['key'] as String);
        return {'sent':true,'warm':count++>0,'connectMs':0,'commandMs':2,'elapsedMs':3,
          'workerQueueMs':1,'nativeDispatchMs':2};
      }
      throw PlatformException(code:'unexpected');
    });
    await tester.pumpWidget(MaterialApp(home:Scaffold(body:RemotePad(native:channel,id:'id',
      enabled:true,openStorage:null,openApps:null,onMeasured:observed.add))));
    await tester.tap(find.text('Вниз'));await tester.pumpAndSettle();
    expect(observed,isEmpty);
    await tester.tap(find.text('Вниз'));await tester.pumpAndSettle();
    expect(keys,['DOWN','DOWN']);expect(observed.length,1);
    expect(observed.single['workerQueueMs'],1);expect(observed.single['nativeDispatchMs'],2);
    expect(observed.single['adbMs'],2);
    expect(observed.single['queueMs']!+observed.single['invokeMs']!,observed.single['clientMs']);
    await tester.pumpWidget(const SizedBox.shrink());await tester.pumpAndSettle();
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel,null);
  });

}
