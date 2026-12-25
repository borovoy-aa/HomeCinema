import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'components.dart';
import 'byedpi_profiles.dart';

/// A single, explicit search workflow. The selected option is not the active
/// route. All native changes retain the exact source token and user consent.
class ScopedProxyScreen extends StatefulWidget {
  const ScopedProxyScreen({super.key,required this.native,this.initialPort,
    this.embeddedMode=false,this.networkEntry=false,this.openDetails,this.onOpenSources});
  final MethodChannel native;
  final int? initialPort;
  final bool embeddedMode,networkEntry;
  final Future<void> Function(BuildContext)? openDetails;
  final VoidCallback? onOpenSources;
  @override State<ScopedProxyScreen> createState()=>_ScopedProxyScreenState();
}

class _ScopedProxyScreenState extends State<ScopedProxyScreen> with WidgetsBindingObserver {
  Map<String,dynamic> report={},readiness={};
  bool busy=false,checking=false,measuring=false,openingDetails=false;
  // -1 = ordinary route. 0..4 are the existing native profiles.
  // 5 = the separately supplied local SOCKS5 proxy.
  int method=-1;
  final queryText=TextEditingController(text:'Big Buck Bunny');
  final searchKey=GlobalKey();
  final scroll=ScrollController();
  final Map<String,Map<String,dynamic>> checks={};
  int? checkedSource,chosen,port;
  int stamp=0;
  Map<String,dynamic>? p2p;
  late TextEditingController portText;
  String get status=>report['status']?.toString()??'unavailable';
  bool get locked=>busy||checking||measuring||openingDetails;
  Map get parser=>readiness['parser'] is Map?readiness['parser'] as Map:const {};
  Map get torrent=>readiness['torrent'] is Map?readiness['torrent'] as Map:const {};
  int get sourceCount=>report['sourcesEnabled'] is int?report['sourcesEnabled'] as int:
      readiness['sourcesEnabled'] is int?readiness['sourcesEnabled'] as int:-1;
  bool get parserReady=>parser['status']=='ready'&&sourceCount!=0;
  Map get parserDisplay=>parser['status']=='ready'&&sourceCount==0?
      {...parser,'status':'no_sources','detail':'Сервис запущен'}:parser;
  bool get torrentReady=>torrent['status']=='ready';
  List<Map> get sources=>(report['sources'] is List?(report['sources'] as List):const [])
      .whereType<Map>().where((row)=>row['id'] is int).take(512).toList();
  bool get embeddedAvailable=>report['embeddedAvailable']==true;
  bool sourceEligible(Map row)=>row['eligible']==true&&row['id'] is int&&row['selection'] is String;
  List<Map> get eligible=>sources.where(sourceEligible).toList();
  Map? get chosenRow{
    for(final row in eligible){if(row['id']==chosen)return row;}
    return null;
  }
  bool get canEmbedded=>embeddedAvailable&&chosenRow?['embeddedEligible']==true&&chosenRow?['embeddedSelection'] is String;
  bool get active=>status=='active';
  // Only a fresh, explicit failed transport attempt opens the guided choices.
  // A valid empty response, cooldown or unclassified error is not evidence of
  // an access problem. Manual local proxy remains an advanced-only route.
  bool get alternativesSuggested{
    final baseline=checks['direct'];
    return baseline!=null&&fresh(baseline)&&
      (baseline['status']=='timeout'||baseline['status']=='transport_error')&&
      !checks.values.any((row)=>fresh(row)&&row['status']=='backoff');
  }
  bool get canApply=>parserReady&&status=='off'&&chosenRow!=null&&method>=0&&
      (!widget.networkEntry||alternativesSuggested&&method!=5)&&
      (method==5?port!=null:canEmbedded);

