import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'components.dart';
import 'byedpi_profiles.dart';

/// Optional profile for exactly one existing public source. No global route,
/// no UI credentials or arbitrary proxy hosts. Native readback owns the state;
/// there is no optimistic toggle.
class ScopedProxyScreen extends StatefulWidget {
  const ScopedProxyScreen({super.key,required this.native,this.initialPort,this.embeddedMode=false});
  final MethodChannel native;
  final int? initialPort;
  final bool embeddedMode;
  @override State<ScopedProxyScreen> createState()=>_ScopedProxyScreenState();
}

class _ScopedProxyScreenState extends State<ScopedProxyScreen> {
  Map<String,dynamic> report={};
  bool busy=false,embedded=false;
  int profile=1;
  final queryText=TextEditingController();
  Map<String,dynamic>? baselineCheck,profileCheck;
  int? checkedSource;
  bool checking=false;
  int? chosen,port;
  late TextEditingController portText;
  final ScrollController scroll=ScrollController();
  String get status=>report['status']?.toString()??'unavailable';
  List<Map> get sources=>(report['sources'] is List?(report['sources'] as List):const [])
      .whereType<Map>().where((row)=>row['id'] is int).take(512).toList();
  bool get embeddedAvailable=>report['embeddedAvailable']==true;
  String get choiceKey=>embedded?'embeddedEligible':'eligible';
  String get selectionKey=>embedded?'embeddedSelection':'selection';
  bool sourceEligible(Map row)=>row[choiceKey]==true&&row['id'] is int&&row[selectionKey] is String;
  List<Map> get eligible=>sources.where(sourceEligible).toList();

  @override void initState(){
    super.initState();
    embedded=widget.embeddedMode;
    final initial=widget.initialPort;port=initial!=null&&initial>=1&&initial<=65535?initial:null;
    portText=TextEditingController(text:port?.toString()??'');refresh();
  }
  @override void dispose(){scroll.dispose();portText.dispose();queryText.dispose();super.dispose();}
  void clearChecks(){baselineCheck=null;profileCheck=null;checkedSource=null;}

  Future<void> request(String method,[Map<String,dynamic>? args]) async{
    if(busy||checking)return;setState(()=>busy=true);
    try{
      final result=await widget.native.invokeMapMethod<String,dynamic>(method,args);
      if(!mounted)return;
      final before=status;
      setState((){
        report=result??{'status':'unavailable','message':'Нет подтверждённых данных. Повторите проверку.'};
        if(!eligible.any((row)=>row['id']==chosen))chosen=null;
      });
      if(method!='scopedProxyStatus'||before!=status)showResult();
    }catch(_){
      if(mounted){
        setState(()=>report={'status':'unavailable','message':'Нет подтверждения операции. Откройте проверку ещё раз.'});
        showResult();
      }
    }finally{if(mounted)setState(()=>busy=false);}
  }
  void showResult(){
    // The form changes height when a profile is applied/reverted; always
    // bring the authoritative post-action status back into view.
    WidgetsBinding.instance.addPostFrameCallback((_){
      if(mounted&&scroll.hasClients)scroll.jumpTo(0);
    });
  }
  Future<void> refresh()=>request('scopedProxyStatus');

