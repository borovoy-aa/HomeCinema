import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/dashboard_refresh.dart';

void main() {
  test('local playback evidence redraws on result and expiry, not age', () {
    final a=normalizeDashboardState({'playback.tv':{'height':360,'status':'presented','frames':2,'ageMs':1}});
    final b=normalizeDashboardState({'playback.tv':{'height':360,'status':'presented','frames':2,'ageMs':1000}});
    expect(dashboardVisibleEqual(a,b,showHealth:false,showWifi:false),isTrue);
    expect(dashboardVisibleEqual(a,{},showHealth:false,showWifi:false),isFalse);
    final c=normalizeDashboardState({'playback.tv':{'height':1080,'status':'decoded','frames':2,'ageMs':1}});
    expect(dashboardVisibleEqual(a,c,showHealth:false,showWifi:false),isFalse);
  });

  const id='0123456789abcdef0123456789abcdef';
  Map poll(int n,{String link='confirmed',bool ready=true,int drop=0}) => {
    'ready':ready,'active':true,'seen.$id':n%40,
    'link.$id':{'linkState':link,'profileAge':n%40,'gatewayGeneration':4},
    'health':{'sampleAgeSec':n*15,'reasons':['battery'],'backend':'rust'},
    'wifiFrequency':5180,'wifiRssi':-50-n,'wifiLink':400,
    'dropProgressBytes':drop,'tvFileState':'offered','freeMb':1000-n,
  };
  test('100 unchanged visible polls suppress nested identity and hidden telemetry redraws',(){
    var last=normalizeDashboardState(poll(0));
    var redraws=0;
    for(var n=1;n<=100;n++){
      final next=normalizeDashboardState(poll(n));
      if(!dashboardVisibleEqual(last,next,showHealth:false,showWifi:false))redraws++;
      last=next;
    }
    expect(redraws,0);
    expect((last['health'] as Map)['sampleAgeSec'],1500); // hidden values kept current
    expect(dashboardVisibleEqual(last,normalizeDashboardState(poll(101)),showHealth:true,showWifi:true),isFalse);
    expect(dashboardVisibleEqual(last,normalizeDashboardState(poll(101,link:'network_changed')),showHealth:false,showWifi:false),isFalse);
    expect(dashboardVisibleEqual(last,normalizeDashboardState(poll(101,ready:false)),showHealth:false,showWifi:false),isFalse);
    expect(dashboardVisibleEqual(last,normalizeDashboardState(poll(101,drop:32768)),showHealth:false,showWifi:false),isFalse);
    expect(dashboardDataEqual({'a':[{'b':true}]},{'a':[{'b':true}]}),isTrue);
    expect(dashboardDataEqual({'a':[{'b':true}]},{'a':[{'b':false}]}),isFalse);
  });
  test('presence and warning boundaries retained, missing is not zero',(){
    final before=normalizeDashboardState({'seen.$id':150,'link.$id':{'profileAge':150,'linkState':'confirmed'}});
    final after=normalizeDashboardState({'seen.$id':151,'link.$id':{'linkState':'unknown'}});
    expect(before['seen.$id'],120);expect(after['seen.$id'],151);
    expect(dashboardVisibleEqual(before,after,showHealth:false,showWifi:false),isFalse);
    expect(normalizeDashboardState({'seen.$id':-1}).containsKey('seen.$id'),isFalse);
  });
}