  @override void initState(){
    super.initState();WidgetsBinding.instance.addObserver(this);
    method=widget.networkEntry||widget.embeddedMode?-1:5;
    final initial=widget.initialPort;
    port=initial!=null&&initial>=1&&initial<=65535?initial:null;
    portText=TextEditingController(text:port?.toString()??'');refresh();
  }
  @override void dispose(){
    WidgetsBinding.instance.removeObserver(this);scroll.dispose();portText.dispose();queryText.dispose();super.dispose();
  }
  @override void didChangeAppLifecycleState(AppLifecycleState state){
    if(state==AppLifecycleState.resumed&&!locked)refresh();
  }
  void clearChecks(){checks.clear();checkedSource=null;}
  Future<int> currentStamp()async{
    try{return await widget.native.invokeMethod<int>('networkRouteStamp')??0;}catch(_){return 0;}
  }
  Future<Map<String,dynamic>> readReadiness()async{
    try{return await widget.native.invokeMapMethod<String,dynamic>('networkReadiness')??{};}
    catch(_){return {};}
  }

  Future<void> request(String command,[Map<String,dynamic>? args]) async{
    if(locked)return;
    final previousSource=chosen??(report['sourceId'] is int?report['sourceId'] as int:null);
    setState(()=>busy=true);
    try{
      final ready=await readReadiness();
      final current=await currentStamp();
      final result=await widget.native.invokeMapMethod<String,dynamic>(command,args);
      if(!mounted)return;
      setState((){
        readiness=ready;stamp=current;
        report=result??{'status':'unavailable','message':'Нет подтверждённых данных. Повторите проверку.'};
        if(status=='off'){
          chosen=eligible.any((row)=>row['id']==previousSource)?previousSource:null;
          if(chosen==null&&eligible.length==1)chosen=eligible.single['id'] as int;
          if(checkedSource!=null&&checkedSource!=chosen){clearChecks();}
        }else if(report['sourceId'] is int){chosen=report['sourceId'] as int;}
      });
    }catch(_){
      if(mounted)setState(()=>report={'status':'unavailable','message':'Нет подтверждения операции. Обновите состояние.'});
    }finally{if(mounted)setState(()=>busy=false);}
  }
  Future<void> refresh()=>request('scopedProxyStatus');
  void goToSearch(){
    WidgetsBinding.instance.addPostFrameCallback((_){
      if(!mounted)return;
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
    1=>'Способ 1',
    2=>'Способ 2',
    3=>'Способ 3',
    4=>'Способ 4',
    5=>'Свой локальный прокси',
    _=>'Неизвестный способ',
  };
  String get activeMethod=>report['mode']=='embedded'&&report['profile'] is int?
      methodName(report['profile'] as int):methodName(5);
  String get sourceName=>report['sourceName']?.toString()??chosenRow?['name']?.toString()??'Источник не выбран';

  Future<void> apply() async{
    if(locked||!canApply)return;
    final id=chosen!,targetPort=port,selectedMethod=method;
    final useEmbedded=selectedMethod!=5;
    final selected=chosenRow!;
    final selection=selected[useEmbedded?'embeddedSelection':'selection'] as String;
    final agreed=await confirm('Применить выбранное подключение?',
      useEmbedded?'Источник: ${selected['name']}. ${methodName(selectedMethod)}. Подтвердите, что вам разрешён доступ к этому источнику. NODE01 запустит локальную сессию до 10 минут только для выбранного источника. Поиск проверьте после назначения. Сеть телефона, другие источники и передача файлов не изменятся.':
      'Источник: ${selected['name']} · 127.0.0.1:$targetPort. Подтвердите, что это разрешённый источник и ваш доверенный уже запущенный локальный прокси. Прочие настройки не изменятся.',
      'Применить');
    if(!mounted||!agreed||locked||!canApply||chosen!=id||port!=targetPort||method!=selectedMethod)return;
    if(widget.networkEntry){
      final now=await currentStamp();
      if(!mounted||locked)return;
      if(now==0||now!=stamp){setState(()=>stamp=now);return;}
      if(!canApply||chosen!=id||method!=selectedMethod)return;
    }
    if(useEmbedded){
      await request('scopedProxyEmbeddedApply',{'sourceId':id,'profile':selectedMethod,'selection':selection,'confirmed':true});
    }else{
      await request('scopedProxyApply',{'sourceId':id,'port':targetPort,'selection':selection,'confirmed':true});
    }
    if(mounted&&active)goToSearch();
  }
  Future<void> revert() async{
    if(locked||report['canRevert']!=true)return;
    if(!await confirm('Вернуть обычное подключение?',
        'NODE01 удалит только собственный профиль и тег. При чужих изменениях откат остановится.', 'Вернуть'))return;
    if(!mounted||locked||report['canRevert']!=true)return;
    await request('scopedProxyRevert',{'confirmed':true});
  }

  Future<void> checkSearch(bool direct)async{
    final query=queryText.text.trim();
    if(locked||!parserReady||query.isEmpty||query.length>120)return;
    final int? id=direct?chosen:report['sourceId'] as int?;
    if(id==null)return;
    final scope=direct?'direct':report['mode']?.toString()??'';
    final String? token=direct ? (chosenRow?['selection'] as String?) : (report['searchSelection'] as String?);
    if(token==null||(!direct&&status!='active')||(direct&&status!='off'))return;
    final key=direct?'direct':scope=='embedded'?'embedded:${report['profile']}':'external:${report['port']}';
    final routeName=direct?methodName(-1):activeMethod;
    final agreed=await confirm('Проверить поиск?',
      'Выполним один запрос к источнику «$sourceName» и посчитаем результаты. Без скачивания и открытия ссылок. Подтвердите, что вам разрешён доступ к источнику и тестовому материалу.', 'Проверить');
    if(!mounted||!agreed||locked||queryText.text.trim()!=query||
      (direct?(status!='off'||chosen!=id||chosenRow?['selection']!=token):
        (status!='active'||report['sourceId']!=id||report['searchSelection']!=token)))return;
    setState((){
      checking=true;
      if(checkedSource!=id||direct){clearChecks();checkedSource=id;}
      else {checks.remove(key);}
      if(direct&&widget.networkEntry)method=-1;
    });
    // This read-only preflight belongs to the same user action. If the local
    // parser stopped after opening this page, don't issue an external query.
    final ready=await readReadiness();
    if(!mounted)return;
    setState(()=>readiness=ready);
    if(!parserReady){
      setState(()=>checking=false);
      return;
    }
    final before=await currentStamp();
    Map<String,dynamic> result;
    try{
      result=await widget.native.invokeMapMethod<String,dynamic>('scopedProxySearchCheck',
        {'sourceId':id,'scope':scope,'selection':token,'query':query,'confirmed':true})??
        {'status':'error','detail':'Результат не получен.'};
    }catch(_){result={'status':'error','detail':'Ответ проверки не подтверждён.'};}
    final after=await currentStamp();
    if(mounted){
      setState((){
        checking=false;stamp=after;
        if(queryText.text.trim()==query){
          // Keep per-method evidence for this source and query only. No
          // diagnosis of ISP access, or cross-network comparison, is implied.
          if(checks.length>=6)checks.remove(checks.keys.first);
          checks[key]={...result,'_route':routeName,'_stamp':before==after?after:0};
        }
      });
    }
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

  bool get hasBackoff=>checks.values.any((r)=>r['status']=='backoff');
  Future<void> openRecovery()async{
    if(locked)return;
    final agreed=await confirm('Открыть Prowlarr?',
      'Если причина паузы точно была сетевой ошибкой, а не лимитом запросов или отказом, откройте нужный источник и один раз нажмите Test. Иначе дождитесь окончания паузы. NODE01 не сбрасывает ограничение и не повторяет запросы автоматически.',
      'Открыть');
    if(!mounted||!agreed||locked)return;
    try{await widget.native.invokeMethod('openParser');}
    catch(_){if(mounted)ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content:Text('Не удалось открыть Prowlarr.')));}
  }

  String statusLabel(Map service)=>switch(service['status']){
    'ready'=>'Готов',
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
    nodeSection(Icons.dns_outlined,'Готовность'),
    if(busy)const LinearProgressIndicator(),
    const SizedBox(height:6),
    serviceRow('Сервис поиска',parserDisplay,showReadyDetail:false,extra:sourceCount>=0?
      report['sourcesEnabled'] is int?'Включено источников: $sourceCount':'Источников: $sourceCount (последние данные)':null),
    serviceRow('Сервис передачи',torrent,showReadyDetail:false),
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
    'empty'=>'Найдено: 0 (источник ответил)',
    'backoff'=>value['retryAfterSeconds'] is num?
      'Источник на паузе · осталось около ${((value['retryAfterSeconds'] as num)/60).ceil()} мин':
      'Источник временно на паузе',
    'timeout'=>'Нет ответа источника',
    'transport_error'=>'Ошибка подключения к источнику',
    'stale'=>'Подключение изменилось',
    'unavailable'=>'Сервис поиска недоступен',
    'no_sources'=>'Нет включённых источников',
    'source_disabled'=>'Источник отключён',
    'source_missing'=>'Источник больше не настроен',
    _=>'Поиск не подтверждён',
  };
  bool fresh(Map<String,dynamic> value)=>stamp>0&&value['_stamp']==stamp;
  bool found(Map<String,dynamic> value)=>value['status']=='ok'&&value['count'] is int&&(value['count'] as int)>0;
  String? recommendation(){
    final direct=checks['direct'];
    if(direct==null||!fresh(direct))return null;
    if(found(direct))return 'Обычное подключение уже нашло результаты. Для этого запроса дополнительный профиль не нужен.';
    final alternatives=checks.entries.where((e)=>e.key!='direct'&&fresh(e.value)&&found(e.value)).toList();
    if(alternatives.isEmpty){
      return switch(direct['status']){
        'empty'=>'Источник ответил, но совпадений нет. Попробуйте другой запрос.',
        'timeout'||'transport_error'=>'Обычный поиск не получил ответа. Можно проверить другой способ; причина сбоя пока не установлена.',
        'backoff'=>null,
        _=>'Результат поиска не подтверждён. Обновите состояние или откройте подробную диагностику.',
      };
    }
    return "Результаты нашёл ${alternatives.map((e)=>e.value['_route']).join(', ')}. Обычное подключение не подтвердило результаты. Это вывод только по текущему запросу и сети.";
  }
  Widget checkRow(Map<String,dynamic> value)=>ListTile(
    contentPadding:EdgeInsets.zero,dense:true,
    leading:Icon(found(value)&&fresh(value)?
      Icons.check_circle_outline:Icons.info_outline),
    title:Text("${value['_route']} · ${checkLabel(value)}"),
    subtitle:Text(fresh(value)?'${value['elapsedMs']??0} мс':'Сеть не подтверждена или изменилась. Повторите проверку.'),
  );

  Widget searchCard(){
    if(!parserReady)return nodeCard([
      nodeSection(Icons.search,'Проверка поиска'),
      nodeNote('Станет доступна после запуска сервиса и подключения источника.'),
    ],focus:true);
    final direct=status=='off';
    final usable=direct||active;
    final hasSelection=direct?chosenRow!=null:report['searchSelection'] is String;
    return KeyedSubtree(key:searchKey,child:nodeCard([
      nodeSection(Icons.search,'Проверка поиска'),
      if(active)Text('$sourceName · $activeMethod'),
      if(direct)...[nodeNote('Сейчас: обычное подключение'),const SizedBox(height:8)],
      if(direct)DropdownButtonFormField<int>(
        key:ValueKey('scoped-source-${chosen??0}'),initialValue:chosen,
        isExpanded:true,decoration:const InputDecoration(labelText:'Источник'),
        items:[for(final row in sources)
          DropdownMenuItem<int>(value:row['id'] as int?,enabled:sourceEligible(row),
            child:Text(sourceEligible(row)?'${row['name']}':'${row['name']} · недоступен',
              maxLines:2,overflow:TextOverflow.ellipsis))],
        onChanged:locked||eligible.isEmpty?null:(value)=>setState((){chosen=value;method=widget.networkEntry?-1:method;clearChecks();}),
      ),
      if(direct&&eligible.isEmpty)...[
        nodeNote(report['searchState']=='no_eligible'?'Включённые источники не подходят для этой проверки.':
          'Нет доступного для проверки источника. Проверьте настройки источников.'),
        if(parserReady&&widget.onOpenSources!=null)nodeButton('Настройки поиска',Icons.settings_outlined,locked?null:goToSources),
      ],
      if(usable&&hasSelection)...[
        const SizedBox(height:12),
        TextField(key:const ValueKey('scoped-query'),controller:queryText,maxLength:120,
          enabled:!locked,decoration:const InputDecoration(labelText:'Тестовый запрос',hintText:'Название разрешённого материала',counterText:''),
          onChanged:(_)=>setState(clearChecks)),
        nodeNote('Готовый тестовый запрос можно заменить.'),
        nodeButton('Проверить поиск',Icons.search,!locked&&parserReady&&queryText.text.trim().isNotEmpty?()=>checkSearch(direct):null),
        if(checking)...[const LinearProgressIndicator(),nodeNote('Проверяем готовность сервиса и ответ источника…')],
        if(checks.isEmpty&&!checking)nodeNote('Поиск ещё не проверяли.'),
      ],
      if(!usable)nodeNote(report['hasProfile']==true||status=='conflict'?
        'Сначала восстановите доступ к сервису или верните обычное подключение.':
        'Не удалось подтвердить связь с сервисом поиска. Обновите экран.'),
      if(checks.isNotEmpty)...[
        const Divider(),
        if(checks['direct']!=null)checkRow(checks['direct']!),
        for(final entry in checks.entries.where((e)=>e.key!='direct'))checkRow(entry.value),
        if(recommendation()!=null)nodeNote(recommendation()!),
        nodeNote('Результаты одного запроса. Поиск не подтверждает воспроизведение.'),
        ExpansionTile(title:const Text('Подробности проверки'),tilePadding:EdgeInsets.zero,
          children:[for(final value in checks.values)ListTile(dense:true,title:Text(value['_route']?.toString()??''),subtitle:Text(value['detail']?.toString()??''))]),
      ],
      if(checks.values.any((r)=>r['status']=='source_missing'||r['status']=='source_disabled'||r['status']=='no_sources'||r['status']=='unavailable')&&widget.onOpenSources!=null)
        nodeButton('Настройки поиска',Icons.settings_outlined,locked?null:goToSources),
      if(hasBackoff)...[
        nodeNote('Пауза источника не исчезает при смене подключения. Дождитесь окончания, если причина неизвестна или есть лимит запросов.'),
        nodeButton('Открыть Prowlarr',Icons.open_in_new,!locked?openRecovery:null),
      ],
    ],focus:true));
  }

  String headline()=>switch(status){
    'off'=>'Обычное подключение',
    'active'=>'Последнее состояние: $activeMethod назначен',
    'pending'=>'Нужно вернуть подключение',
    'conflict'=>'Изменения заблокированы',
    _=>'Подключение не подтверждено',
  };
  Widget connectionCard()=>nodeCard([
    nodeSection(Icons.route_outlined,status=='off'&&widget.networkEntry?'Другой способ подключения':'Подключение'),
    Text(headline(),style:const TextStyle(fontWeight:FontWeight.w600)),
    if(active)...[
      nodeNote('Источник: $sourceName. Проверьте поиск выше.'),
      if(report['mode']=='embedded')nodeNote('Встроенная сессия ограничена 10 минутами.'),
    ],
    if(status!='off'&&!active)nodeNote(report['message']?.toString()??'Обновите состояние.'),
    if(report['notice'] is String)nodeNote(report['notice'] as String),
    if(report['canRevert']==true)
      nodeButton('Вернуть обычное подключение',Icons.undo,locked?null:revert),
    if(status=='off'&&chosenRow!=null)...[
      nodeNote(widget.networkEntry?'Выберите один способ, примените его и повторите тот же запрос. Ничего не включается автоматически.':
        'Выберите способ для этого источника и повторите запрос.'),
      const SizedBox(height:8),
      DropdownButtonFormField<int>(
        key:ValueKey('scoped-method-$method'),initialValue:method,isExpanded:true,
        decoration:const InputDecoration(labelText:'Выбранный способ'),
        items:[DropdownMenuItem(value:-1,child:Text(methodName(-1))),
          for(final m in [1,2,3,4])DropdownMenuItem(value:m,enabled:canEmbedded,child:Text(methodName(m))),
          if(method==0)DropdownMenuItem(value:0,enabled:canEmbedded,child:Text(methodName(0))),
          if(!widget.networkEntry)DropdownMenuItem(value:5,child:Text(methodName(5)))],
        onChanged:locked?null:(m){if(m!=null)setState(()=>method=m);},
      ),
      if(!canEmbedded)nodeNote('Встроенные способы недоступны для выбранного источника.'),
      if(method>=0&&method<5)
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
    final complete=r?['reason']=='complete'||r?['status']==3;
    final rate=complete&&value is num&&elapsed is num&&elapsed>0?
      '${(value*8/(elapsed*1000)).toStringAsFixed(2)} Мбит/с':null;
    return nodeCard([
      nodeSection(Icons.speed,'Скорость передачи'),
      nodeNote('Проверяется отдельно от поиска. Измеряется только уже открытый материал.'),
      nodeButton('Измерить скорость',Icons.speed,!locked&&torrentReady?measureP2p:null),
      if(!torrentReady)nodeNote('Сервис передачи не готов. Проверьте запуск сервера.'),
      if(measuring)const LinearProgressIndicator(),
      if(r!=null)...[
        if(r['_stamp']!=stamp||stamp==0)nodeNote('Сеть изменилась или не подтверждена.'),
        if(rate!=null)Text(rate,style:const TextStyle(fontSize:24,fontWeight:FontWeight.w700)),
        Text(r['summary']?.toString()??'Не удалось получить результат.'),
      ],
    ]);
  }

  Future<void> details()async{
    if(locked||widget.openDetails==null)return;
    setState(()=>openingDetails=true);
    try{await widget.openDetails!(context);}
    finally{if(mounted){setState(()=>openingDetails=false);await refresh();}}
  }

  @override Widget build(BuildContext context)=>Scaffold(
    appBar:AppBar(title:Text(widget.networkEntry?'Сеть и поиск':'Подключение источника'),actions:[
      IconButton(tooltip:'Обновить состояние',onPressed:locked?null:refresh,icon:const Icon(Icons.refresh)),
    ]),
    body:ListView(controller:scroll,padding:const EdgeInsets.all(16),children:[
      readinessCard(),
      searchCard(),
      if((parserReady&&(!widget.networkEntry||alternativesSuggested))||active||report['hasProfile']==true||report['canRevert']==true||status=='conflict')connectionCard(),
      if(widget.networkEntry)p2pCard(),
      if(widget.openDetails!=null)nodeCard([
        ListTile(contentPadding:EdgeInsets.zero,leading:const Icon(Icons.tune),title:const Text('Подробная диагностика'),
          subtitle:const Text('DNS, HTTPS, контрольные тесты и root'),trailing:const Icon(Icons.chevron_right),onTap:locked?null:details),
      ]),
    ]),
  );
}
