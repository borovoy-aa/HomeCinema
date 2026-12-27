import 'dart:convert';

const _videoMetrics=['firstFrameMs','stallCount','stallMs','phonePssKb','tvPssKb'];
const _remoteMetrics=['clientMs','queueMs','invokeMs','workerQueueMs','nativeDispatchMs','sessionMs','adbMs'];
const updateMetrics=[..._videoMetrics,..._remoteMetrics];
int? bounded(Object? value,int min,int max)=>value is int&&value>=min&&value<=max?value:null;

class UpdateScope {
  const UpdateScope(this.identity,this.clip,this.phone,this.tv,this.context,this.local,this.phonePss);
  final String identity,clip,context;
  final int phone,tv;
  final Map local;
  final int? phonePss;
  String get version=>'$phone / $tv';
  static UpdateScope? parse(Object? raw){
    if(raw is! Map||raw['status']!='ok')return null;
    final id=raw['identity'],clip=raw['clip'];
    final hash=RegExp(r'^[a-f0-9]{64}$');
    if(id is! String||clip is! String||!hash.hasMatch(id)||!hash.hasMatch(clip))return null;
    final p=bounded(raw['phoneCode'],1,2147483647),t=bounded(raw['tvCode'],1,2147483647);
    final epoch=raw['networkEpoch'],profile=raw['profileRevision'],gateway=raw['gatewayGeneration'];
    if(p==null||t==null||[epoch,profile,gateway].any((n)=>n is! int||n<=0))return null;
    return UpdateScope(id,clip,p,t,'$epoch:$profile:$gateway',
      raw['localPlayback'] is Map?Map.of(raw['localPlayback']):const{},
      bounded(raw['phonePssKb'],1,16*1024*1024));
  }
  bool sameVisit(UpdateScope other)=>identity==other.identity&&clip==other.clip&&phone==other.phone&&tv==other.tv&&context==other.context;
}

class UpdateSample {
  const UpdateSample._(this.identity,this.clip,this.phone,this.tv,this.kind,this.marker,this.values);
  final String identity,clip,kind;
  final int phone,tv,marker;
  final Map<String,int> values;
  String get version=>'$phone / $tv';
  bool same(UpdateScope scope)=>identity==scope.identity&&clip==scope.clip;
  bool current(UpdateScope scope)=>same(scope)&&phone==scope.phone&&tv==scope.tv;

  static UpdateSample? video(UpdateScope before,UpdateScope after){
    final r=after.local;
    final marker=bounded(r['attemptId'],1,999999999),
      age=bounded(r['ageMs'],0,60000),
      first=bounded(r['firstFrameMs'],0,32000),
      stalls=bounded(r['stallCount'],0,100),
      wait=bounded(r['stallMs'],0,32000);
    if(!before.sameVisit(after)||r['benchmarkVersion']!=1||r['status']!='presented'||r['height']!=360||
      r['manifestPrepared']!=true||r['segmentPrepared']!=true||
      bounded(r['frames'],2,10000)==null||marker==null||marker==before.local['attemptId']||age==null||
      first==null||stalls==null||wait==null||stalls==0&&wait!=0)return null;
    return UpdateSample._(after.identity,after.clip,after.phone,after.tv,'video',marker,{
      'firstFrameMs':first,'stallCount':stalls,'stallMs':wait,
      if(after.phonePss!=null)'phonePssKb':after.phonePss!,
      if(bounded(r['tvPssKb'],1,16*1024*1024)!=null)'tvPssKb':r['tvPssKb'] as int,
    });
  }