  Future<bool> confirm(String title,String detail,String action) async{
    return await showDialog<bool>(context:context,builder:(ctx)=>AlertDialog(
      title:Text(title),content:SingleChildScrollView(child:Text(detail)),actions:[
        TextButton(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
        FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:Text(action)),
      ]))??false;
  }
  Future<void> apply() async{
    if(busy||checking||status!='off'||chosen==null||!eligible.any((row)=>row['id']==chosen)||
        (embedded?!embeddedAvailable:port==null))return;
    final id=chosen!,targetPort=port;
    final selectedProfile=profile;final useEmbedded=embedded;
    final selected=eligible.firstWhere((row)=>row['id']==id);
    final selection=selected[selectionKey] as String;
    final agreed=await confirm(useEmbedded?'Запустить встроенный ByeDPI для источника?':'Применить локальный SOCKS5?',
      useEmbedded?'Источник: ${selected['name']}. Профиль: ${byeDpiProfileName(selectedProfile)}. Подтвердите, что разрешено обращаться к этому источнику. NODE01 запустит отдельную защищённую локальную сессию до 10 минут только для выбранного HTTPS-источника. Prowlarr выполнит штатную проверку прокси. Остальные источники, системная сеть и P2P не изменяются. После истечения сессии или сбоя откатите профиль перед новым запуском.':
      'Источник: ${selected['name']} · 127.0.0.1:$targetPort. Подтвердите, что это разрешённый источник и ваш доверенный уже запущенный локальный прокси. Prowlarr выполнит собственную штатную проверку прокси. NODE01 не меняет системную сеть, DNS, TorrServer и остальные источники. Отключить этот профиль можно здесь.',
      'Применить');
    if(!mounted||!agreed||busy||status!='off'||chosen!=id||port!=targetPort||embedded!=useEmbedded||profile!=selectedProfile)return;
    if(useEmbedded){
      await request('scopedProxyEmbeddedApply',{'sourceId':id,'profile':selectedProfile,'selection':selection,'confirmed':true});
    }else{
      await request('scopedProxyApply',{'sourceId':id,'port':targetPort,'selection':selection,'confirmed':true});
    }
  }
  Future<void> revert() async{
    if(busy||checking||report['canRevert']!=true)return;
    if(!await confirm('Убрать профиль NODE01?',
        'Будут удалены только подтверждённые собственные тег и прокси NODE01, без изменения прочих настроек источника. Если обнаружены чужие изменения, откат остановится.', 'Убрать профиль'))return;
    if(!mounted||busy||report['canRevert']!=true)return;
    await request('scopedProxyRevert',{'confirmed':true});
  }

