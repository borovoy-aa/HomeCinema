import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../viewing_check.dart';
import 'components.dart';
import 'comparison_window.dart';
import 'cinema_status.dart';
import 'byedpi_profiles.dart';
import 'source_connections.dart';
import 'search_pause.dart';
import 'source_dns.dart';

String globalProxyLabel(Object? state)=>switch(state){
  'enabled'=>'Общий прокси Prowlarr включён. Фактический маршрут запроса не подтверждён.',
  'disabled'=>'Общий прокси Prowlarr выключен.',
  _=>'Общая настройка прокси Prowlarr не проверена.',
};

/// A single, explicit search workflow. The selected option is not the active
/// route. All native changes retain the exact source token and user consent.
class ScopedProxyScreen extends StatefulWidget {
  const ScopedProxyScreen({super.key,required this.native,this.initialPort,
    this.embeddedMode=false,this.networkEntry=false,this.cinemaEntry=false,this.returnToViewing=false,this.priorFilmSearchFailed=false,this.openDetails,this.onOpenSources,this.exactSourceId});
  final MethodChannel native;
  final int? initialPort,exactSourceId;
  final bool embeddedMode,networkEntry,cinemaEntry,returnToViewing,priorFilmSearchFailed;
  final Future<void> Function(BuildContext)? openDetails;
  final VoidCallback? onOpenSources;
  @override State<ScopedProxyScreen> createState()=>_ScopedProxyScreenState();
}

class _ScopedProxyScreenState extends State<ScopedProxyScreen> with WidgetsBindingObserver {
  Map<String,dynamic> report={},readiness={},memory={};
  int memoryRequest=0;
  bool memoryBusy=false;
  Map? get recommendation=>memory['recommendation'] is Map?memory['recommendation'] as Map:null;
  int? get recommendedProfile=>recommendation?['profile'] is int?recommendation!['profile'] as int:null;
  bool get recommendedMethodAllowed=>memory['current']==true&&
      recommendedProfile==method&&[1,2,3,4,6,7].contains(method)&&!pauseBlocked&&!statusRefreshRequired;
  bool busy=false,checking=false,measuring=false,openingDetails=false,batchChecking=false;
  // Read-only checks on up to three sources. No route mutation or retry.
  static const batchLimit=3;
  final Set<int> batchSelected={};
  final List<Map<String,dynamic>> batchResults=[];
  List<Map<String,dynamic>> batchScope=[];
  String? batchNotice;
  int batchStamp=0;
  final window=ComparisonWindow();
  // -1 = ordinary route. 0..4 are the existing native profiles.
  // 5 = the separately supplied local SOCKS5 proxy.
  int method=-1;
  final queryText=TextEditingController(text:'Big Buck Bunny');
  final searchKey=GlobalKey();
  final pauseReasonKey=GlobalKey();
  final pauseReasonFocus=FocusNode(debugLabel:'pause diagnosis');
  final scroll=ScrollController();
  final Map<String,Map<String,dynamic>> checks={};
  Map<String,dynamic>? _guided;
  // Presentation-only marker; never retain an obsolete result as evidence.
  bool _needsFreshSearch=false;
  int? checkedSource,chosen,port;
  int stamp=0,playbackStamp=0,inventoryRevision=0;
  DateTime playbackReadAt=DateTime.fromMillisecondsSinceEpoch(0);
  String? directIdentity, activeIdentity;
  DateTime statusReadAt=DateTime.now();
  Map<String,dynamic>? p2p;
  late TextEditingController portText;
  String get status=>report['status']?.toString()??'unavailable';
  bool get locked=>busy||checking||measuring||openingDetails||batchChecking||memoryBusy;
  Map get parser=>readiness['parser'] is Map?readiness['parser'] as Map:const {};
  Map get torrent=>readiness['torrent'] is Map?readiness['torrent'] as Map:const {};
  Map get online=>readiness['online'] is Map?readiness['online'] as Map:const {};
  Map get tv=>readiness['tv'] is Map?readiness['tv'] as Map:const {};
  List<Map> get playbackChecks=>stamp<=0||playbackStamp!=stamp?const []:(readiness['playbackChecks'] is List?readiness['playbackChecks'] as List:const [])
    .whereType<Map>().where((row){
      final elapsed=DateTime.now().difference(playbackReadAt).inMilliseconds;
      final existing=row['ageMs'] is num?row['ageMs'] as num:0;
      return elapsed>=0&&elapsed+existing<=(row['status']=='checking'?45000:150000)&&const [360,1080,2160].contains(row['height']);
    }).toList();
  String get localVideoSummary{
    final checks=playbackChecks;
    if(checks.isEmpty)return 'Не проверено';
    if(checks.length>1||(tv['linked'] is int&&(tv['linked'] as int)>1)){
      final shown=checks.where((r)=>r['status']=='presented').length;
      return shown>0?'Кадры выведены: $shown ТВ':'Есть результаты: ${checks.length} ТВ';
    }
    final r=checks.single;
    return switch(r['status']){
      'checking'=>'Проверяется',
      'presented'=>'Тест: ${r['height']}p',
      'decoded'=>'Декодирование: ${r['height']}p',
      'failed'=>'Ошибка теста',
      'unverified'=>'Не подтверждено',
      'cancelled'=>'Отменено',
      _=>'Не проверено',
    };
  }
  int get sourceCount=>report['sourcesEnabled'] is int?report['sourcesEnabled'] as int:
      readiness['sourcesEnabled'] is int?readiness['sourcesEnabled'] as int:-1;
  int get sourcePaused {
    final paused=readiness['sourcesPaused'];
    return readiness['sourcesEnabled']==sourceCount&&paused is int&&paused>=0&&paused<=sourceCount?paused:-1;
  }
  bool get parserReady=>parser['status']=='ready'&&sourceCount!=0;
  Map get parserDisplay=>parser['status']=='ready'&&sourceCount==0?
      {...parser,'status':'no_sources','detail':'Сервис запущен'}:parser;
  bool get torrentReady=>torrent['status']=='ready';
  List<Map> get sources=>(report['sources'] is List?(report['sources'] as List):const [])
      .whereType<Map>().where((row)=>row['id'] is int&&(widget.exactSourceId==null||row['id']==widget.exactSourceId)).take(512).toList();
  bool get embeddedAvailable=>report['embeddedAvailable']==true;
  bool sourceEligible(Map row)=>row['eligible']==true&&row['id'] is int&&row['selection'] is String;
  List<Map> get eligible=>sources.where(sourceEligible).toList();
  Map? get chosenRow{
    for(final row in eligible){if(row['id']==chosen)return row;}
    return null;
  }
  bool get canEmbedded=>report['capacityAvailable']!=false&&embeddedAvailable&&chosenRow?['embeddedEligible']==true&&chosenRow?['embeddedSelection'] is String;
  bool get active=>status=='active';
  String? get currentSelection {
    final token = status == 'off' ? (chosenRow?['selection']) : (active ? report['searchSelection'] : null);
    return token is String?token:null;
  }
  Map? get pauseRow=>status=='off'?chosenRow:active?report:null;
  String get currentKey=>status=='off'?'direct':report['mode']=='embedded'?'embedded:${report['profile']}':'external:${report['port']}';
  bool get pauseUnknown=>pauseRow?['retryAfterSeconds'] is! num&&
    (pauseRow?['pauseChecked']==false||
      (checks[currentKey]?['status']=='pause_unknown'&&fresh(checks[currentKey]!)));
  bool localFailure(Map? row)=>row!=null&&(
    const ['local_auth','local_access_denied','local_rate_limit','local_service_unavailable','local_http_rejected','unavailable'].contains(row['status'])||
    row['failureEvidence']=='local_api'&&!const ['ok','empty','backoff'].contains(row['status']));
  bool get statusRefreshRequired=>localFailure(currentCheck)&&fresh(currentCheck!);
  bool get pauseBlocked=>pauseUnknown||pauseRow?['retryAfterSeconds'] is num||
    (currentCheck?['status']=='backoff'&&!pauseCleared);
  Map<String,dynamic>? get lastGuided {
    final g=_guided;
    return g!=null&&status=='off'&&parserReady&&stamp>0&&g['_stamp']==stamp&&
      g['_source']==chosen&&g['_selection']==currentSelection&&
      g['_embeddedSelection']==chosenRow?['embeddedSelection']&&
      g['connectionOnly']==true&&g['searchDispatched']==false&&g['preflightSourceId']==chosen&&
      pauseRow?['retryAfterSeconds'] is! num&&pauseRow?['pauseChecked']!=false ? g:null;
  }
  int? get suggestedProfile {
    final value=lastGuided?['suggestedProfile'];
    return lastGuided?['connectionState']=='OK'&&value is int&&
      const [1,2,3,4,6,7].contains(value)?value:null;
  }
  bool get suggestedMethodAllowed=>suggestedProfile!=null&&suggestedProfile==method;
  bool get guidedFailed=>lastGuided!=null&&lastGuided!['connectionState']!='OK';
  bool get guidedNoResult=>lastGuided!=null&&lastGuided!['searchDispatched']==true;
  bool get guidedTcpUnavailable=>lastGuided?['connectionState']=='TCP'&&
    lastGuided?['connectionPhase']=='TCP'&&lastGuided?['searchDispatched']==false;
  bool get guidedRetryAllowed=>guidedFailed&&!guidedNoResult&&!pauseBlocked&&canEmbedded&&
    report['allRoutesReady']!=false&&pauseRow?['pauseChecked']==true&&
    const ['TCP','DNS','TLS_TRANSPORT','TIMEOUT'].contains(lastGuided?['connectionState']);
  bool get canCompareDirect=>guidedTcpUnavailable&&guidedRetryAllowed&&
    lastGuided?['directTcpFailed']==true&&lastGuided?['preflightSourceId']==chosen&&
    lastGuided?['failureEvidence']=='connection_probe'&&lastGuided?['failureCategory']=='connect';
  bool get dnsEvidence {
    final previous=checks['direct'];
    return lastGuided?['connectionState']=='DNS'&&lastGuided?['failureEvidence']=='connection_probe'&&
      lastGuided?['failureCategory']=='dns'||
      previous!=null&&fresh(previous)&&previous['failureCategory']=='dns'&&
      previous['failureEvidence']=='local_log';
  }
  // An explicit diagnostic can follow a genuine failed ordinary search.
  // Local API rejection, empty data, unknown pause or an active cooldown
  // are not evidence of a source transport problem. The diagnostic itself
  // can only recommend a profile; it cannot assign one or repeat the search.
  bool get alternativesSuggested{
    if(lastGuided!=null||pauseBlocked||statusRefreshRequired||dnsEvidence)return false;
    final baseline=checks['direct'];
    if(baseline==null||!fresh(baseline)||baseline['_androidTcpFailed']==true)return false;
    if(baseline['status']=='backoff')
      return cooldownCleared&&baseline['failureEvidence']=='local_log'&&
        const ['connect','tls','timeout'].contains(baseline['failureCategory']);
    return (baseline['status']=='timeout'||baseline['status']=='transport_error')&&
      baseline['searchDispatched']==true&&baseline['failureEvidence']=='local_log'&&
      const ['connect','tls','timeout'].contains(baseline['failureCategory']);
  }
  bool get pauseCleared=>(status=='off'||active)&&pauseRow?['pauseChecked']==true&&
    pauseRow?['retryAfterSeconds']==null&&checks[currentKey]?['status']=='backoff'&&
    fresh(checks[currentKey]!)&&checks[currentKey]?['_inventoryRevision']!=inventoryRevision;
  bool get cooldownCleared=>status=='off'&&pauseCleared;
  bool get canApply=>parserReady&&status=='off'&&chosenRow!=null&&method>=0&&!pauseBlocked&&!statusRefreshRequired&&
      (!widget.networkEntry||(suggestedMethodAllowed||recommendedMethodAllowed)&&method!=5)&&
      (method==5?port!=null:canEmbedded);

