import 'dart:async';
import 'dart:math';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'stream_quality.dart';

class OnlineCinemaScreen extends StatefulWidget {
  const OnlineCinemaScreen({super.key,required this.native,required this.tvId,required this.tvName});
  final MethodChannel native;
  final String tvId,tvName;
  @override State<OnlineCinemaScreen> createState()=>_OnlineCinemaScreenState();
}
class _OnlineCinemaScreenState extends State<OnlineCinemaScreen> with WidgetsBindingObserver {
  final title=TextEditingController(),year=TextEditingController();
  String client='',searchId='',note='Введите название и год фильма.';
  List<Map<String,dynamic>> results=[],sources=[];
  bool busy=false,visible=true,confirming=false;
  int generation=0,checks=0;
  String? command;
  Timer? timer;
  Map<String,dynamic> playback={};
  String token(){final r=Random.secure();return List.generate(16,(_)=>r.nextInt(256).toRadixString(16).padLeft(2,'0')).join();}
  List<Map<String,dynamic>> rows(Object? v)=>(v is List?v:const []).whereType<Map>().take(32).map((x)=>Map<String,dynamic>.from(x)).toList();
  String status(Object? value)=>switch(value){
    'ready'=>'Поиск завершён.','partial'=>'Часть источников не ответила.','empty'=>'Нет результатов',
    'results'=>'Есть результаты','timeout'=>'Не ответил вовремя','busy'=>'Занят',
    'invalid_query'=>'Введите название и год от 1888 до 2100.',
    'online_unready'=>'Онлайн-сервис не готов. Проверьте сервер.',
    'tv_unready'=>'Выбранный телевизор недоступен.',
    'tv_upgrade'=>'Обновите NODE01 на телевизоре.',
    'stale'||'stale_result'=>'Результат устарел. Повторите поиск.',
    'unsupported_source'=>'Этот источник не предоставил поддерживаемый вариант видео.',
    'offered'=>'Отправлено. Ждём ТВ.','accepted'=>'ТВ принял команду.','loading'=>'Видео загружается.',
    'playing'=>'Просмотр начался: кадр подтверждён.','paused'=>'Просмотр на паузе.',
    'ended'=>'Просмотр завершён.','failed'=>'Телевизор не подтвердил воспроизведение.',
    'replacement_required'=>'Просмотр изменился. Выберите материал снова.',
    _=>'Не удалось подтвердить результат.',
  };
  Future<Map<String,dynamic>> call(String method,Map<String,dynamic> args)async=>
    await widget.native.invokeMapMethod<String,dynamic>(method,{'tvId':widget.tvId,'clientId':client,...args})??{'status':'unknown'};
  void cancel(){
    if(client.isNotEmpty)unawaited(widget.native.invokeMethod<void>('onlineOwnerCancel',{'tvId':widget.tvId,'clientId':client}).catchError((_){}));
  }
  @override void initState(){super.initState();WidgetsBinding.instance.addObserver(this);}
  @override void didChangeAppLifecycleState(AppLifecycleState state){
    visible=state==AppLifecycleState.resumed;
    if(!visible){timer?.cancel();if(command==null){generation++;cancel();if(mounted)setState((){busy=false;results=[];sources=[];searchId='';note='Поиск отменён. Повторите при необходимости.';});}}
    else if(command!=null)unawaited(refresh());
  }
  @override void dispose(){generation++;cancel();timer?.cancel();title.dispose();year.dispose();WidgetsBinding.instance.removeObserver(this);super.dispose();}
  Future<void> search()async{
    final y=int.tryParse(year.text.trim());
    if(!visible||busy||confirming)return;
    if(y==null||y<1888||y>2100||title.text.trim().isEmpty){setState(()=>note=status('invalid_query'));return;}
    cancel();client=token();final gen=++generation;
    setState((){busy=true;results=[];sources=[];searchId='';note='Проверяем онлайн-источники…';});
    try{
      final response=await call('onlineOwnerSearch',{'query':title.text.trim(),'year':y});
      if(!mounted||generation!=gen||!visible)return;
      setState((){results=rows(response['items']);sources=rows(response['sources']);searchId=response['searchId'] as String? ?? '';note='${status(response["status"])} Результатов: ${results.length}';});
    }catch(_){if(mounted&&generation==gen)setState(()=>note='Не удалось выполнить поиск.');}
    finally{if(mounted&&generation==gen)setState(()=>busy=false);}
  }
  Future<bool> ask(String head,String body,String button)async{
    if(!visible||confirming||!mounted)return false;
    setState(()=>confirming=true);
    final yes=await showDialog<bool>(context:context,builder:(ctx)=>AlertDialog(title:Text(head),content:Text(body),actions:[
      TextButton(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
      FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:Text(button))]));
    if(mounted)setState(()=>confirming=false);return yes==true&&mounted&&visible;
  }
  Future<void> prepare(Map<String,dynamic> row)async{
    if(!visible||busy||confirming||searchId.isEmpty)return;
    if(!await ask('Подготовить видео?','${row["title"]}\nИсточник: ${row["source"]}. Проверим варианты просмотра; ТВ пока не начнёт воспроизведение.','Подготовить'))return;
    final gen=generation;Map<String,dynamic>? offer;
    setState(()=>busy=true);
    try{offer=await call('onlineOwnerPrepare',{'searchId':searchId,'resultId':row['id'],'confirmed':true});}
    catch(_){if(mounted&&generation==gen)setState(()=>note='Источник не ответил.');}
    finally{if(mounted&&generation==gen)setState(()=>busy=false);}
    if(!mounted||!visible||generation!=gen||offer==null)return;
    final prepared=offer;
    if(prepared['status']!='ready'||prepared['commandId'] is! String||prepared['resultId'] is! String){setState(()=>note=status(prepared['status']));return;}
    final active=prepared['active'] is Map?prepared['active'] as Map:const {};
    final replacing=['loading','playing','paused'].contains(active['status']);
    final replacement=replacing?active['sessionId']:'';
    if(replacement is! String){setState(()=>note='Не удалось проверить текущий просмотр.');return;}
    final options=<int>{0,...(prepared['qualities'] is List?(prepared['qualities'] as List).whereType<int>():<int>[])}.toList()..sort();
    if(!mounted)return;
    int quality=0;setState(()=>confirming=true);
    final chosen=await showDialog<int>(context:context,builder:(ctx)=>StatefulBuilder(builder:(ctx,change)=>AlertDialog(
      title:Text(replacing?'Заменить просмотр на ${widget.tvName}?':'Смотреть на ${widget.tvName}?'),
      content:SingleChildScrollView(child:Column(mainAxisSize:MainAxisSize.min,crossAxisAlignment:CrossAxisAlignment.start,children:[
        Text('${prepared["title"]}\nИсточник: ${prepared["source"]}\nПлеер на ТВ: Lampa.'),
        if(replacing)const Text('Текущий просмотр будет заменён только после подтверждения.'),
        const SizedBox(height:12),DropdownButton<int>(value:quality,isExpanded:true,items:options.map((q)=>DropdownMenuItem(value:q,child:Text(q==0?'Качество: авто':'Качество: ${q}p'))).toList(),onChanged:(q)=>change(()=>quality=q??0))
      ])),
      actions:[TextButton(onPressed:()=>Navigator.pop(ctx),child:const Text('Отмена')),FilledButton(onPressed:()=>Navigator.pop(ctx,quality),child:Text(replacing?'Заменить':'Смотреть'))])));
    if(mounted)setState(()=>confirming=false);
    if(chosen==null||!mounted||!visible||generation!=gen)return;
    command=prepared['commandId'] as String;checks=0;setState(()=>busy=true);
    try{final ack=await widget.native.invokeMapMethod<String,dynamic>('onlinePlaybackOffer',{'id':widget.tvId,'commandId':command,'resultId':prepared['resultId'],'replace':replacement,'quality':chosen,'confirmed':true});
      if(mounted&&generation==gen)apply(ack??{'status':'unknown'});
    }catch(_){if(mounted&&generation==gen){apply({'status':'unknown'});unawaited(refresh());}}
    finally{if(mounted&&generation==gen)setState(()=>busy=false);}
  }
  void apply(Map<String,dynamic> row){
    if(!mounted)return;setState(()=>playback=row);timer?.cancel();
    if(!visible)return;
    if(['offered','accepted','loading'].contains(row['status'])&&checks<50)timer=Timer(const Duration(seconds:2),()=>unawaited(refresh()));
    else if(['playing','paused'].contains(row['status']))timer=Timer(const Duration(seconds:15),()=>unawaited(refresh()));
  }
  Future<void> refresh()async{
    final id=command;if(!visible||id==null||!mounted)return;
    try{final response=await widget.native.invokeMapMethod<String,dynamic>('personalPlaybackStatus',{'id':widget.tvId,'commandId':id});
      if(mounted&&visible&&id==command){checks++;apply(response??{'status':'unknown'});}
    }catch(_){if(mounted&&id==command)apply({'status':'unknown'});}
  }
  @override Widget build(BuildContext context)=>Scaffold(appBar:AppBar(title:const Text('Онлайн')),body:ListView(padding:const EdgeInsets.all(16),children:[
    Text('Выбранный ТВ: ${widget.tvName}',style:Theme.of(context).textTheme.titleMedium),
    TextField(controller:title,maxLength:120,enabled:!busy&&!confirming,decoration:const InputDecoration(labelText:'Название')),
    TextField(controller:year,maxLength:4,keyboardType:TextInputType.number,enabled:!busy&&!confirming,decoration:const InputDecoration(labelText:'Год выпуска',helperText:'Помогает отличить разные фильмы')),
    FilledButton.icon(onPressed:busy||confirming?null:search,icon:const Icon(Icons.search),label:const Text('Найти онлайн')),
    if(busy)const LinearProgressIndicator(),
    const SizedBox(height:8),Text(note),
    for(final source in sources)ListTile(dense:true,contentPadding:EdgeInsets.zero,title:Text('${source["source"]}'),subtitle:Text('${status(source["status"])}${source["count"] is num?" · ${source["count"]}":""}')),
    if(results.isNotEmpty)const Divider(),
    for(final row in results)ListTile(contentPadding:EdgeInsets.zero,title:Text('${row["title"]}',maxLines:2,overflow:TextOverflow.ellipsis),
      subtitle:Text('${row["source"]} · ${row["qualities"] is List?(row["qualities"] as List).join(", "):"Авто"}${row["subtitles"]==true?" · Субтитры":""}'),trailing:const Icon(Icons.chevron_right),onTap:busy||confirming?null:()=>prepare(row)),
    if(command!=null)...[const Divider(),Text('Просмотр на ${widget.tvName}',style:Theme.of(context).textTheme.titleMedium),Text(status(playback['status'])),
      if(playback['quality'] is num)Text('Выбрано: ${playback["quality"]==0?"авто":"${playback["quality"]}p"} · ${playback["actualHeight"] is num?"фактически ${playback["actualHeight"]}p":"фактическое качество неизвестно"}'),
      if(playback['streamQuality'] is Map)StreamQuality(report:playback['streamQuality'] as Map),
      if(playback['playbackTiming'] is Map)PlaybackTimingCard(timing:playback['playbackTiming'] as Map,online:true,automatic:playback['quality']==0),
      OutlinedButton.icon(onPressed:refresh,icon:const Icon(Icons.refresh),label:const Text('Обновить состояние'))]
  ]));
}