  static UpdateSample? remote(UpdateScope before,UpdateScope after,Map<String,int> observed,int marker){
    if(!before.sameVisit(after))return null;
    return parse({'identity':after.identity,'clip':after.clip,'phone':after.phone,'tv':after.tv,
      'kind':'remote','marker':marker,'values':observed});
  }
  static UpdateSample? parse(Object? raw){
    if(raw is! Map||raw['identity'] is! String||raw['clip'] is! String||raw['values'] is! Map)return null;
    final hash=RegExp(r'^[a-f0-9]{64}$'),identity=raw['identity'] as String,clip=raw['clip'] as String;
    if(!hash.hasMatch(identity)||!hash.hasMatch(clip))return null;
    final phone=bounded(raw['phone'],1,2147483647),tv=bounded(raw['tv'],1,2147483647),marker=bounded(raw['marker'],1,8640000000000000);
    final kind=raw['kind'];
    if(phone==null||tv==null||marker==null||kind!='video'&&kind!='remote')return null;
    final src=raw['values'] as Map,out=<String,int>{};
    final keys=kind=='video'?_videoMetrics:_remoteMetrics;
    for(final key in keys){
      final value=bounded(src[key],key.endsWith('PssKb')?1:0,key.endsWith('PssKb')?16*1024*1024:key=='stallCount'?100:32000);
      if(value!=null)out[key]=value;
      else if(!key.endsWith('PssKb'))return null;
    }
    if(kind=='remote'&&(out['queueMs']!+out['invokeMs']! !=out['clientMs']||out['adbMs']!>out['sessionMs']!||
      out['workerQueueMs']!>out['nativeDispatchMs']!||out['queueMs']!>2000||out['clientMs']!>12000))return null;
    if(kind=='video'&&out['stallCount']==0&&out['stallMs']!=0)return null;
    return UpdateSample._(identity,clip,phone,tv,kind as String,marker,out);
  }
  Map<String,Object> get json=>{'identity':identity,'clip':clip,'phone':phone,'tv':tv,'kind':kind,'marker':marker,'values':values};
}

class UpdateHistory {
  UpdateHistory([List<UpdateSample>? initial]):samples=List.of(initial??[]);
  final List<UpdateSample> samples;
  static UpdateHistory parse(String raw){
    if(raw.length>16384)return UpdateHistory();
    try{
      final input=jsonDecode(raw);
      if(input is! List||input.length>30)return UpdateHistory();
      final history=UpdateHistory();
      for(final entry in input){
        final row=UpdateSample.parse(entry);
        if(row!=null)history.add(row);
      }
      return history;
    }catch(_){return UpdateHistory();}
  }
  String get json=>jsonEncode(samples.map((e)=>e.json).toList());
  bool add(UpdateSample row){
    if(samples.any((s)=>s.identity==row.identity&&s.kind==row.kind&&s.marker==row.marker))return false;
    final group=samples.where((s)=>s.identity==row.identity&&s.clip==row.clip&&s.phone==row.phone&&s.tv==row.tv&&s.kind==row.kind).toList();
    // Five most recent observations per exact version pair and kind.
    if(group.length>=5)samples.remove(group.first);
    samples.add(row);
    while(samples.length>30){samples.removeAt(0);}
    return true;
  }
  List<UpdateSample> latest(UpdateScope scope)=>samples.where((s)=>s.current(scope)).toList();
  List<UpdateSample> previous(UpdateScope scope){
    // Most recent older compatible version pair; never mix values across builds.
    final older=samples.where((s)=>s.same(scope)&&!s.current(scope)&&s.phone<=scope.phone&&s.tv<=scope.tv).toList();
    if(older.isEmpty)return const [];
    final last=older.last;
    return older.where((s)=>s.phone==last.phone&&s.tv==last.tv).toList();
  }
  static List<int> values(List<UpdateSample> data,String metric)=>[for(final row in data)if(row.values[metric]!=null)row.values[metric]!];
  static double? median(List<UpdateSample> data,String metric){
    final numbers=values(data,metric)..sort();
    if(numbers.length<3)return null;
    final i=numbers.length~/2;
    return numbers.length.isOdd?numbers[i].toDouble():(numbers[i-1]+numbers[i])/2;
  }
}
