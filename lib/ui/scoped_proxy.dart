import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'components.dart';

/// Optional profile for exactly one existing public source. No global route,
/// credentials or arbitrary proxy hosts. The native readback owns the state;
/// there is no optimistic toggle.
class ScopedProxyScreen extends StatefulWidget {
  const ScopedProxyScreen({super.key,required this.native,this.initialPort});
  final MethodChannel native;
  final int? initialPort;
  @override State<ScopedProxyScreen> createState()=>_ScopedProxyScreenState();
}

class _ScopedProxyScreenState extends State<ScopedProxyScreen> {
  Map<String,dynamic> report={};
  bool busy=false;
  int? chosen,port;
  late TextEditingController portText;
  final ScrollController scroll=ScrollController();
  String get status=>report['status']?.toString()??'unavailable';
  List<Map> get sources=>(report['sources'] is List?(report['sources'] as List):const [])
      .whereType<Map>().where((row)=>row['id'] is int).take(512).toList();
  List<Map> get eligible=>sources.where((row)=>row['eligible']==true&&row['id'] is int&&row['selection'] is String).toList();

  @override void initState(){
    super.initState();
    final initial=widget.initialPort;port=initial!=null&&initial>=1&&initial<=65535?initial:null;
    portText=TextEditingController(text:port?.toString()??'');refresh();
  }
  @override void dispose(){scroll.dispose();portText.dispose();super.dispose();}

  Future<void> request(String method,[Map<String,dynamic>? args]) async{
    if(busy)return;setState(()=>busy=true);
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
    if(busy||status!='off'||port==null||chosen==null||!eligible.any((row)=>row['id']==chosen))return;
    final id=chosen!,targetPort=port!;
    final selected=eligible.firstWhere((row)=>row['id']==id);
    final selection=selected['selection'] as String;
    final agreed=await confirm('Применить локальный SOCKS5?',
      'Источник: ${selected['name']} · 127.0.0.1:$targetPort. Подтвердите, что это разрешённый источник и ваш доверенный уже запущенный локальный прокси. Prowlarr выполнит собственную штатную проверку прокси. NODE01 не меняет системную сеть, DNS, TorrServer и остальные источники. Отключить этот профиль можно здесь.',
      'Применить');
    if(!mounted||!agreed||busy||status!='off'||chosen!=id||port!=targetPort)return;
    await request('scopedProxyApply',{'sourceId':id,'port':targetPort,'selection':selection,'confirmed':true});
  }
  Future<void> revert() async{
    if(busy||report['canRevert']!=true)return;
    if(!await confirm('Убрать профиль NODE01?',
        'Будут удалены только подтверждённые собственные тег и прокси NODE01, без изменения прочих настроек источника. Если обнаружены чужие изменения, откат остановится.', 'Убрать профиль'))return;
    if(!mounted||busy||report['canRevert']!=true)return;
    await request('scopedProxyRevert',{'confirmed':true});
  }

  String headline()=>switch(status){
    'off'=>'Профиль отключён',
    'active'=>'Профиль назначен',
    'pending'=>'Нужно завершить или отменить',
    'conflict'=>'Изменения заблокированы',
    _=>'Состояние не подтверждено',
  };

  @override Widget build(BuildContext context)=>Scaffold(
    appBar:AppBar(title:const Text('SOCKS5 для источника'),actions:[
      IconButton(tooltip:'Обновить профиль',onPressed:busy?null:refresh,icon:const Icon(Icons.refresh)),
    ]),
    body:ListView(controller:scroll,padding:const EdgeInsets.all(16),children:[
      nodeCard([
        nodeSection(status=='active'?Icons.check_circle_outline:status=='conflict'?Icons.warning_amber_outlined:Icons.lan_outlined,headline()),
        if(busy)...[const LinearProgressIndicator(),nodeNote('Проверяем локальный API и журнал операции…')],
        nodeNote(report['message']?.toString()??'Читаем состояние Prowlarr.'),
        if(report['notice'] is String)Text(report['notice'] as String),
        if(report['sourceName'] is String)nodeNote('Источник: ${report['sourceName']}'),
        if(report['port'] is int)nodeNote('Локальный SOCKS5 · 127.0.0.1:${report['port']}'),
        if(report['canRevert']==true)
          nodeButton('Убрать профиль NODE01',Icons.undo,busy?null:revert),
      ],focus:status=='active'),
      if(status=='off')nodeCard([
        nodeSection(Icons.settings_ethernet,'Назначить одному источнику'),
        nodeNote('Только включённый разрешённый публичный источник Prowlarr. Если у него уже есть другой прокси, NODE01 ничего не изменит.'),
        if(eligible.isEmpty)nodeNote('Нет подходящих источников. Добавьте разрешённый источник или проверьте настройки Prowlarr.'),
        DropdownButtonFormField<int>(
          key:ValueKey('scoped-source-${chosen??0}'),initialValue:chosen,
          isExpanded:true,decoration:const InputDecoration(labelText:'Источник'),
          items:[for(final row in sources)
            DropdownMenuItem<int>(value:row['id'] as int?,enabled:row['eligible']==true,
              child:Text(row['eligible']==true?'${row['name']}':'${row['name']} · уже есть прокси',
                maxLines:2,overflow:TextOverflow.ellipsis))],
          onChanged:busy||eligible.isEmpty?null:(value)=>setState(()=>chosen=value),
        ),
        const SizedBox(height:10),
        TextField(key:const ValueKey('scoped-proxy-port'),controller:portText,enabled:!busy,
          keyboardType:TextInputType.number,
          inputFormatters:[FilteringTextInputFormatter.digitsOnly,LengthLimitingTextInputFormatter(5)],
          decoration:const InputDecoration(labelText:'Порт локального SOCKS5',hintText:'1–65535',prefixText:'127.0.0.1:'),
          onChanged:(value){final n=int.tryParse(value);setState(()=>port=n!=null&&n>=1&&n<=65535?n:null);}),
        nodeButton('Применить профиль',Icons.link,busy||port==null||chosen==null?null:apply),
      ]),
      nodeCard([
        nodeSection(Icons.info_outline,'Что изменится'),
        nodeNote('NODE01 создаёт собственный уникальный тег и отдельный прокси Prowlarr только для выбранного источника. Не предоставляет прокси-сервер, не подбирает адреса и не хранит пароли.'),
        nodeNote('После назначения проверьте свой источник отдельно. Это не переключатель P2P, VPN или DNS. Не редактируйте этот тег одновременно в браузере. Незавершённая операция сохранится в журнале; при конфликте NODE01 не удаляет чужие настройки.'),
      ]),
    ]),
  );
}