  @override void initState(){
    super.initState();WidgetsBinding.instance.addObserver(this);
    method=widget.networkEntry||widget.embeddedMode?-1:5;
    final initial=widget.initialPort;
    port=initial!=null&&initial>=1&&initial<=65535?initial:null;
    portText=TextEditingController(text:port?.toString()??'');refresh();
  }
  @override void dispose(){
    window.background();
    WidgetsBinding.instance.removeObserver(this);pauseReasonFocus.dispose();scroll.dispose();portText.dispose();queryText.dispose();super.dispose();
  }
  @override void didChangeAppLifecycleState(AppLifecycleState state){
    if(state==AppLifecycleState.resumed){
      window.resume();
      if(!locked)refresh();
    }else{
      window.background();
      if(mounted)setState((){
        clearChecks();memory={};memoryRequest++;
        if(batchChecking)batchNotice=ComparisonWindow.interrupted;
      });
    }
  }
  void clearChecks(){
    checks.clear();_guided=null;_needsFreshSearch=false;
    window.clear();batchResults.clear();batchScope=[];batchNotice=null;batchStamp=0;
    checkedSource=null;
    directIdentity=null;
    activeIdentity=null;
    if(report.containsKey('connectionState')){
      report.remove('connectionState');report.remove('notice');
    }
  }

  void editQuery(){
    final previous=pauseCleared?checks[currentKey]:null,source=chosen,selection=currentSelection;
    final key=currentKey;
    clearChecks();
    if(previous!=null&&source!=null&&selection!=null){
      checkedSource=source;
      if(status=='off')directIdentity=selection;else activeIdentity=selection;
      checks[key]={...previous,'_localPauseOnly':true};
    }
  }

  // Scope an observation to the exact source, even when Prowlarr reuses an ID.
  // A newer pause overrides older success. A failed refresh invalidates both.
  void reconcileChecks(){
    if(!parserReady || (status!='off' && !active) || checkedSource!=chosen){
      clearChecks();
      return;
    }
    if(status=='off'){
      if(chosenRow==null || directIdentity!=chosenRow?['selection']){
        clearChecks();
      }else if(chosenRow?['retryAfterSeconds'] is num && checks['direct']?['status']!='backoff'){
        clearChecks();
      }
    }else if(activeIdentity!=report['searchSelection'] ||
      (pauseRow?['retryAfterSeconds'] is num && checks[currentKey]?['status']!='backoff')){
      checks.removeWhere((key,_)=>key!='direct');
      activeIdentity=null;
    }
    final last=checks[currentKey],row=pauseRow;
    if(row?['pauseChecked']==false&&row?['retryAfterSeconds'] is! num){
      checks.remove(currentKey);_guided=null;return;
    }
    if(last!=null&&last['_inventoryRevision']!=inventoryRevision&&
        (last['status']=='pause_unknown'||localFailure(last))&&row?['pauseChecked']!=false){
      checks.remove(currentKey);return;
    }
    if(last!=null&&last['status']=='backoff'&&last['_inventoryRevision']!=inventoryRevision&&row?['pauseChecked']!=true){
      checks.remove(currentKey);
      return;
    }
    if(last!=null&&row?['retryAfterSeconds'] is num&&last['status']=='backoff'){
      final identity=verifiedPauseIdentity(row?['pauseIdentity']);
      final same=identity!=null&&identity==verifiedPauseIdentity(last['pauseIdentity']);
      if(!same&&last['_inventoryRevision']!=inventoryRevision){
        // Preserve the generic pause transition, not its old diagnostic.
        checks[currentKey]={'status':'backoff','_stamp':stamp,'_checkedAt':statusReadAt,'_inventoryRevision':inventoryRevision,
          '_route':status=='off'?methodName(-1):activeMethod,'_localPauseOnly':true,
          'retryAfterSeconds':row?['retryAfterSeconds'],if(identity!=null)'pauseIdentity':identity};
      }
    }
  }
  Future<int> currentStamp()async{
    try{return await widget.native.invokeMethod<int>('networkRouteStamp')??0;}catch(_){return 0;}
  }
  Future<Map<String,dynamic>> readReadiness()async{
    try{return await widget.native.invokeMapMethod<String,dynamic>('networkReadiness')??{};}
    catch(_){return {};}
  }