  Future<void> checkSearch(bool direct)async{
    final query=queryText.text.trim();
    if(busy||checking||query.isEmpty||query.length>120)return;
    final int? id=direct?chosen:report['sourceId'] as int?;
    if(id==null)return;
    final scope=direct?'direct':report['mode']?.toString()??'';
    final String? token=direct?eligible.firstWhere((row)=>row['id']==id,orElse:()=>{})['selection'] as String?:
        report['searchSelection'] as String?;
    if(token==null||(!direct&&status!='active')||(direct&&status!='off'))return;
    final agreed=await confirm('Проверить поиск одного источника?',
      'Будет отправлен только ваш запрос выбранному источнику. NODE01 посчитает ответы без скачивания файлов и открытия ссылок. Настройки маршрута не меняются.', 'Проверить');
    if(!mounted||!agreed||busy||checking||queryText.text.trim()!=query||
      (direct?(status!='off'||chosen!=id):(status!='active'||report['sourceId']!=id||report['searchSelection']!=token)))return;
    setState((){
      checking=true;
      if(checkedSource!=id){clearChecks();checkedSource=id;}
      if(direct){baselineCheck=null;profileCheck=null;}else{profileCheck=null;}
    });
    try{
      final result=await widget.native.invokeMapMethod<String,dynamic>('scopedProxySearchCheck',
        {'sourceId':id,'scope':scope,'selection':token,'query':query,'confirmed':true});
      if(mounted&&queryText.text.trim()==query){
        setState((){if(direct){baselineCheck=result;}else{profileCheck=result;}});
      }
    }catch(_){
      if(mounted){setState((){
        final failed=<String,dynamic>{'status':'error','detail':'Ответ проверки не подтверждён.'};
        if(direct){baselineCheck=failed;}else{profileCheck=failed;}
      });}
    }finally{if(mounted){setState(()=>checking=false);}}
  }
  bool get hasBackoff=>baselineCheck?['status']=='backoff'||profileCheck?['status']=='backoff';
  Future<void> openRecovery()async{
    if(busy||checking)return;
    final agreed=await confirm('Открыть Prowlarr?',
      'Если причина паузы точно была сетевой ошибкой, а не ограничением частоты запросов или отказом в доступе, откройте нужный источник и один раз нажмите Test. При успехе Prowlarr сам восстановит источник. При неизвестной причине, 429 или отказе дождитесь окончания паузы. NODE01 не сбрасывает ограничение и не будет повторять запросы автоматически.',
      'Открыть');
    if(!mounted||!agreed||busy||checking)return;
    try{await widget.native.invokeMethod('openParser');}
    catch(_){if(mounted){ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content:Text('Не удалось открыть Prowlarr.')));}}
  }
  String checkLabel(Map<String,dynamic> value)=>switch(value['status']){
    'ok'=>'Найдено: ${value['count']}',
    'empty'=>'Prowlarr вернул 0 совпадений',
    'backoff'=>value['retryAfterSeconds'] is num?
      'Источник приостановлен · осталось около ${((value['retryAfterSeconds'] as num)/60).ceil()} мин':
      'Источник временно приостановлен',
    'timeout'=>'Время ожидания истекло',
    'stale'=>'Маршрут изменился',
    _=>'Проверка не подтверждена',
  };
  Widget checkRow(String title,Map<String,dynamic> value)=>ListTile(
    contentPadding:EdgeInsets.zero,dense:true,
    leading:Icon(value['status']=='ok'?Icons.check_circle_outline:Icons.info_outline),
    title:Text(title),
    subtitle:Text("${checkLabel(value)} · ${value['elapsedMs']??0} мс\n${value['detail']??''}"),
  );
  List<Widget> checkControls(bool direct)=>[
    nodeSection(Icons.search,'Проверить поиск'),
    nodeNote(direct?'Сначала проверьте поиск без профиля NODE01. Другие системные и общие настройки Prowlarr не меняются.':
      'Проверьте тот же запрос с назначенным профилем. Результат не проверяет загрузку и воспроизведение.'),
    TextField(key:ValueKey(direct?'scoped-query-direct':'scoped-query-profile'),controller:queryText,maxLength:120,
      enabled:!busy&&!checking,decoration:const InputDecoration(labelText:'Ваш тестовый запрос'),
      onChanged:(_)=>setState(clearChecks)),
    nodeButton(direct?'Проверить без профиля':'Проверить с профилем',Icons.network_check,
      busy||checking||queryText.text.trim().isEmpty||(direct?chosen==null:report['searchSelection']==null)?null:()=>checkSearch(direct)),
    if(checking)const LinearProgressIndicator(),
    if(baselineCheck!=null)checkRow('Без профиля NODE01',baselineCheck!),
    if(profileCheck!=null)checkRow(profileCheck!['profile'] is int?'С профилем ${byeDpiProfileName(profileCheck!['profile'] as int)}':'С назначенным прокси',profileCheck!),
    if(hasBackoff)...[
      nodeNote('Пауза Prowlarr не исчезает при смене профиля. При неизвестной причине или лимите запросов дождитесь окончания паузы. Если текущая сессия закончится раньше, уберите профиль и повторите позднее.'),
      nodeButton('Открыть Prowlarr для проверки',Icons.open_in_new,busy||checking?null:openRecovery),
    ],
    if(baselineCheck!=null||profileCheck!=null)nodeNote('Результат последней ручной проверки этого запроса. Не гарантия воспроизведения.'),
  ];

  String headline()=>switch(status){
    'off'=>'Профиль отключён',
    'active'=>'Профиль назначен',
    'pending'=>'Нужно завершить или отменить',
    'conflict'=>'Изменения заблокированы',
    _=>'Состояние не подтверждено',
  };

  @override Widget build(BuildContext context)=>Scaffold(
    appBar:AppBar(title:Text(widget.embeddedMode?'ByeDPI для источника':'SOCKS5 для источника'),actions:[
      IconButton(tooltip:'Обновить профиль',onPressed:busy||checking?null:refresh,icon:const Icon(Icons.refresh)),
    ]),
    body:ListView(controller:scroll,padding:const EdgeInsets.all(16),children:[
      nodeCard([
        nodeSection(status=='active'?Icons.check_circle_outline:status=='conflict'?Icons.warning_amber_outlined:Icons.lan_outlined,headline()),
        if(busy)...[const LinearProgressIndicator(),nodeNote('Проверяем локальный API и журнал операции…')],
        nodeNote(report['message']?.toString()??'Читаем состояние Prowlarr.'),
        if(report['notice'] is String)Text(report['notice'] as String),
        if(report['sourceName'] is String)nodeNote('Источник: ${report['sourceName']}'),
        if(report['mode']=='embedded'&&report['profile'] is int)nodeNote('Профиль: ${byeDpiProfileName(report['profile'] as int)}'),
        if(report['port'] is int)nodeNote("${report['mode']=='embedded'?'Встроенный профиль':'Локальный SOCKS5'} · 127.0.0.1:${report['port']}"),
        if(report['canRevert']==true)
          nodeButton('Убрать профиль NODE01',Icons.undo,busy||checking?null:revert),
      ],focus:status=='active'),
      if(status=='active'&&report['searchSelection'] is String)nodeCard(checkControls(false)),
      if(status=='off')nodeCard([
        nodeSection(Icons.settings_ethernet,'Назначить одному источнику'),
        if(embeddedAvailable||embedded)Wrap(spacing:8,children:[
          ChoiceChip(label:const Text('Встроенный ByeDPI'),selected:embedded,
            onSelected:busy||checking||!embeddedAvailable?null:(_)=>setState((){embedded=true;chosen=null;clearChecks();})),
          ChoiceChip(label:const Text('Внешний SOCKS5'),selected:!embedded,
            onSelected:busy||checking?null:(_)=>setState((){embedded=false;chosen=null;clearChecks();})),
        ]),
        nodeNote(embedded?'Встроенная сессия только для настроенного HTTPS-источника. Сначала остановите нейтральный тест ByeDPI, если он запущен. Другой маршрут или произвольный адрес выбрать нельзя.':
          'Только включённый разрешённый публичный источник Prowlarr. Если у него уже есть другой прокси, NODE01 ничего не изменит.'),
        if(embedded&&!embeddedAvailable)nodeNote('Встроенный движок сейчас недоступен. Внешний профиль остаётся отдельным вариантом.'),
        if(eligible.isEmpty)nodeNote(embedded?'Нет совместимого настроенного HTTPS-источника или встроенный движок недоступен.':
          'Нет подходящих источников. Добавьте разрешённый источник или проверьте настройки Prowlarr.'),
        DropdownButtonFormField<int>(
          key:ValueKey('scoped-source-${chosen??0}'),initialValue:chosen,
          isExpanded:true,decoration:const InputDecoration(labelText:'Источник'),
          items:[for(final row in sources)
            DropdownMenuItem<int>(value:row['id'] as int?,enabled:sourceEligible(row),
              child:Text(sourceEligible(row)?'${row['name']}':'${row['name']} · недоступен',
                maxLines:2,overflow:TextOverflow.ellipsis))],
          onChanged:busy||checking||eligible.isEmpty?null:(value)=>setState((){chosen=value;clearChecks();}),
        ),
        const SizedBox(height:10),
        if(chosen!=null)...checkControls(true),
        if(embedded)...[
          nodeNote('Локальный порт и одноразовые учётные данные создаются автоматически. Никакие данные не нужно вводить.'),
          DropdownButtonFormField<int>(
            key:const ValueKey('scoped-byedpi-profile'),initialValue:profile,isExpanded:true,
            decoration:const InputDecoration(labelText:'Профиль ByeDPI'),
            items:[for(final entry in byeDpiProfiles.entries)
              DropdownMenuItem(value:entry.key,child:Text(entry.value,overflow:TextOverflow.ellipsis))],
            onChanged:busy||checking?null:(value){if(value!=null){setState(()=>profile=value);}},
          ),
          nodeNote(byeDpiProfileDetail(profile)),
        ]else TextField(key:const ValueKey('scoped-proxy-port'),controller:portText,enabled:!busy&&!checking,
          keyboardType:TextInputType.number,
          inputFormatters:[FilteringTextInputFormatter.digitsOnly,LengthLimitingTextInputFormatter(5)],
          decoration:const InputDecoration(labelText:'Порт локального SOCKS5',hintText:'1–65535',prefixText:'127.0.0.1:'),
          onChanged:(value){final n=int.tryParse(value);setState(()=>port=n!=null&&n>=1&&n<=65535?n:null);}),
        nodeButton(embedded?'Запустить и назначить':'Применить профиль',Icons.link,
          busy||checking||chosen==null||(embedded?!embeddedAvailable:port==null)?null:apply),
      ]),
      nodeCard([
        nodeSection(Icons.info_outline,'Что изменится'),
        nodeNote('NODE01 создаёт уникальный тег и отдельный прокси Prowlarr только для выбранного источника. Встроенная сессия кратковременная и защищённая; внешний профиль требует вашего доверенного локального прокси.'),
        nodeNote('После назначения проверьте свой источник отдельно. Это не переключатель P2P, VPN или DNS. Не редактируйте этот тег одновременно в браузере. Незавершённая операция сохранится в журнале; при конфликте NODE01 не удаляет чужие настройки.'),
      ]),
    ]),
  );
}
