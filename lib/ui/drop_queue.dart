import 'dart:async';
import 'package:flutter/services.dart';
import '../dashboard_refresh.dart' show dashboardDataEqual;
import 'package:material_ui/material_ui.dart';

/// Phone-only confirmation and private receipt management. No persistent polling
/// after leaving the screen or when the phone app is in the background.
class DropQueueScreen extends StatefulWidget {
  const DropQueueScreen({super.key,required this.native});
  final MethodChannel native;
  @override
  State<DropQueueScreen> createState()=>_DropQueueScreenState();
}
class _DropQueueScreenState extends State<DropQueueScreen> with WidgetsBindingObserver {
  Map<dynamic,dynamic> data={};
  Timer? timer;
  bool loading=false,mutating=false,visible=true;
  String? error;
  int epoch=0;
  @override
  void initState(){
    super.initState();WidgetsBinding.instance.addObserver(this);
    visible=WidgetsBinding.instance.lifecycleState==null||WidgetsBinding.instance.lifecycleState==AppLifecycleState.resumed;
    schedule();
  }
  @override
  void didChangeAppLifecycleState(AppLifecycleState lifecycle){
    visible=lifecycle==AppLifecycleState.resumed;
    epoch++;schedule();
  }
  void schedule(){
    timer?.cancel();if(!visible)return;
    unawaited(refresh());timer=Timer.periodic(const Duration(seconds:2),(_)=>unawaited(refresh()));
  }
  @override
  void dispose(){timer?.cancel();WidgetsBinding.instance.removeObserver(this);epoch++;super.dispose();}
  Future<void> refresh()async{
    if(!mounted||!visible||loading||mutating)return;
    loading=true;final token=epoch;
    try{
      final reply=await widget.native.invokeMapMethod<dynamic,dynamic>('dropQueueInfo');
      if(!mounted||!visible||token!=epoch)return;
      final next=reply??const {};
      if(error!=null||!dashboardDataEqual(data,next))setState((){data=next;error=null;});
    }catch(_){
      const message='Не удалось получить очередь. Обновите состояние.';
      if(mounted&&visible&&token==epoch&&error!=message)setState(()=>error=message);
    }
    finally{loading=false;}
  }
  List<Map<dynamic,dynamic>> list(String key)=>(data[key] is List?(data[key] as List):const []).whereType<Map>().take(10).toList();
  String size(Object? value){
    final n=value is num?value:0;
    return n>=1073741824?'${(n/1073741824).toStringAsFixed(2)} ГиБ':n>=1048576?'${(n/1048576).toStringAsFixed(1)} МиБ':'${(n/1024).toStringAsFixed(1)} КиБ';
  }
  String label(Object? status)=>switch(status){
    'pending'=>'Ожидает разрешения','ready'=>'Можно отправлять','receiving'=>'Приём','done'=>'Принят',
    'failed'=>'Не принят · повторите в браузере','cancelled'=>'Отменён',_=>'Неизвестно'
  };
  Future<bool> confirm(String title,String text)async=>await showDialog<bool>(context:context,builder:(_)=>AlertDialog(
    title:Text(title),content:SingleChildScrollView(child:Text(text)),actions:[
      TextButton(onPressed:()=>Navigator.pop(context,false),child:const Text('Отмена')),
      FilledButton(onPressed:()=>Navigator.pop(context,true),child:const Text('Подтвердить'))
    ]))==true;
  Future<void> act(String method,Map<String,dynamic> args)async{
    if(!mounted||mutating||!visible)return;
    epoch++;setState(()=>mutating=true);
    try{
      final result=await widget.native.invokeMethod<bool>(method,args);
      if(mounted&&result!=true)ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content:Text('Действие не выполнено. Проверьте состояние очереди.')));
    }catch(_){if(mounted)ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content:Text('Действие недоступно.')));}
    finally{if(mounted){setState(()=>mutating=false);unawaited(refresh());}}
  }
  @override
  Widget build(BuildContext context){
    final items=list('items'),receipts=list('receipts'),id=data['id'];
    final hasPending=items.any((r)=>r['status']=='pending');
    final approved=data['approved']==true;final total=data['bytes'];
    final available=data['available']==true;
    return Scaffold(appBar:AppBar(title:const Text('Очередь файлов'),actions:[
      IconButton(onPressed:mutating?null:refresh,icon:const Icon(Icons.refresh),tooltip:'Обновить очередь')
    ]),body:ListView(padding:const EdgeInsets.all(16),children:[
      Text('Приём с другого устройства',style:Theme.of(context).textTheme.titleLarge),
      const SizedBox(height:8),
      const Text('В браузере выберите несколько файлов и запросите приём. На телефоне проверьте имена и общий размер. Файлы не передаются до вашего подтверждения.'),
      if(error!=null)Text(error!,style:TextStyle(color:Theme.of(context).colorScheme.error)),
      if(!available&&error==null)const Text('Проверяем доступность…'),
      if(available&&data['capacity'] is num)Text('Доступно: ${size(data["capacity"])} · до 10 файлов'),
      if(mutating)const LinearProgressIndicator(),
      const SizedBox(height:12),
      if(items.isEmpty)const Text('Запросов на приём пока нет.'),
      if(items.isNotEmpty)...[
        Text('${items.length} файлов · ${size(data["bytes"])}',style:Theme.of(context).textTheme.titleMedium),
        for(final row in items)ListTile(
          contentPadding:EdgeInsets.zero,
          leading:Icon(row['status']=='done'?Icons.check_circle_outline:Icons.insert_drive_file_outlined),
          title:Text('${row["name"]}',maxLines:2,overflow:TextOverflow.ellipsis),
          subtitle:Text('${size(row["bytes"])} · ${label(row["status"])}'),
          trailing:approved&&id is String&&!['done','cancelled'].contains(row['status'])?
            IconButton(tooltip:'Отменить файл',onPressed:mutating?null:()async{
              if(await confirm('Отменить файл?','${row["name"]}')&&mounted)await act('dropQueueCancelItem',{'id':id,'index':row['index']});
            },icon:const Icon(Icons.close)):null,
        ),
        if(id is String&&hasPending)FilledButton.icon(
          onPressed:mutating?null:()async{
            final description=items.map((r)=>'${r["name"]} · ${size(r["bytes"])}').join('\n');
            if(await confirm('Разрешить приём этих файлов?','${size(total)} суммарно\n\n$description')&&mounted)
              await act('dropQueueApprove',{'id':id,'confirmed':true});
          },
          icon:const Icon(Icons.check),label:const Text('Разрешить приём')),
        if(id is String&&items.any((r)=>!['done','cancelled'].contains(r['status'])))
          OutlinedButton(onPressed:mutating?null:()async{
            if(await confirm('Остановить очередь?','Принятые файлы останутся в телефоне.')&&mounted)await act('dropQueueCancel',{'id':id});
          },child:const Text('Отменить очередь')),
      ],
      const Divider(height:32),
      Text('Принятые файлы',style:Theme.of(context).textTheme.titleMedium),
      if(receipts.isEmpty)const Text('Пока нет файлов.'),
      for(final row in receipts)ListTile(
        contentPadding:EdgeInsets.zero,title:Text('${row["name"]}',maxLines:2,overflow:TextOverflow.ellipsis),
        subtitle:Text(size(row['bytes'])),
        trailing:Row(mainAxisSize:MainAxisSize.min,children:[
          IconButton(tooltip:'Поделиться файлом',onPressed:mutating?null:()=>act('dropQueueShare',{'id':row['id']}),icon:const Icon(Icons.share_outlined)),
          IconButton(tooltip:'Удалить файл',onPressed:mutating?null:()async{
            if(await confirm('Удалить принятый файл?','${row["name"]}')&&mounted)await act('dropQueueDelete',{'id':row['id'],'confirmed':true});
          },icon:const Icon(Icons.delete_outline)),
        ]),
      ),
    ]));
  }
}