  Map<String,dynamic>? sourceArgs([Map<String,dynamic>? args])=>widget.exactSourceId==null?args:
      {...?args,'sourceSpecific':true,'sourceId':widget.exactSourceId};
  Future<void> request(String command,[Map<String,dynamic>? args]) async{
    if(locked)return;
    final previousSource=chosen??(report['sourceId'] is int?report['sourceId'] as int:null);
    final previousSelection=currentSelection,previousKey=currentKey,previousStamp=stamp,visit=window.visit;
    final previousCheck=currentCheck,previousGuide=lastGuided;
    final previousNeedsFreshSearch=_needsFreshSearch;
    setState((){busy=true;memory={};memoryRequest++;});
    try{
      final startStamp=await currentStamp();
      final ready=await readReadiness();
      final current=await currentStamp();
      final result=await widget.native.invokeMapMethod<String,dynamic>(command,sourceArgs(args));
      final endStamp=await currentStamp();
      if(!mounted)return;
      setState((){
        readiness=ready;stamp=endStamp;playbackStamp=startStamp==current&&current==endStamp?current:0;playbackReadAt=DateTime.now();statusReadAt=DateTime.now();inventoryRevision++;
        // A manual/foreground refresh reads current local state. Do not retain
        // yesterday's positive batch evidence after an unverified transition.
        window.clear();batchResults.clear();batchScope=[];batchNotice=null;batchStamp=0;
        report=result??{'status':'unavailable','message':'Нет подтверждённых данных. Повторите проверку.'};
        if(command=='scopedProxyStatus'&&(startStamp!=current||current!=endStamp)){
          clearChecks();
          report={'status':'unavailable','message':'Сеть изменилась. Обновите состояние источника.'};
          return;
        }
        if(status=='off'){
          chosen=eligible.any((row)=>row['id']==previousSource)?previousSource:null;
          if(chosen==null&&eligible.isNotEmpty)chosen=(eligible.firstWhere((row)=>row['retryAfterSeconds'] is! num,orElse:()=>eligible.first))['id'] as int;
          if(checkedSource!=null&&checkedSource!=chosen){clearChecks();}

        }else if(report['sourceId'] is int){chosen=report['sourceId'] as int;}
        batchSelected.removeWhere((id)=>!batchOffered.any((row)=>row['id']==id));
        final coherent=command=='scopedProxyStatus'&&window.accepts(visit)&&
          previousStamp>0&&previousStamp==startStamp&&startStamp==current&&current==endStamp&&
          previousSource!=null&&previousSource==chosen&&previousSelection!=null&&
          previousSelection==currentSelection&&previousKey==currentKey&&parserReady;
        if(command=='scopedProxyStatus'&&!coherent)clearChecks();
        reconcileChecks();
        if(command=='scopedProxyStatus'&&parserReady&&previousSource!=null&&
            previousSource==chosen&&previousSelection==currentSelection&&previousKey==currentKey){
          _needsFreshSearch=(previousNeedsFreshSearch||previousCheck!=null||previousGuide!=null)&&
            (!coherent||previousNeedsFreshSearch)&&currentCheck==null;
        }
        if(coherent){
          // A local snapshot can confirm that a previously observed pause
          // ended. This is not a search and cannot be exported as one.
          if(previousCheck!=null&&previousCheck['status']=='backoff'&&previousCheck['_stamp']==stamp&&
             pauseRow?['pauseChecked']==true&&pauseRow?['retryAfterSeconds']==null&&
             checks[currentKey]==null){
            checkedSource=chosen;
            if(status=='off')directIdentity=currentSelection;else activeIdentity=currentSelection;
            checks[currentKey]={...previousCheck,'_localPauseOnly':true,
              '_route':status=='off'?methodName(-1):activeMethod};
          }
          if(previousGuide!=null&&pauseRow?['retryAfterSeconds'] is! num&&pauseRow?['pauseChecked']!=false){
            _guided=previousGuide;
            if(lastGuided==null)_guided=null;
          }
        }
      });
    }catch(_){
      if(mounted)setState((){
        stamp=0;
        clearChecks();
        readiness={};
        report={'status':'unavailable','message':'Нет подтверждения операции. Обновите состояние.'};
      });
    }finally{if(mounted){setState(()=>busy=false);loadMemory();}}
  }
  Future<void> refresh()=>request('scopedProxyStatus');
  Map<String,dynamic> memoryArgs(){
    final direct=status=='off';
    return {...?sourceArgs({
      'sourceId':direct?chosen:report['sourceId'],
      'scope':direct?'direct':report['mode'],
      'selection':direct ? (chosenRow?['selection']) : report['searchSelection'],
      'networkEpoch':stamp,
    })};
  }
  Future<void> loadMemory()async{
    if(!mounted||memoryBusy||!parserReady||memoryArgs()['selection'] is! String)return;
    final request=++memoryRequest,visit=window.visit,args=memoryArgs();
    Map<String,dynamic> found={};
    try{found=await widget.native.invokeMapMethod<String,dynamic>('routeMemoryState',args)??{};}catch(_){}
    if(!mounted||request!=memoryRequest||!window.accepts(visit)||
      memoryArgs()['selection']!=args['selection']||memoryArgs()['networkEpoch']!=args['networkEpoch'])return;
    setState((){
      memory=found;
      // Local preselection only after opt-in and only while the ordinary
      // default is still selected. Explicit confirmation remains required.
      final profile=recommendedProfile;
      if(status=='off'&&method==-1&&memory['current']==true&&recommendation?['remembered']==true&&
        profile!=null&&[1,2,3,4,6,7].contains(profile)&&canEmbedded&&!pauseBlocked&&!statusRefreshRequired)method=profile;
    });
  }
  Future<void> chooseHomeMemory()async{
    if(locked)return;
    final approved=await confirm('Запомнить домашнюю сеть?',
      'NODE01 может запоминать последние успешные проверки для этой Wi-Fi. Android требует разрешение на точное местоположение для распознавания сети. Названия сети и адреса не сохраняются; запросы в фоне не выполняются.',
      'Продолжить');
    if(!mounted||locked||!approved)return;
    if(memory['permission']!=true){
      try{await widget.native.invokeMethod('routeMemoryPermission',{'confirmed':true});}catch(_){}
      return;
    }
    final visit=window.visit,before=stamp,now=await currentStamp();
    if(!mounted||!window.accepts(visit)||locked||before<=0||now!=before)return;
    await changeMemory('routeMemoryHome','confirm');
  }
  Future<void> changeMemory(String command,String action)async{
    if(locked)return;
    final visit=window.visit,args=memoryArgs(),row=recommendation;
    final now=await currentStamp();
    if(!mounted||locked||!window.accepts(visit)||
      (action!='clear'&&(now<=0||now!=args['networkEpoch']||memoryArgs()['selection']!=args['selection'])))return;
    setState((){memoryBusy=true;memoryRequest++;});
    try{
      final result=await widget.native.invokeMapMethod<String,dynamic>(command,{
        ...args,'action':action,'confirmed':true,
        if(row!=null)'profile':row['profile'],
        if(row!=null)'successAt':row['successAt'],
      });
      if(mounted&&window.accepts(visit))setState(()=>memory=result??{});
    }catch(_){if(mounted)setState(()=>memory={});}
    finally{if(mounted){setState(()=>memoryBusy=false);loadMemory();}}
  }
  Widget memoryCard(){
    if(memory.isEmpty)return const SizedBox.shrink();
    final enabled=memory['enabled']==true,current=memory['current']==true,profile=recommendedProfile;
    return Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
      if(current&&profile!=null)...[
        const SizedBox(height:10),
        nodeNote('Ранее работало в этой сети: ${methodName(profile)}. Это рекомендация, а не новый результат поиска.'),
        if(status=='off'&&canEmbedded&&[1,2,3,4,6,7].contains(profile)&&!pauseBlocked&&!statusRefreshRequired)
          nodeButton('Проверить сохранённый способ',Icons.history,locked?null:()async{
            setState(()=>method=profile);await apply();
          }),
        if(recommendation?['remembered']==true)
          TextButton(onPressed:locked?null:()=>changeMemory('routeMemoryChange','revoke'),child:const Text('Отменить запоминание способа'))
        else TextButton(onPressed:locked?null:()=>changeMemory('routeMemoryChange','remember'),child:const Text('Запомнить для этой сети')),
        TextButton(onPressed:locked?null:()=>changeMemory('routeMemoryChange','forget'),child:const Text('Удалить рекомендацию')),
      ],
      ExpansionTile(title:const Text('Память подключений'),tilePadding:EdgeInsets.zero,children:[
        nodeNote(current?'Рекомендации действуют 7 дней после успешного поиска. NODE01 не запускает поиск автоматически.':
          enabled?'Сеть не совпадает или не распознана. Выберите способ вручную.':
          'Можно сохранять успешный способ поиска для домашней сети. Это необязательно.'),
        if(!current)nodeButton(memory['permission']==true?'Подтвердить текущую Wi-Fi':'Разрешить распознавание Wi-Fi',
          Icons.wifi,locked?null:chooseHomeMemory),
        if(enabled)TextButton(onPressed:locked?null:()=>changeMemory('routeMemoryHome','clear'),child:const Text('Очистить память подключений')),
      ]),
    ]);
  }
  void goToSearch(){
    WidgetsBinding.instance.addPostFrameCallback((_){
      if(!mounted)return;
      if(widget.networkEntry&&scroll.hasClients){
        scroll.animateTo(0,duration:const Duration(milliseconds:180),curve:Curves.easeOut);
        return;
      }
      final ctx=searchKey.currentContext;
      if(ctx!=null){Scrollable.ensureVisible(ctx,duration:const Duration(milliseconds:180),alignment:.05);}
      else if(scroll.hasClients){scroll.animateTo(0,duration:const Duration(milliseconds:180),curve:Curves.easeOut);}
    });
  }

  Future<bool> confirm(String title,String detail,String action) async{
    FocusManager.instance.primaryFocus?.unfocus();
    return await showDialog<bool>(context:context,builder:(ctx)=>AlertDialog(
      title:Text(title),content:SingleChildScrollView(child:Text(detail)),actions:[
        TextButton(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
        FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:Text(action)),
      ]))??false;
  }
  String methodName(int id)=>switch(id){
    -1=>'Обычное подключение',
    0=>'Контроль прокси',
    1=>'ByeDPI · вариант 1',
    2=>'ByeDPI · вариант 2',
    3=>'ByeDPI · вариант 3',
    4=>'ByeDPI · вариант 4',
    5=>'Свой локальный прокси',
    6=>'Защищённый DNS · Cloudflare',
    7=>'Защищённый DNS · Google',
    _=>'Неизвестный способ',
  };
  String get activeMethod=>report['mode']=='embedded'&&report['profile'] is int?
      methodName(report['profile'] as int):methodName(5);
  String get sourceName=>report['sourceName']?.toString()??chosenRow?['name']?.toString()??'Источник не выбран';

  Future<void> apply() async{
    if(locked||!canApply)return;
    final visit=window.visit,consentStamp=stamp;
    final id=chosen!,targetPort=port,selectedMethod=method;
    final useEmbedded=selectedMethod!=5;
    final selected=chosenRow!;
    final selection=selected[useEmbedded?'embeddedSelection':'selection'] as String;
    final guided=widget.networkEntry&&useEmbedded;
    final query=queryText.text.trim();
    final agreed=await confirm(guided?([6,7].contains(selectedMethod)?'Проверить поиск через защищённый DNS?':'Проверить поиск через ByeDPI?'):'Применить выбранное подключение?',
      useEmbedded?'Источник: ${selected['name']}. ${methodName(selectedMethod)}. Подтвердите, что вам разрешён доступ к этому источнику. NODE01 назначит локальное подключение только выбранному источнику.  ${guided?'После назначения выполним один разрешённый запрос «$query», без скачивания.':'Поиск проверьте после назначения.'} Сеть телефона, другие источники и передача файлов не изменятся.':
      'Источник: ${selected['name']} · 127.0.0.1:$targetPort. Подтвердите, что это разрешённый источник и ваш доверенный уже запущенный локальный прокси. Прочие настройки не изменятся.',
      guided?'Применить и проверить':'Применить');
    if(!mounted||!window.accepts(visit)||!agreed||locked||!canApply||chosen!=id||port!=targetPort||method!=selectedMethod)return;
    final now=await currentStamp();
    if(!mounted||locked||!window.accepts(visit))return;
    if(now==0||now!=consentStamp||stamp!=consentStamp){setState(()=>stamp=now);return;}
    if(!canApply||chosen!=id||method!=selectedMethod||chosenRow?[useEmbedded?'embeddedSelection':'selection']!=selection)return;
    if(useEmbedded){
      await request('scopedProxyEmbeddedApply',{'sourceId':id,'profile':selectedMethod,'selection':selection,'confirmed':true,'networkEpoch':consentStamp});
    }else{
      await request('scopedProxyApply',{'sourceId':id,'port':targetPort,'selection':selection,'confirmed':true,'networkEpoch':consentStamp});
    }
    if(mounted&&active){
      goToSearch();
      if(guided&&window.accepts(visit)&&queryText.text.trim()==query&&report['sourceId']==id&&report['profile']==selectedMethod)
        await checkSearch(false,alreadyConfirmed:true);
    }
  }
  bool get canCompareDns=>parserReady&&status=='off'&&stamp>0&&chosen!=null&&
      chosenRow?['embeddedSelection'] is String&&pauseRow?['pauseChecked']==true&&
      !pauseBlocked&&!statusRefreshRequired&&dnsEvidence;
  Future<void> compareDns()async{
    if(locked||!canCompareDns)return;
    final id=chosen,token=chosenRow?['embeddedSelection'],before=stamp,visit=window.visit;
    if(!await confirm('Сравнить DNS источника?',
      'Проверим, как Android и Linux определяют адрес одного выбранного источника в текущей сети. Поиска, загрузки и изменения настроек не будет.',
      'Сравнить'))return;
    if(!mounted||locked||!window.accepts(visit)||!canCompareDns||stamp!=before||chosen!=id||chosenRow?['embeddedSelection']!=token)return;
    setState(()=>checking=true);
    Map<String,dynamic> result={'valid':false,'summary':'Результат DNS не подтверждён.'};
    try{
      result=await widget.native.invokeMapMethod<String,dynamic>('compareSourceDns',sourceArgs({
        'sourceId':id,'selection':token,'networkEpoch':before,'confirmed':true}))??result;
    }catch(_){}
    final after=await currentStamp();
    if(!mounted)return;
    setState(()=>checking=false);
    if(!window.accepts(visit)||before!=after||chosen!=id||chosenRow?['embeddedSelection']!=token){
      await refresh();return;
    }
    await showSourceDnsReport(context,result);
  }
  Future<void> autoSelect() async {
    if(locked||!(alternativesSuggested||guidedRetryAllowed)||!canEmbedded||status!='off'||pauseBlocked)return;
    final id=chosen;
    final token=chosenRow?['embeddedSelection'],directToken=currentSelection;
    final query=queryText.text.trim();
    final before=stamp,visit=window.visit;
    if(id==null||token is! String||directToken==null||query.isEmpty||before<=0)return;
    final approved=await confirm('Подобрать подключение?',
      'Проверим соединение только выбранного разрешённого источника. При необходимости проверим поддерживаемые локальные профили. Поиска, назначения профиля и загрузки не будет. Если подходящий способ подтвердится, вы сможете назначить его отдельным действием.',
      'Проверить подключение');
    if(!mounted||!window.accepts(visit)||!approved||locked||stamp!=before||chosen!=id||chosenRow?['embeddedSelection']!=token||
      currentSelection!=directToken||queryText.text.trim()!=query||pauseBlocked||
      !(alternativesSuggested||guidedRetryAllowed))return;
    setState((){checking=true;memory={};memoryRequest++;_guided=null;_needsFreshSearch=false;});
    try{
      final result=await widget.native.invokeMapMethod<String,dynamic>('autoSelectConnection',sourceArgs({
        'sourceId':id,'selection':token,'query':query,'confirmed':true,'networkEpoch':before,'connectionOnly':true}));
      final after=await currentStamp();
      if(!mounted)return;
      setState((){
        checking=false;stamp=after;statusReadAt=DateTime.now();inventoryRevision++;
        if(!window.accepts(visit)||before!=after){
          clearChecks();
          report={'status':'unavailable','message':'Проверка прервана. Обновите состояние.'};
          return;
        }
        report=result??{'status':'unavailable','message':'Нет подтверждения подключения.'};
        Map<String,dynamic>? guide;
        if(status=='off'&&report['connectionOnly']==true&&report['searchDispatched']==false&&report['searchCheck'] is! Map&&
           chosenRow?['selection']==directToken&&chosenRow?['embeddedSelection']==token&&
           report['preflightSourceId']==id&&pauseRow?['pauseChecked']!=false&&
           pauseRow?['retryAfterSeconds']==null&&queryText.text.trim()==query&&report['connectionState'] is String){
          checkedSource=id;directIdentity=directToken;
          guide={'_stamp':stamp,'_source':id,'_selection':directToken,'_embeddedSelection':token,
            '_checkedAt':DateTime.now(),
            for(final key in ['connectionOnly','suggestedProfile','connectionState','searchDispatched','failureCategory','failureEvidence','failureAction','notice','connectionAttempts','connectionPhase','directTcpFailed','preflightSourceId','tcpFailures'])
              if(report.containsKey(key))key:report[key]};
        }
        reconcileChecks();
        _guided=guide;
        if(suggestedProfile!=null)method=suggestedProfile!;
      });
      loadMemory();goToSearch();
    }catch(_){
      if(mounted)setState((){
        checking=false;stamp=0;clearChecks();
        report={'status':'unavailable','notice':'Проверка не подтверждена. Обновите состояние.'};
      });
    }
  }
  Future<void> revert() async{
    if(locked||report['canRevert']!=true)return;
    final token=report['revertSelection'];
    final id=report['sourceId'];
    if(widget.exactSourceId!=null&&(id!=widget.exactSourceId||token is! String))return;
    if(!await confirm('Вернуть обычное подключение?',
        'NODE01 удалит только собственный профиль и тег. При чужих изменениях откат остановится.', 'Вернуть'))return;
    if(!mounted||locked||report['canRevert']!=true)return;
    if(widget.exactSourceId!=null){
      if(report['revertSelection']!=token||report['sourceId']!=id)return;
      await request('scopedProxyExactRevert',{'sourceId':id,'selection':token,'confirmed':true});
      if(mounted)await refresh();
    }else{
      await request('scopedProxyRevert',{'confirmed':true});
    }
  }


  List<Map> get batchOffered=>eligible.take(24).toList();
  List<Map> get batchTargets=>batchOffered.where((row)=>batchSelected.contains(row['id'])).toList();
  bool get canBatch=>widget.networkEntry&&status=='off'&&parserReady&&stamp>0&&
      queryText.text.trim().isNotEmpty&&queryText.text.trim().length<=120&&
      batchSelected.length>=2&&batchSelected.length<=batchLimit&&batchTargets.length==batchSelected.length&&
      batchTargets.every((r)=>r['retryAfterSeconds'] is! num&&r['pauseChecked']!=false);

  Future<void> checkBatch()async{
    if(locked||!canBatch)return;
    final visit=window.visit;
    bool valid()=>mounted&&window.accepts(visit)&&ModalRoute.of(context)?.isCurrent==true;
    final query=queryText.text.trim(),before=stamp;
    final targets=batchTargets.map((r)=><String,dynamic>{
      'id':r['id'],'name':r['name']?.toString()??'Источник','selection':r['selection'],'scope':'direct',
    }).toList(growable:false);
    final approved=await confirm('Начать поиск?',
      ComparisonWindow.prompt(query,targets),
      'Проверить выбранные');
    if(!valid()||!approved||locked||!canBatch||stamp!=before||queryText.text.trim()!=query||
      targets.any((t)=>!batchTargets.any((r)=>r['id']==t['id']&&r['selection']==t['selection'])))return;
    setState((){
      clearChecks();batchChecking=true;batchScope=targets;batchNotice=null;batchStamp=before;
    });
    try{
      final ready=await readReadiness();
      final parserState=ready['parser'];
      if(!valid())return;
      if(parserState is! Map||parserState['status']!='ready'){
        setState(()=>batchNotice='Сначала запустите сервис поиска. Запросы не отправлены.');
        return;
      }
      for(final target in targets){
        if(!valid())return; // Leaving the screen stops before another dispatch.
        final actual=await currentStamp();
        if(!valid())return;
        if(actual!=before){
          setState((){stamp=actual;batchResults.clear();batchStamp=0;batchNotice='Сеть изменилась. Нужна новая проверка.';});return;
        }
        Map<String,dynamic> row;
        try{
          row=await widget.native.invokeMapMethod<String,dynamic>('scopedProxySearchCheck',{
            'sourceId':target['id'],'scope':'direct','selection':target['selection'],
            'query':query,'confirmed':true,'networkEpoch':before,
          })??{'status':'error'};
        }catch(_){row={'status':'error'};}
        if(!valid())return;
        final after=await currentStamp();
        if(!valid())return;
        if(after!=before||row['status']=='network_changed'){
          setState((){stamp=after;batchResults.clear();batchStamp=0;batchNotice='Сеть изменилась. Нужна новая проверка.';});return;
        }
        if(row['sourceId']!=target['id']||row['mode']!='direct'){
          setState(()=>batchNotice='Ответ не подтверждён; оставшиеся источники не проверялись.');return;
        }
        setState(()=>batchResults.add({...row,'name':target['name'],'_stamp':before,'_checkedAt':DateTime.now()}));
        window.expireOnce((){
          if(mounted&&batchResults.isNotEmpty)setState((){
            batchResults.clear();batchScope=[];batchNotice=ComparisonWindow.expired;batchStamp=0;
          });
        },lifetime:widget.returnToViewing?ViewingSearchEvidence.lifetime:const Duration(minutes:2));
        if(row['failureEvidence']=='local_api'||!ComparisonWindow.canContinue(row['status'])){
          if(batchResults.length<targets.length)
            setState(()=>batchNotice='Проверьте состояние поиска. Остальные источники не проверялись.');
          return;
        }
      }
    }finally{if(mounted)setState(()=>batchChecking=false);}
  }

  ViewingSearchEvidence? get batchEvidence {
    if(!widget.returnToViewing||batchStamp<=0||batchStamp!=stamp||batchScope.length<2||
       batchScope.length!=batchSelected.length||!parserReady||status!='off'||report['allRoutesReady']==false||
       batchScope.any((t)=>!batchTargets.any((r)=>r['id']==t['id']&&r['selection']==t['selection'])))return null;
    final now=DateTime.now(),rows=<ViewingSearchEvidence>[];
    for(var i=0;i<batchResults.length;i++){
      if(i>=batchScope.length)return null;
      final target=batchScope[i],raw=batchResults[i];
      final e=ViewingSearchEvidence.from(raw,source:target['id'] as int,route:'direct',epoch:batchStamp,now:now);
      if(e==null)break;
      rows.add(e);
    }
    return ViewingSearchEvidence.compared(rows,expected:batchScope.length,epoch:batchStamp,now:now);
  }
  Future<void> returnBatchEvidence()async{
    if(locked||batchEvidence==null)return;
    final visit=window.visit,before=stamp,targets=List<Map<String,dynamic>>.of(batchScope);
    bool valid()=>mounted&&window.accepts(visit)&&ModalRoute.of(context)?.isCurrent==true;
    setState(()=>busy=true);
    var accepted=false;
    try{
      final start=await currentStamp(),ready=await readReadiness();
      final current=await widget.native.invokeMapMethod<String,dynamic>('scopedProxyStatus',sourceArgs());
      final end=await currentStamp();
      if(!valid())return;
      final raw=current?['sources'];
      final ok=raw is List&&targets.every((target)=>raw.whereType<Map>().where((r)=>r['id']==target['id']).length==1&&
        raw.whereType<Map>().any((r)=>r['id']==target['id']&&sourceEligible(r)&&r['selection']==target['selection']&&
          (r['retryAfterSeconds'] is! num||batchResults.any((b)=>b['sourceId']==target['id']&&b['status']=='backoff'))));
      final p=ready['parser'];
      if(start!=before||end!=before||p is! Map||p['status']!='ready'||current?['status']!='off'||
         current?['allRoutesReady']==false||!ok)return;
      final evidence=batchEvidence;
      if(evidence!=null){accepted=true;Navigator.pop(context,evidence);}
    }catch(_){}finally{
      if(mounted&&!accepted){
        setState((){busy=false;batchResults.clear();batchScope=[];batchStamp=0;batchNotice='Источники или сеть изменились. Проверьте поиск заново.';});
      }
    }
  }

  String batchLabel(Map<String,dynamic> row){
    final count=row['count'],inline=row['inlineCount'];
    if(row['status']=='ok'&&count is int&&count>0){
      return 'Найдено: $count${inline is int?' · готовых ссылок: $inline':''}';
    }
    return switch(row['status']){
      'empty'=>'Нет результатов; доступность не подтверждена',
      'backoff'=>pausedSourceLabel(row),
      'timeout'||'transport_error'=>'Нет ответа',
      'source_missing'||'source_disabled'||'no_sources'=>'Проверьте список источников',
      'stale'=>'Источник или маршрут изменился',
      'unavailable'=>'Сервис поиска недоступен',
      _=>'Ответ не подтверждён',
    };
  }

  Widget batchCard()=>nodeCard([
    ExpansionTile(
      title:const Text('Проверить несколько источников'),tilePadding:EdgeInsets.zero,
      children:[
        nodeNote('Выберите 2–3 источника. Выполним тот же тестовый запрос по очереди, обычным подключением. Это не назначает профили и не проверяет видео.'),
        for(final row in batchOffered)
          CheckboxListTile(
            dense:true,contentPadding:EdgeInsets.zero,
            title:Text(row['name']?.toString()??'Источник',maxLines:2,overflow:TextOverflow.ellipsis),
            subtitle:row['retryAfterSeconds'] is num?Text('При последней проверке: пауза · ${pauseWait(row['retryAfterSeconds'])}'):
              row['pauseChecked']==false?const Text('Статус паузы неизвестен'):null,
            value:batchSelected.contains(row['id']),
            onChanged:locked||(!batchSelected.contains(row['id'])&&(batchSelected.length>=batchLimit||row['retryAfterSeconds'] is num||row['pauseChecked']==false))?null:(value)=>setState((){
              final id=row['id'] as int;
              if(value==true){batchSelected.add(id);}else{batchSelected.remove(id);}
              window.clear();batchResults.clear();batchScope=[];batchNotice=null;batchStamp=0;
            }),
          ),
        if(eligible.length>24)nodeNote('Показаны первые 24 доступных источника; остальные можно проверить отдельно.'),
        if(batchChecking)const LinearProgressIndicator(),
        nodeButton('Проверить выбранные источники',Icons.fact_check_outlined,!locked&&canBatch?checkBatch:null),
        if(batchStamp==stamp&&batchResults.isNotEmpty)
          for(final row in batchResults)
            ListTile(
              contentPadding:EdgeInsets.zero,
              leading:Icon(row['status']=='ok'&&row['count'] is int&&(row['count'] as int)>0?Icons.check_circle_outline:Icons.info_outline),
              title:Text(row['name']?.toString()??'Источник'),
              subtitle:Text(batchLabel(row)),
            ),
        if(batchStamp==stamp&&batchPauseNotice(batchResults,batchSelected.length)!=null)
          nodeNote(batchPauseNotice(batchResults,batchSelected.length)!),
        if(batchNotice!=null)nodeNote(batchNotice!),
        if(batchEvidence!=null)nodeButton('Вернуться с результатами сравнения',Icons.arrow_back,locked?null:returnBatchEvidence),
      ],
    ),
  ]);
  Future<void> checkSearch(bool direct,{bool alreadyConfirmed=false,bool compareDirect=false})async{
    final guide=compareDirect?lastGuided:null;
    if(compareDirect&&(!direct||alreadyConfirmed||!canCompareDirect))return;
    final visit=window.visit,approvedStamp=stamp;
    final query=queryText.text.trim();
    if(locked||!parserReady||pauseBlocked||statusRefreshRequired||query.isEmpty||query.length>120||(!alreadyConfirmed&&!compareDirect&&(guidedFailed||guidedNoResult)))return;
    final known=currentCheck;
    if(known!=null&&fresh(known)&&known['status']=='backoff'&&!pauseCleared)return;
    final int? id=direct?chosen:report['sourceId'] as int?;
    if(id==null)return;
    final scope=direct?'direct':report['mode']?.toString()??'';
    final String? token=direct ? (chosenRow?['selection'] as String?) : (report['searchSelection'] as String?);
    if(token==null||(!direct&&status!='active')||(direct&&status!='off'))return;
    final key=direct?'direct':scope=='embedded'?'embedded:${report['profile']}':'external:${report['port']}';
    final routeName=direct?methodName(-1):activeMethod;
    final agreed=compareDirect?await confirm('Сравнить с проверкой Android?',
      'Один запрос «$query» через локальный Prowlarr к источнику «$sourceName». '
      'Маршрут и проверка TLS сохранятся. Скачивания не будет. Prowlarr может приостановить источник при ошибке. '
      'Подтвердите, что вам разрешён доступ к источнику и материалу.', 'Отправить один запрос'):
      alreadyConfirmed||await confirm('Проверить поиск?',
      'Выполним один запрос к источнику «$sourceName» и посчитаем результаты. Без скачивания и открытия ссылок. Подтвердите, что вам разрешён доступ к источнику и тестовому материалу.', 'Проверить');
    if(!mounted||!window.accepts(visit)||!agreed||locked||pauseBlocked||statusRefreshRequired||queryText.text.trim()!=query||
      (compareDirect&&(!canCompareDirect||!identical(guide,lastGuided)||approvedStamp!=stamp))||
      (direct?(status!='off'||chosen!=id||chosenRow?['selection']!=token):
        (status!='active'||report['sourceId']!=id||report['searchSelection']!=token)))return;
    setState((){
      checking=true;memory={};memoryRequest++;_guided=null;_needsFreshSearch=false;
      if(checkedSource!=id||direct){clearChecks();checkedSource=id;}
      else {checks.remove(key);}
      if(direct){directIdentity=token;}else{activeIdentity=token;}
      if(direct&&widget.networkEntry)method=-1;
    });
    // This read-only preflight belongs to the same user action. If the local
    // parser stopped after opening this page, don't issue an external query.
    final readinessStamp=await currentStamp();
    final ready=await readReadiness();
    final finishReadinessStamp=await currentStamp();
    if(!mounted)return;
    setState((){readiness=ready;playbackStamp=readinessStamp==finishReadinessStamp?finishReadinessStamp:0;playbackReadAt=DateTime.now();});
    if(!parserReady){
      setState(()=>checking=false);
      goToSearch();
      return;
    }
    final before=finishReadinessStamp;
    if(!window.accepts(visit)||approvedStamp<=0||before!=approvedStamp||readinessStamp!=before){
      setState((){
        checking=false;stamp=before;clearChecks();
        report['notice']='Проверка прервана. Обновите состояние и подтвердите поиск заново.';
      });
      return;
    }
    Map<String,dynamic> result;
    try{
      result=await widget.native.invokeMapMethod<String,dynamic>('scopedProxySearchCheck',
        sourceArgs({'sourceId':id,'scope':scope,'selection':token,'query':query,'confirmed':true,'networkEpoch':before,
          if(compareDirect)'comparisonOnly':true}))??
        {'status':'error','detail':'Результат не получен.'};
    }catch(_){result={'status':'error','detail':'Ответ проверки не подтверждён.'};}
    if((compareDirect||(result.containsKey('sourceId')||result.containsKey('mode')))&&(result['status']=='ok'||result['status']=='empty')&&
        (result['sourceId']!=id||result['mode']!=scope||(compareDirect&&result['searchDispatched']!=true))){
      result={'status':'stale'};
    }
    final after=await currentStamp();
    // A previous status snapshot can show a historical pause even though the
    // explicit query completed now. Refresh local status once, not the query.
    Map<String,dynamic>? updated;
    if(direct&&chosenRow?['retryAfterSeconds'] is num&&result['status']!='backoff'){
      try{updated=await widget.native.invokeMapMethod<String,dynamic>('scopedProxyStatus',sourceArgs());}catch(_){}
    }
    if(mounted){
      setState((){
        checking=false;stamp=after;
        if(!window.accepts(visit)){
          clearChecks();
          return;
        }
        if(updated!=null){
          report=updated;
          statusReadAt=DateTime.now();inventoryRevision++;
          if(status!='off'||chosenRow?['selection']!=token){
            chosen=eligible.isEmpty ? null : eligible.first['id'] as int;
            clearChecks();
            return;
          }
        }
        if(queryText.text.trim()==query){
          // Keep per-method evidence for this source and query only. No
          // diagnosis of ISP access, or cross-network comparison, is implied.
          if(checks.length>=6)checks.remove(checks.keys.first);
          checks[key]={...result,if(compareDirect)'_androidTcpFailed':true,'_route':routeName,'_stamp':before==after?after:0,'_checkedAt':DateTime.now(),'_inventoryRevision':inventoryRevision};
        }
      });
      loadMemory();if(widget.networkEntry)goToSearch();
    }
  }

  /// A paused source can expose its correlated local error without triggering
  /// a new search if the cooldown happens to expire while this button is tapped.
  Future<void> diagnosePause() async {
    final observed=currentCheck;
    if(locked||!parserReady||observed==null||!fresh(observed)||
       observed['status']!='backoff'||pauseCleared)return;
    final direct=status=='off', scope=direct?'direct':report['mode']?.toString()??'';
    final id=direct?chosen:report['sourceId'];
    final token = direct ? (chosenRow?['selection']) : report['searchSelection'];
    if(id is! int||token is! String||stamp<=0)return;
    final visit=window.visit,before=stamp;
    final priorPauseIdentity=verifiedPauseIdentity(pauseRow?['pauseIdentity']);
    bool valid() {
      if (!mounted || !window.accepts(visit)) return false;
      if (direct) return status=='off' && chosen==id && chosenRow?['selection']==token;
      return active && report['sourceId']==id && report['searchSelection']==token;
    }
    setState(()=>checking=true);
    Map<String,dynamic>? result;
    try {
      final start=await currentStamp();
      if(!valid())return;
      if(start!=before){
        setState((){stamp=start;clearChecks();report={'status':'unavailable','message':'Сеть изменилась. Обновите состояние источника.'};});
        return;
      }
      result=await widget.native.invokeMapMethod<String,dynamic>('scopedProxySearchCheck',
        sourceArgs({'sourceId':id,'scope':scope,'selection':token,'query':'',
          'confirmed':true,'networkEpoch':before,'diagnosticOnly':true}));
      final end=await currentStamp();
      if(!valid())return;
      if(end!=before){
        setState((){stamp=end;clearChecks();report={'status':'unavailable','message':'Сеть изменилась. Обновите состояние источника.'};});
        return;
      }
      if(result?['sourceId']!=id||result?['mode']!=scope||result?['searchDispatched']!=false){
        result=null;
      }
      if(result?['status']=='backoff'||result?['status']=='pause_cleared'){
        // Keep the prior pause observation until the subsequent inventory read
        // confirms that this exact source is no longer paused.
        final value=result!['status']=='pause_cleared'?{...observed,'searchDispatched':false}:result;
        final key=direct?'direct':scope=='embedded'?'embedded:${report['profile']}':'external:${report['port']}';
        setState((){
          checkedSource=id;
          if(direct)directIdentity=token;else activeIdentity=token;
          checks[key]={...value,'_route':direct?methodName(-1):activeMethod,'_stamp':before,'_checkedAt':DateTime.now(),'_inventoryRevision':inventoryRevision};
        });
      }
    }catch(_){result=null;}
    finally{
      if(mounted)setState(()=>checking=false);
    }
    if(!valid())return;
    if(result?['status']=='backoff'&&verifiedPauseIdentity(result?['pauseIdentity'])!=null&&
        verifiedPauseIdentity(result?['pauseIdentity'])!=priorPauseIdentity){
      await refresh(); // local inventory only, no search and no retry
    }else if(result?['status']=='pause_cleared'){
      await refresh();
      if(mounted)ScaffoldMessenger.of(context).showSnackBar(SnackBar(content:Text(
        pauseCleared?'Пауза закончилась. Поиск не запускался.':
        'Поиск не запускался. Проверьте актуальное состояние источника.')));
    }else if(result?['status']!='backoff'){
      ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content:Text('Причина паузы не подтверждена. Обновите состояние источника.')));
    }
    if(!mounted||!valid()||ModalRoute.of(context)?.isCurrent!=true||pauseFailureReason(currentCheck)==null)return;
    WidgetsBinding.instance.addPostFrameCallback((_){
      if(!mounted||!valid()||ModalRoute.of(context)?.isCurrent!=true||pauseFailureReason(currentCheck)==null)return;
      final anchor=pauseReasonKey.currentContext;
      if(anchor==null)return;
      pauseReasonFocus.requestFocus();
      Scrollable.ensureVisible(anchor,alignment:.28);
    });
  }

  Future<void> measureP2p()async{
    if(locked||!torrentReady)return;
    if(!await confirm('Измерить текущую передачу?',
      'Если сейчас открыт один разрешённый материал, измерим его скорость. Ничего нового запускать или скачивать не будем. Если передачи нет, покажем это.', 'Измерить'))return;
    if(!mounted||locked||!torrentReady)return;
    setState((){measuring=true;p2p=null;});
    final before=await currentStamp();
    Map<String,dynamic> value;
    try{value=await widget.native.invokeMapMethod<String,dynamic>('p2pMeasure',{'label':0})??{};}
    catch(_){value={};}
    final after=await currentStamp();
    if(mounted)setState((){p2p={...value,'_stamp':before==after?after:0};stamp=after;measuring=false;});
  }

  Future<void> openRecovery()async{
    if(locked)return;
    final agreed=await confirm('Открыть Prowlarr?',
      'Откроются настройки локального сервиса. Посмотрите сообщение об ошибке в статусе источника или журнале. NODE01 не сбрасывает ограничение и не повторяет запросы автоматически.',
      'Открыть');
    if(!mounted||!agreed||locked)return;
    try{await widget.native.invokeMethod('openParser');}
    catch(_){if(mounted)ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content:Text('Не удалось открыть Prowlarr.')));}
  }

  String statusLabel(Map service)=>switch(service['status']){
    'ready'=>'Служба отвечает',
    'recent'=>'Недавно на связи',
    'partial'=>'Частично на связи',
    'no_sources'=>'Нет источников',
    'stopped'=>'Остановлен',
    'starting'=>'Запускается',
    'preparing'=>'Подготовка',
    'missing'=>'Не установлен',
    'disabled'=>'Выключен',
    'deferred'=>'Ожидает запуска',
    'wait_network'=>'Ожидает сеть',
    'error'=>'Ошибка',
    _=>'Не проверен',
  };
  Widget serviceRow(String label,Map value,{String? extra,bool showReadyDetail=true})=>Padding(
    padding:const EdgeInsets.symmetric(vertical:7),
    child:Row(crossAxisAlignment:CrossAxisAlignment.start,children:[
      Icon(value['status']=='ready'?Icons.check_circle_outline:Icons.info_outline,size:19),
      const SizedBox(width:10),
      Expanded(child:Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
        Text('$label · ${statusLabel(value)}',style:const TextStyle(fontSize:14,fontWeight:FontWeight.w600)),
        if(value['detail'] is String&&(showReadyDetail||value['status']!='ready'))
          Text(value['detail'] as String,style:TextStyle(fontSize:12.5,color:Theme.of(context).colorScheme.onSurfaceVariant)),
        if(extra!=null)Text(extra,style:TextStyle(fontSize:12.5,color:Theme.of(context).colorScheme.onSurfaceVariant)),
      ])),
    ]),
  );
  Widget readinessCard()=>nodeCard([
    nodeSection(Icons.dns_outlined,parserReady?'Готовность':'Проверка поиска'),
    if(!parserReady && status=='unavailable' && readiness.isEmpty && !busy)
      const Padding(padding:EdgeInsets.only(top:8),child:Text('Состояние поиска неизвестно',style:TextStyle(fontSize:20,fontWeight:FontWeight.w700)))
    else if(!parserReady)const Padding(padding:EdgeInsets.only(top:8),child:Text('Поиск недоступен',style:TextStyle(fontSize:20,fontWeight:FontWeight.w700))),
    if(busy)const LinearProgressIndicator(),
    const SizedBox(height:6),
    serviceRow('Сервис поиска',parserDisplay,showReadyDetail:false,extra:sourceCount>=0?
      sourcePaused>0?'Включено: $sourceCount · на паузе: $sourcePaused (локальное состояние)':report['sourcesEnabled'] is int?'Включено источников: $sourceCount':'Источников: $sourceCount (последние данные)':null),
    serviceRow('Сервис передачи',torrent,showReadyDetail:false,extra:'Наличие пиров и скорость проверяются отдельно.'),
    if(online.isNotEmpty)serviceRow('Онлайн',online),
    if(tv.isNotEmpty)serviceRow('Телевизор',tv),
    if(!parserReady)nodeNote(parser['status']=='ready'?
      'Нет включённых источников. Добавьте источник в настройках кинотеатра.':
      readiness.isEmpty?'Готовность сервера не подтверждена. Обновите экран.':
      parser['status']=='disabled'?'Поиск выключен в профиле. Включите Prowlarr и примените настройки.':
      'Поиск пока недоступен. Проверьте запуск сервера в разделе «Кино», затем обновите экран.'),
    if(!parserReady&&widget.onOpenSources!=null)nodeButton('Настройки поиска',Icons.settings_outlined,locked?null:goToSources),
    ExpansionTile(
      title:const Text('Состояние компонентов'),
      dense:true,visualDensity:VisualDensity.compact,tilePadding:EdgeInsets.zero,
      children:[serviceRow('Сервер',readiness['hub'] is Map?readiness['hub'] as Map:{}),
        serviceRow('Среда Linux',readiness['guest'] is Map?readiness['guest'] as Map:{})],
    ),
  ]);

  void goToSources(){
    if(locked||widget.onOpenSources==null)return;
    final callback=widget.onOpenSources!;
    Navigator.of(context).pop();callback();
  }
  String checkLabel(Map<String,dynamic> value)=>switch(value['status']){
    'ok'=>'Найдено: ${value['count']}',
    'empty'=>'Найдено: 0 (ответ Prowlarr)',
    'backoff'=>pausedSourceLabel(value),
    'pause_unknown'=>'Статус паузы неизвестен',
    'local_auth'=>'Ошибка авторизации локального API',
    'local_access_denied'=>'Локальный API отклонил доступ',
    'local_rate_limit'=>'Локальный API ограничил запросы',
    'local_service_unavailable'=>'Ошибка локального API Prowlarr',
    'local_http_rejected'=>'Локальный API отклонил запрос',
    'timeout'=>value['failureEvidence']=='local_api'?'Истекло ожидание локального API Prowlarr':'Нет ответа источника',
    'transport_error'=>value['failureEvidence']=='local_api'?'Ошибка подключения к локальному API Prowlarr':'Ошибка подключения к источнику',
    'stale'=>'Подключение изменилось',
    'unavailable'=>'Сервис поиска недоступен',
    'no_sources'=>'Нет включённых источников',
    'source_disabled'=>'Источник отключён',
    'source_missing'=>'Источник больше не настроен',
    _=>'Поиск не подтверждён',
  };
  bool fresh(Map<String,dynamic> value)=>stamp>0&&value['_stamp']==stamp;
  bool found(Map<String,dynamic> value)=>value['status']=='ok'&&value['count'] is int&&(value['count'] as int)>0;
  Map<String,dynamic>? get currentCheck {
    if(status!='off'&&!active)return null;
    final row=pauseRow,pause=row?['retryAfterSeconds'];
    final last=checks[currentKey];
    if(pause is! num&&row?['pauseChecked']==false)return {'status':'pause_unknown','_stamp':stamp,'_localPauseOnly':true};
    if(pause is! num)return last;
    final identity=verifiedPauseIdentity(row?['pauseIdentity']);
    final diagnosed=verifiedPauseIdentity(last?['pauseIdentity']);
    final at=last?['_checkedAt'],lastRevision=last?['_inventoryRevision'];
    final exact=last!=null&&fresh(last)&&last['status']=='backoff'&&checkedSource==chosen&&
      currentSelection!=null&&(status=='off'?directIdentity:activeIdentity)==currentSelection;
    final same=exact&&identity!=null&&identity==diagnosed;
    // An immediate exact diagnostic is valid, even on older bridges without
    // identities, but cannot survive a subsequent inventory refresh.
    final immediate=exact&&lastRevision==inventoryRevision&&
      (identity==null||diagnosed==null||identity==diagnosed);
    final evidence=same||immediate?last:null;
    return {'status':'backoff','_stamp':stamp,'_checkedAt':statusReadAt,'_inventoryRevision':inventoryRevision,
      if(identity!=null)'pauseIdentity':identity,
      if(pause>0)'retryAfterSeconds':pause,
      if(evidence!=null)...{
        if(evidence['searchDispatched'] is bool)'searchDispatched':evidence['searchDispatched'],
        'failureCategory':evidence['failureCategory'],'failureEvidence':evidence['failureEvidence'],
        'failureAction':evidence['failureAction'],'_diagnosedAt':at,
      }};
  }
  Map<String,dynamic>? get actualViewingCheck {
    if(status!='off'&&!active)return null;
    final raw=checks[currentKey];
    return raw?['_localPauseOnly']==true?null:raw;
  }
  ViewingSearchEvidence? viewingEvidence() {
    if(pauseCleared||pauseUnknown)return null;
    final value=actualViewingCheck;
    final id=chosen;
    if(!widget.returnToViewing||!parserReady||report['allRoutesReady']==false||id==null||checkedSource!=id||value==null)return null;
    if(status=='off'&&(directIdentity==null||directIdentity!=chosenRow?['selection']))return null;
    if(active&&(activeIdentity==null||activeIdentity!=report['searchSelection']))return null;
    if(pauseRow?['retryAfterSeconds'] is num){
      if(value['status']!='backoff')return null;
      final identity=verifiedPauseIdentity(pauseRow?['pauseIdentity']);
      if(identity==null||identity!=verifiedPauseIdentity(value['pauseIdentity']))return null;
    }
    final route=status=='off'?'direct':report['mode'];
    if(route is! String)return null;
    return ViewingSearchEvidence.from(value,source:id,route:route,epoch:stamp,now:DateTime.now());
  }
  Future<void> returnViewingEvidence() async {
    if(locked||viewingEvidence()==null)return;
    final observed=actualViewingCheck;
    final visit=window.visit;
    // Local source status / identity / pause only; never repeat search.
    await refresh();
    if(!mounted||!window.accepts(visit))return;
    final evidence=identical(observed,actualViewingCheck)?viewingEvidence():null;
    if(evidence!=null){Navigator.pop(context,evidence);return;}
    ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content:Text('Источник, сеть или результат изменились. Проверьте поиск заново.')));
  }
  String get embeddedUnavailableReason=>switch(chosenRow?['embeddedReason']){
    'engine_unavailable'=>'Встроенный ByeDPI не готов на этом устройстве.',
    'route_conflict'=>'У источника уже есть другое подключение.',
    'origin_unconfirmed'=>'Адрес источника не подтверждён для встроенного ByeDPI.',
    _=>!embeddedAvailable?'Встроенный ByeDPI не готов на этом устройстве.':
      'Совместимость адреса источника с ByeDPI не подтверждена.',
  };
  int? remainingPause(Map<String,dynamic> value){
    final seconds=value['retryAfterSeconds'];
    if(seconds is! num)return null;
    final checked=value['_checkedAt'];
    final elapsed=checked is DateTime?DateTime.now().difference(checked).inSeconds:0;
    return (seconds.toInt()-elapsed.clamp(0,seconds.toInt())).toInt();
  }
  String pauseText(Map<String,dynamic> value){
    final seconds=remainingPause(value);
    final timing=seconds==null?'Время окончания неизвестно.':
      seconds==0?'Обновите состояние паузы.':
      'Обновите состояние примерно через ${seconds<60?'$seconds сек.':'${(seconds/60).ceil()} мин.'}';
    return '$sourceName · $timing';
  }

  Widget searchOutcome(){
    final v=currentCheck;
    final valid=v!=null&&fresh(v);
    final result=valid?v['status']:null;
    final guide=lastGuided;
    final success=!checking&&!busy&&guide==null&&valid&&found(v);
    final unavailable=status=='unavailable';
    final preflight=guide!=null&&!checking;
    final pauseActive=valid&&result=='backoff'&&!pauseCleared;
    final compact=preflight||pauseActive||pauseUnknown||statusRefreshRequired;
    final title=unavailable?'Состояние поиска неизвестно':checking?'Выполняем проверку…':!parserReady?'Поиск недоступен':
      pauseUnknown?'Статус паузы неизвестен':
      preflight?(guide['connectionState']=='OK'?'Подключение проверено':'Подключение не подтверждено'):
      !valid?(v==null&&!_needsFreshSearch?'Поиск ещё не проверен':'Нужна новая проверка'):
      success?'Результаты поиска получены':
      switch(result){
        'empty'=>'В выдаче нет результатов',
        'backoff'=>pauseCleared?'Пауза закончилась':'Поиск временно приостановлен',
        'timeout'||'transport_error'=>localFailure(v)?'Локальный поиск не завершён':'Поиск не работает',
        'local_auth'||'local_access_denied'||'local_rate_limit'||'local_service_unavailable'||'local_http_rejected'=>checkLabel(v),
        _=>'Результат поиска не подтверждён',
      };
    final detail=unavailable?'Не удалось прочитать данные. Обновите состояние.':checking?'Ждём результат.':
      !parserReady?'Сначала запустите сервис поиска и подключите источники.':
      pauseUnknown?'Проверьте состояние источника. Новый поиск и подбор подключения не запускаются.':
      preflight?sourceName:
      statusRefreshRequired?(v?['detail'] is String?v!['detail'] as String:'Локальный API Prowlarr не ответил. Обновите состояние.'):
      !valid?(v==null&&!_needsFreshSearch?'Проверка покажет, возвращает ли выбранный источник результаты.':'Сеть или подключение изменились. Проверьте поиск ещё раз.'):
      v['_androidTcpFailed']==true&&result=='timeout'?'Истекло время ожидания Prowlarr. Причина сбоя во внешней сети неизвестна.':
      v['_androidTcpFailed']==true&&result=='unavailable'?'Локальный API Prowlarr не ответил. Проверьте сервис на телефоне.':
      success&&v['_androidTcpFailed']==true?'После сбоя TCP на Android Prowlarr вернул результаты. Повторять подбор не нужно.':
      success?'Проверен выбранный источник. ${active?'':'Для этого поиска дополнительный профиль не нужен.'}':
      switch(result){
        'empty'=>'Найдено: 0. Prowlarr вернул пустой ответ. Доступность источника не подтверждена. Попробуйте другой запрос.',
        'backoff'=>pauseCleared?'$sourceName · Пауза завершилась. Запустите отдельную проверку.':pauseText(v),
        'timeout'||'transport_error'=>active?'Выбранное подключение не получило ответа. Верните обычное подключение, прежде чем пробовать другой способ.':
          canEmbedded?(alternativesSuggested?'Нет ответа источника. Причину поможет уточнить отдельная проверка подключения.':
            'Результат не подтверждён. Причина отказа и доступность источника неизвестны.'): 
            'Нет ответа источника. $embeddedUnavailableReason Выберите другой источник или откройте диагностику.',
        'source_missing'||'source_disabled'||'no_sources'=>'Проверьте список источников.',
        'stale'=>'Обновите состояние и повторите поиск.',
        _=>'Проверьте подробности или откройте диагностику.',
      };
    // Settings retains the detailed audit layout and its compact controls.
    // Cinema uses the dedicated PDF card; evidence is shared, not duplicated.
    if(!widget.cinemaEntry){
      final scheme=Theme.of(context).colorScheme;
      final color=success?const Color(0xff42c995):
        compact||result=='backoff'||result=='timeout'||result=='transport_error'||result=='error'?Colors.amber:scheme.onSurfaceVariant;
      final summary=success&&v['linkCount'] is int?
        'Строк: ${v['count']}. Со ссылкой: ${v['linkCount']}. Можно выбрать: ${v['inlineCount']}. Требуют проверки ссылки: ${v['pendingLinkCount']}. Воспроизведение не проверено.':success?'Найдено: ${v['count']}. ${v['inlineCount'] is int?'Из них с готовой ссылкой: ${v['inlineCount']}. ':''}Воспроизведение ещё не проверено. ${active?'':'Для этого поиска дополнительный профиль не нужен.'}':detail;
    return Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
      Row(crossAxisAlignment:CrossAxisAlignment.start,children:[
        Icon(success?Icons.check_circle_rounded:checking?Icons.hourglass_top_rounded:
          valid?Icons.info_outline:Icons.search,color:color,size:24),
        const SizedBox(width:10),
        Expanded(child:Text(title,style:TextStyle(fontSize:20,fontWeight:FontWeight.w700,color:color))),
      ]),
      const SizedBox(height:6),
      Text(summary,style:const TextStyle(fontSize:14)),
      if(success)nodeNote('Проверен поиск, не воспроизведение.'),
      if(pauseActive)pauseExplanation(v),
      if(preflight)guidedExplanation(guide),
      if(checking)const Padding(padding:EdgeInsets.only(top:10),child:LinearProgressIndicator()),
    ]);

    }
    final inline=success&&v['inlineCount'] is int?v['inlineCount'] as int:null;
    return Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
      CinemaStatusHeader(title:title,detail:detail,caption:'КИНО · ПОИСК',pending:checking),
      if(success)...[
        CinemaStatusLine('Поиск','Найдено: ${v['count']}',tone:CinemaTone.confirmed),
        CinemaStatusLine('Готовые ссылки',inline==null?'Не посчитаны':'$inline',
          tone:inline==null?CinemaTone.unknown:inline>0?CinemaTone.confirmed:CinemaTone.attention),
        if(v['pendingLinkCount'] is int&&(v['pendingLinkCount'] as int)>0)
          nodeNote('Нужна проверка ссылок: ${v['pendingLinkCount']}. При обычном поиске NODE01 попробует их открыть.')
        else if(inline==0)nodeNote('Нечего выбрать на телефоне. Проверьте другой источник или откройте подробности.'),
        if(v['linkCount'] is int)CinemaStatusLine('Строк со ссылкой',"${v['linkCount']}"),
      ]else if(!compact)...[
        CinemaStatusLine('Источники',sourceCount>=0?(sourcePaused>=0?'На паузе: $sourcePaused из $sourceCount':'Включено: $sourceCount · паузы неизвестны'):'Не проверены',
          tone:sourceCount==0||sourcePaused>0?CinemaTone.attention:CinemaTone.unknown),
        if(tv.isNotEmpty)CinemaStatusLine('Телевизоры',statusLabel(tv),
          tone:tv['status']=='recent'?CinemaTone.confirmed:CinemaTone.unknown),
      ],
      if(!compact)CinemaStatusLine('Видео на ТВ',localVideoSummary,
        tone:playbackChecks.length==1&&playbackChecks.single['status']=='presented'?CinemaTone.confirmed:CinemaTone.unknown),
      if(success)nodeNote('Проверен поиск, не воспроизведение.'),
      if(!compact&&playbackChecks.isNotEmpty)nodeNote('Результат только для локального ролика. Онлайн и раздачи проверяются отдельно.'),
      if(success&&widget.cinemaEntry&&!widget.returnToViewing&&inline!=0)
        nodeButton('Проверить видео на ТВ',Icons.ondemand_video,locked?null:showPlaybackGuide),
      if(pauseActive)pauseExplanation(v),
      if(preflight)guidedExplanation(guide),
    ]);
  }
  Widget pauseExplanation(Map? value)=>Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
    Focus(key:pauseReasonKey,focusNode:pauseReasonFocus,skipTraversal:true,
      child:Semantics(liveRegion:true,child:Text(pauseFailureReason(value)??'Причина исходной ошибки пока не подтверждена.'))),
    if(pauseFailureAction(value) case final String action)nodeNote(action),
    if(value?['searchDispatched']==false)const Text('Запрос поиска не отправлялся.'),
  ]);
  List<Widget> pauseDetails(Map? value){
    final diagnosedAt=value?['_diagnosedAt'];
    return [
    nodeNote(value?['searchDispatched']==true?
      'Локальный запрос завершился паузой; отправка источнику не подтверждена.':
      'Пауза подтверждена локальным Prowlarr. Проверки состояния не сбрасывают её.'),
    if(diagnosedAt is DateTime&&pauseFailureReason(value)!=null)
      nodeNote('Причина установлена при проверке в ${TimeOfDay.fromDateTime(diagnosedAt).format(context)}.'),
    nodeNote('Контрольный тест ByeDPI не меняет подключение поиска.'),
    TextButton.icon(onPressed:locked?null:openRecovery,icon:const Icon(Icons.info_outline),label:const Text('Сведения Prowlarr')),
    ];
  }
  Widget guidedExplanation(Map guide)=>Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
    Text(connectionProbeReason(guide)),
    if(guidedTcpUnavailable)
      nodeNote('Соединение не дошло до TLS. Профили ByeDPI не проверялись для этого источника и не исправляют отсутствие TCP-соединения.'),
    if(guide['directTcpFailed']==true&&guide['tcpFailures'] is List)
      nodeNote('Android · IPv4 · порт 443. Ошибки по адресам в порядке проверки — ${(guide['tcpFailures'] as List).take(3).map((kind)=>switch(kind){
        'timeout'=>'тайм-аут','no_route'=>'нет маршрута','connect'=>'сбой соединения',_=>'ошибка сокета',
      }).join(', ')}.'),
    if(guide['searchDispatched']==false)const Text('Новый поиск не отправлен.')
    else const Text('Результат поиска не подтверждён.'),
    if(guide['failureAction'] is String&&guide['failureAction'].toString().isNotEmpty)
      nodeNote(guide['failureAction'] as String),
  ]);
  List<Widget> guidedDetails(Map guide)=>[
    if(guide['notice'] is String)nodeNote(guide['notice'] as String),
    if(guide['connectionAttempts'] is int)nodeNote('Проверок профиля: ${guide['connectionAttempts']}.'),
    if(guide['_checkedAt'] is DateTime)
      nodeNote('Последняя попытка: ${TimeOfDay.fromDateTime(guide['_checkedAt'] as DateTime).format(context)}.'),
    nodeNote('Это проверка подключения, не воспроизведения. Повторный поиск не запускается автоматически.'),
  ];
  Widget checkRow(Map<String,dynamic> value)=>ListTile(
    contentPadding:EdgeInsets.zero,dense:true,
    leading:Icon(found(value)&&fresh(value)?Icons.check_circle_outline:Icons.info_outline),
    title:Text("${value['_route']} · ${checkLabel(value)}"),
    subtitle:Text(fresh(value)?'Длительность проверки: ${value['elapsedMs']??0} мс':
      'Сеть не подтверждена или изменилась. Повторите проверку.'),
  );

  Widget searchCard(){
    if(!parserReady)return nodeCard([
      nodeSection(Icons.search,'Проверка поиска'),
      searchOutcome(),
    ],focus:true);
    final direct=status=='off';
    final usable=(direct||active)&&report['allRoutesReady']!=false;
    final hasSelection=direct?chosenRow!=null:report['searchSelection'] is String;
    final observed=currentCheck;
    final paused=observed!=null&&fresh(observed)&&observed['status']=='backoff'&&!pauseCleared;
    final guide=lastGuided;
    return KeyedSubtree(key:searchKey,child:nodeCard([
      if(!widget.cinemaEntry)nodeSection(Icons.search,'Проверка поиска'),
      if(widget.priorFilmSearchFailed && observed==null && guide==null)
        nodeNote('Предыдущий поиск фильма не завершён. Причина для конкретного источника неизвестна. Ниже отдельная контрольная проверка, она ещё не запускалась.'),
      searchOutcome(),
      if(guide==null&&!paused&&report['notice'] is String)nodeNote(report['notice'] as String),
      if(pauseUnknown||statusRefreshRequired)
        nodeButton('Обновить состояние источника',Icons.refresh,locked?null:refresh)
      else if(paused)...[
        if(pauseFailureReason(observed)==null)...[
          nodeButton('Уточнить причину паузы',Icons.info_outline,locked?null:diagnosePause),
          TextButton.icon(onPressed:locked?null:refresh,icon:const Icon(Icons.refresh),
            label:const Text('Обновить состояние источника')),
        ]else nodeButton('Обновить состояние источника',Icons.refresh,locked?null:refresh),
      ]else if(suggestedProfile!=null)...[
        nodeNote('Проверено подключение: ${methodName(suggestedProfile!)}. Назначение и поиск ещё не выполнены.'),
        nodeButton(suggestedProfile==6||suggestedProfile==7?'Проверить через защищённый DNS':'Проверить через ByeDPI',
          Icons.search,locked?null:()async{setState(()=>method=suggestedProfile!);await apply();}),
      ]else if(canCompareDns)
        nodeButton('Сравнить DNS Android и Linux',Icons.network_check,locked?null:compareDns)
      else if(guidedTcpUnavailable)...[
        if(canCompareDirect)...[
          nodeNote('Проверка Android не показывает, сможет ли Prowlarr выполнить поиск.'),
          nodeButton('Проверить через Prowlarr',Icons.search,locked||queryText.text.trim().isEmpty?null:()=>checkSearch(true,compareDirect:true)),
        ]else
          nodeButton('Обновить состояние источника',Icons.refresh,locked?null:refresh),
        if(widget.exactSourceId==null)
          TextButton.icon(onPressed:locked?null:openSourceConnections,icon:const Icon(Icons.list_alt),label:const Text('Посмотреть другие источники')),
        if(guidedRetryAllowed)
          TextButton.icon(onPressed:locked?null:()=>autoSelect(),icon:const Icon(Icons.refresh),
            label:const Text('Повторить после изменения подключения')),
      ]else if(guidedFailed||guidedNoResult)
        if(guidedRetryAllowed)
          nodeButton('Повторить проверку подключения',Icons.refresh,locked?null:()=>autoSelect())
        else nodeButton('Обновить состояние источника',Icons.refresh,locked?null:refresh)
      else if(widget.networkEntry&&alternativesSuggested&&canEmbedded&&status=='off')...[
        const Text('Другой способ подключения',style:TextStyle(fontWeight:FontWeight.w600)),
        nodeNote('Сначала проверим соединение, без назначения профиля и нового поиска.'),
        nodeButton('Подобрать подключение',Icons.auto_fix_high,locked?null:autoSelect),
      ],
      const Divider(height:24),
      if(active)Text('$sourceName · $activeMethod'),
      if(direct)...[nodeNote('Без профиля NODE01'),const SizedBox(height:8)],
      if(direct&&widget.exactSourceId!=null)Text(sourceName),
      if(direct&&widget.exactSourceId==null)DropdownButtonFormField<int>(
        key:ValueKey('scoped-source-${chosen??0}'),initialValue:chosen,
        isExpanded:true,decoration:const InputDecoration(labelText:'Источник'),
        items:[for(final row in sources)
          DropdownMenuItem<int>(value:row['id'] as int?,enabled:sourceEligible(row),
            child:Text(!sourceEligible(row)?'${row['name']} · недоступен':
              row['retryAfterSeconds'] is num?'${row['name']} · пауза (${pauseWait(row['retryAfterSeconds'])})':'${row['name']}',
              maxLines:2,overflow:TextOverflow.ellipsis))],
        onChanged:locked||eligible.isEmpty?null:(value){setState((){chosen=value;method=widget.networkEntry?-1:method;clearChecks();memory={};memoryRequest++;});loadMemory();},
      ),
      if(direct&&widget.exactSourceId!=null&&report['capacityAvailable']==false)
        nodeNote('Все отдельные подключения заняты или требуют восстановления. Обычный поиск можно проверить, если источник доступен.'),
      if(direct&&eligible.isEmpty)...[
        nodeNote(report['searchState']=='no_eligible'?'Включённые источники не подходят для этой проверки.':
          'Нет доступного для проверки источника. Проверьте настройки источников.'),
        if(parserReady&&widget.onOpenSources!=null)nodeButton('Настройки поиска',Icons.settings_outlined,locked?null:goToSources),
      ],
      if(usable&&hasSelection&&!paused&&!pauseUnknown&&!statusRefreshRequired&&!guidedFailed&&!guidedNoResult)...[
        if(widget.priorFilmSearchFailed)nodeNote('Big Buck Bunny — контрольное название, а не ваш предыдущий запрос.'),
        const SizedBox(height:12),
        TextField(key:const ValueKey('scoped-query'),controller:queryText,maxLength:120,
          enabled:!locked&&!paused&&!guidedFailed&&!guidedNoResult,decoration:const InputDecoration(labelText:'Тестовый запрос',hintText:'Название разрешённого материала',counterText:''),
          onChanged:(_)=>setState(editQuery)),

        nodeButton('Проверить поиск',Icons.search,!locked&&parserReady&&!pauseBlocked&&queryText.text.trim().isNotEmpty?()=>checkSearch(direct):null),
        memoryCard(),
      ],
      if(direct)nodeNote(globalProxyLabel(report['globalProxyState'])),
      if(usable&&hasSelection&&widget.returnToViewing&&viewingEvidence()!=null)
        nodeButton('Вернуться с результатом',Icons.arrow_back,locked?null:returnViewingEvidence),
      if(!usable)nodeNote(report['allRoutesReady']==false?'Сначала восстановите незавершённое подключение в списке источников.':report['hasProfile']==true||status=='conflict'?
        'Сначала восстановите доступ к сервису или верните обычное подключение.':
        'Не удалось подтвердить связь с сервисом поиска. Обновите экран.'),
      if(checks.isNotEmpty||paused||guide!=null)ExpansionTile(
        title:const Text('Подробности проверки'),tilePadding:EdgeInsets.zero,
        children:[
          if(paused)...pauseDetails(observed),
          if(guide!=null)...guidedDetails(guide),
          for(final value in checks.values)
            if(!paused&&!guidedFailed&&!guidedNoResult)...[
              checkRow(value),
              if(value['detail'] is String)nodeNote(value['detail'] as String),
            ],
          nodeNote('Данные проверки, а не подтверждение воспроизведения.'),
        ]),
      if(checks.values.any((r)=>r['status']=='source_missing'||r['status']=='source_disabled'||r['status']=='no_sources'||r['status']=='unavailable')&&widget.onOpenSources!=null)
        nodeButton('Настройки поиска',Icons.settings_outlined,locked?null:goToSources),
    ],focus:true));
  }

  String headline()=>switch(status){
    'off'=>'Без профиля NODE01',
    'active'=>'Последнее состояние: $activeMethod назначен',
    'pending'=>'Нужно вернуть подключение',
    'conflict'=>'Изменения заблокированы',
    _=>'Подключение не подтверждено',
  };
  Widget connectionCard()=>nodeCard([
    nodeSection(Icons.route_outlined,status=='off'&&widget.networkEntry?'Другой способ подключения':'Подключение'),
    Text(headline(),style:const TextStyle(fontWeight:FontWeight.w600)),
    if(active)...[
      nodeNote('Источник: $sourceName. Результат поиска показан выше.'),
      if(report['mode']=='embedded')nodeNote('Профиль назначен этому источнику. Успех поиска проверяется отдельно.'),
    ],
    if(status!='off'&&!active)nodeNote(report['message']?.toString()??'Обновите состояние.'),
    if(report['notice'] is String)nodeNote(report['notice'] as String),
    if(report['canRevert']==true)
      nodeButton('Вернуть обычное подключение',Icons.undo,locked?null:revert),
    if(status=='off'&&chosenRow!=null&&(canEmbedded||!widget.networkEntry))...[
      nodeNote(widget.networkEntry?'ByeDPI: выберите вариант подключения и повторите поиск. Настройки других источников не меняются.':
        'Выберите способ для этого источника и повторите запрос.'),
      const SizedBox(height:8),
      DropdownButtonFormField<int>(
        key:ValueKey('scoped-method-$method'),initialValue:method>=0&&method!=5&&!canEmbedded?-1:method,isExpanded:true,
        decoration:const InputDecoration(labelText:'Выбранный способ'),
        items:[DropdownMenuItem(value:-1,child:Text(methodName(-1))),
          for(final m in [1,2,3,4])if(canEmbedded)DropdownMenuItem(value:m,child:Text(methodName(m))),
          if([6,7].contains(method))DropdownMenuItem(value:method,enabled:canEmbedded,child:Text(methodName(method))),
          if(method==0)DropdownMenuItem(value:0,enabled:canEmbedded,child:Text(methodName(0))),
          if(!widget.networkEntry)DropdownMenuItem(value:5,child:Text(methodName(5)))],
        onChanged:locked?null:(m){if(m!=null)setState(()=>method=m);},
      ),
      if(!canEmbedded)nodeNote(embeddedUnavailableReason),
      if(method>=0&&method!=5)
        nodeNote('Не требует ручной настройки. Ни один способ не гарантирует результат: ориентируйтесь на фактическую проверку поиска.'),
      if(method==5)...[
        nodeNote('Только если вы уже запустили собственный доверенный SOCKS5 на этом телефоне.'),
        TextField(key:const ValueKey('scoped-proxy-port'),controller:portText,enabled:!locked,
          keyboardType:TextInputType.number,
          inputFormatters:[FilteringTextInputFormatter.digitsOnly,LengthLimitingTextInputFormatter(5)],
          decoration:const InputDecoration(labelText:'Порт вашего прокси',hintText:'Например, 1080',prefixText:'127.0.0.1:'),
          onChanged:(value){final n=int.tryParse(value);setState(()=>port=n!=null&&n>=1&&n<=65535?n:null);}),
      ],
      if(method>=0)nodeButton('Применить профиль',Icons.link,!locked&&canApply?apply:null),
      if(method>=0)ExpansionTile(title:const Text('Как устроен выбранный способ'),tilePadding:EdgeInsets.zero,children:[
        nodeNote(method==5?'Прокси должен уже работать на 127.0.0.1.':
          '${byeDpiProfileName(method)}. ${byeDpiProfileDetail(method)}'),
        nodeNote('Меняется подключение только выбранного источника, не сеть телефона или передача. Когда закончите, верните обычное подключение.'),
      ]),
    ],
  ]);

  Widget p2pCard(){
    final r=p2p;
    final value=r?['bytes'],elapsed=r?['elapsedMs'];
    final current=r!=null&&stamp>0&&r['_stamp']==stamp;
    final complete=current&&(r['reason']=='complete'||r['status']==3);
    final rate=complete&&value is num&&elapsed is num&&elapsed>0?
      '${(value*8/(elapsed*1000)).toStringAsFixed(2)} Мбит/с':null;
    return nodeCard([
      nodeSection(Icons.speed,'Передача торрента'),
      nodeNote('Поиск может работать, даже если передача не началась. Измеряется только уже открытая раздача.'),
      nodeButton('Измерить скорость',Icons.speed,!locked&&torrentReady?measureP2p:null),
      if(!torrentReady)nodeNote('Сервис передачи не готов. Проверьте запуск сервера.'),
      if(measuring)const LinearProgressIndicator(),
      if(r!=null)...[
        if(!current)nodeNote('Сеть изменилась или не подтверждена. Повторите замер.') else ...[
          if(rate!=null)Text(rate,style:const TextStyle(fontSize:24,fontWeight:FontWeight.w700)),
          if(complete&&r['peers'] is int)Text('Активные пиры: ${r['peers']}'),
          Text(r['summary']?.toString()??'Не удалось получить результат.'),
          if(complete&&value==0)nodeNote('Нулевой прирост не доказывает блокировку: данные могли уже быть в кэше.'),
        ],
      ],
    ]);
  }

  Future<void> showPlaybackGuide()async{
    if(locked)return;
    await showDialog<void>(context:context,builder:(ctx)=>AlertDialog(
      title:const Text('Проверка видео на ТВ'),
      content:const SingleChildScrollView(child:Text(
        '1. Подключите ТВ и телефон к одной Wi-Fi сети, запустите сервер NODE01 и откройте кинотеатр на ТВ.\n\n'
        '2. В боковом меню кинотеатра выберите «NODE01 · Проверка видео» и качество. После теста обновите состояние на телефоне, чтобы увидеть подтверждение кадров или декодирования.\n\n'
        '3. Если ролик не запускается, проблема может быть в связи с телефоном или плеере. Если он работает, а выбранное онлайн-видео нет, проблема может быть в доступе к источнику или формате.\n\n'
        'Этот тест не проверяет внешние источники и не гарантирует любой фильм.')),
      actions:[TextButton(onPressed:()=>Navigator.pop(ctx),child:const Text('Понятно'))],
    ));
  }
  Widget playbackCard()=>nodeCard([
    nodeSection(Icons.play_circle_outline,'Воспроизведение на ТВ'),
    nodeNote('Доступность онлайн-сервиса и результаты поиска не подтверждают воспроизведение. Проверьте сам плеер отдельно.'),
    if(playbackChecks.isNotEmpty)...[
      CinemaStatusLine('Локальное видео',localVideoSummary),
      nodeNote('Новый результат появляется при обновлении экрана. Он не подтверждает доступность онлайн-сайта.'),
    ],
    ListTile(contentPadding:EdgeInsets.zero,leading:const Icon(Icons.ondemand_video),
      title:const Text('Как проверить видео'),
      subtitle:const Text('Тестовый ролик из телефона, без интернета'),
      trailing:const Icon(Icons.chevron_right),
      onTap:locked?null:showPlaybackGuide),
  ]);

  Future<void> details()async{
    if(locked||widget.openDetails==null)return;
    setState(()=>openingDetails=true);
    try{await widget.openDetails!(context);}
    finally{if(mounted){setState(()=>openingDetails=false);await refresh();}}
  }

  Future<void> openSourceConnections()async{
    if(locked)return;
    await Navigator.of(context).push<void>(MaterialPageRoute<void>(builder:(_)=>SourceConnectionsScreen(native:widget.native)));
    if(mounted)await refresh();
  }

  @override Widget build(BuildContext context)=>Scaffold(
    appBar:AppBar(title:Text(widget.exactSourceId!=null?'Подключение источника':(widget.cinemaEntry?'Поиск':widget.networkEntry?'Сеть и поиск':'Подключение источника')),actions:[
      if(widget.networkEntry&&widget.exactSourceId==null)
        IconButton(tooltip:'Подключения источников',onPressed:locked?null:openSourceConnections,icon:const Icon(Icons.route_outlined)),
      IconButton(tooltip:'Обновить состояние',onPressed:locked?null:refresh,icon:const Icon(Icons.refresh)),
    ]),
    body:ListView(controller:scroll,padding:const EdgeInsets.all(16),children:[
      if(!parserReady)readinessCard()else searchCard(),
      if(widget.networkEntry&&widget.exactSourceId==null)nodeCard([
        ListTile(contentPadding:EdgeInsets.zero,leading:const Icon(Icons.route_outlined),
          title:const Text('Подключения источников'),subtitle:const Text('Отдельная проверка и настройки каждого источника'),
          trailing:const Icon(Icons.chevron_right),onTap:locked?null:openSourceConnections),
      ]),
      if(widget.networkEntry&&widget.exactSourceId==null&&parserReady&&status=='off'&&eligible.length>=2)batchCard(),
      if((parserReady&&!widget.networkEntry)||active||report['hasProfile']==true||report['canRevert']==true||status=='conflict')connectionCard(),
      if(parserReady)
        if(widget.cinemaEntry||((currentCheck?['status']=='backoff'&&!pauseCleared)||lastGuided!=null))nodeCard([ExpansionTile(
          title:const Text('Состояние служб'),tilePadding:EdgeInsets.zero,
          children:[readinessCard()])]) else readinessCard(),
      if(widget.networkEntry&&widget.exactSourceId==null)
        if((currentCheck?['status']=='backoff'&&!pauseCleared)||lastGuided!=null)
          nodeCard([ExpansionTile(title:const Text('Передача и видео'),tilePadding:EdgeInsets.zero,
            children:[p2pCard(),playbackCard()])])
        else ...[p2pCard(),playbackCard()],
      if(widget.openDetails!=null)nodeCard([
        ListTile(contentPadding:EdgeInsets.zero,leading:const Icon(Icons.tune),title:const Text('Подробная диагностика'),
          subtitle:const Text('Для диагностики сети, не для поиска видео'),trailing:const Icon(Icons.chevron_right),onTap:locked?null:details),
      ]),
    ]),
  );
}
