import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'components.dart';

/// Explicit, count-only search across a bounded set of exact connections.
/// It never assigns profiles or starts a search while the screen opens.
class SourceBatchScreen extends StatefulWidget {
  const SourceBatchScreen({super.key, required this.native, required this.targets});
  final MethodChannel native;
  final List<Map<String, dynamic>> targets;

  @override
  State<SourceBatchScreen> createState() => _SourceBatchScreenState();
}

class _SourceBatchScreenState extends State<SourceBatchScreen>
    with WidgetsBindingObserver {
  final query = TextEditingController();
  final selected = <int>{};
  final results = <int, Map<String, dynamic>>{};
  bool running = false, cancelled = false;
  String? notice;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    if(widget.targets.length <= 3) selected.addAll(widget.targets.map((r) => r['id'] as int));
  }

  @override
  void dispose() {
    cancelled = true;
    WidgetsBinding.instance.removeObserver(this);
    query.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if(state != AppLifecycleState.resumed && mounted) {
      setState(() {
        cancelled = true;
        results.clear();
        notice = 'Проверка прервана. Повторите её после возвращения в приложение.';
      });
    }
  }

  List<Map<String, dynamic>> get chosen => widget.targets
      .where((r) => selected.contains(r['id'])).toList(growable:false);
  bool get canRun => !running && selected.length >= 2 && selected.length <= 3 &&
      query.text.trim().isNotEmpty && query.text.trim().length <= 120;
  Future<int> stamp() async {
    try {return await widget.native.invokeMethod<int>('networkRouteStamp') ?? 0;}
    catch (_) {return 0;}
  }

  Future<void> run() async {
    if(!canRun) return;
    final value = query.text.trim(), targets = chosen;
    final epoch=await stamp();
    if(!mounted||!canRun||query.text.trim()!=value)return;
    if(epoch<=0){setState(()=>notice='Сеть не подтверждена. Проверьте подключение.');return;}
    final approved = await showDialog<bool>(context:context, builder:(ctx)=>AlertDialog(
      title:const Text('Проверить выбранные источники?'),
      content:SingleChildScrollView(child:Text(
        'Один запрос «$value» к каждому источнику по его текущему подключению. Подтвердите, что вам разрешён доступ к этим источникам и тестовому материалу. Ничего скачивать или изменять не будем.\n\n${targets.map((r)=>'• ${r['name']}').join('\n')}')),
      actions:[
        TextButton(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
        FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:const Text('Проверить')),
      ],
    ));
    if(!mounted||approved!=true||!canRun||query.text.trim()!=value||
        targets.any((r)=>!selected.contains(r['id'])))return;
    setState((){running=true;cancelled=false;results.clear();notice=null;});
    try {
      for(final target in targets) {
        if(!mounted||cancelled)return;
        final before=await stamp();
        if(!mounted||cancelled)return;
        if(before!=epoch){setState((){results.clear();notice='Сеть изменилась. Нужна новая проверка.';});return;}
        final id=target['id'] as int, scope=target['scope'] as String;
        Map<String,dynamic>? result;
        try{
          result=await widget.native.invokeMapMethod<String,dynamic>('scopedProxySearchCheck',{
            'sourceId':id,'sourceSpecific':true,'scope':scope,'selection':target['selection'],
            'query':value,'confirmed':true,'networkEpoch':epoch,
          });
        }catch(_){result=null;}
        if(!mounted||cancelled)return;
        final after=await stamp();
        if(!mounted||cancelled)return;
        if(after!=epoch||result?['status']=='network_changed'){
          setState((){results.clear();notice='Сеть изменилась. Нужна новая проверка.';});return;
        }
        if(result==null||result['sourceId']!=id||result['mode']!=scope){
          setState(()=>notice='Ответ не подтверждён. Остальные источники не проверялись.');return;
        }
        final checked=result;
        setState(()=>results[id]=checked);
        if(checked['status']=='stale'||checked['status']=='unavailable'){
          setState(()=>notice='Состояние изменилось. Обновите список подключений.');return;
        }
      }
    }finally{if(mounted)setState(()=>running=false);}
  }

  String label(Map<String,dynamic>? result) {
    if(result==null)return 'Не проверен';
    final count=result['count'],inline=result['inlineCount'];
    if(result['status']=='ok'&&count is int&&count>0)return 'Найдено: $count${inline is int?' · готовых ссылок: $inline':''}';
    return switch(result['status']){
      'empty'=>'Пустой ответ · доступность не доказана',
      'backoff'=>'Источник на паузе',
      'timeout'||'transport_error'=>'Нет ответа · проверьте подключение отдельно',
      'source_disabled'||'source_missing'||'no_sources'=>'Проверьте список источников',
      'stale'=>'Подключение изменилось',
      _=>'Ответ не подтверждён',
    };
  }

  @override
  Widget build(BuildContext context)=>Scaffold(
    appBar:AppBar(title:const Text('Проверка источников')),
    body:ListView(padding:const EdgeInsets.all(16),children:[
      nodeCard([
        nodeTitle('Проверка поиска'),
        nodeNote('Проверим 2–3 источника по текущим подключениям. Результат не подтверждает воспроизведение видео.'),
        const SizedBox(height:12),
        TextField(controller:query,enabled:!running,maxLength:120,
          decoration:const InputDecoration(labelText:'Название доступного материала',border:OutlineInputBorder()),
          onChanged:(_)=>setState((){results.clear();notice=null;})),
        if(running)const LinearProgressIndicator(),
        nodeButton('Проверить выбранные',Icons.fact_check_outlined,canRun?run:null),
        if(notice!=null)nodeNote(notice!),
      ],focus:true),
      for(final item in widget.targets)nodeCard([
        CheckboxListTile(
          contentPadding:EdgeInsets.zero,
          title:Text(item['name'] as String),
          subtitle:Text(label(results[item['id']])),
          value:selected.contains(item['id']),
          onChanged:running||(!selected.contains(item['id'])&&selected.length>=3)?null:(v)=>setState((){
            final id=item['id'] as int;
            if(v==true){selected.add(id);}else{selected.remove(id);}
            results.clear();notice=null;
          }),
        ),
      ]),
    ]),
  );
}
