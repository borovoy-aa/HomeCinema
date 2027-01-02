import 'dart:async';
import 'dart:math';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'stream_quality.dart';
import 'candidate_lease.dart';
import 'playback_status_poll.dart';
import 'playback_issue.dart';
import 'cinema_embedding.dart';

class OnlineCinemaScreen extends StatefulWidget {
  const OnlineCinemaScreen({super.key,required this.native,required this.tvId,required this.tvName,this.embedding});
  final MethodChannel native;
  final String tvId,tvName;
  final CinemaEmbedding? embedding;
  @override State<OnlineCinemaScreen> createState()=>_OnlineCinemaScreenState();
}
class _OnlineCinemaScreenState extends State<OnlineCinemaScreen> with WidgetsBindingObserver {
  late final _ownTitle=TextEditingController(),_ownYear=TextEditingController();
  TextEditingController get title=>widget.embedding?.query??_ownTitle;
  TextEditingController get year=>widget.embedding?.year??_ownYear;
  bool get scopeCurrent=>widget.embedding?.current()??true;
  String searchStatus='';
  final scroll=ScrollController();
  final choicesAnchor=GlobalKey();
  void existingChoices(){
    final context=choicesAnchor.currentContext;
    if(context!=null)unawaited(Scrollable.ensureVisible(context,duration:const Duration(milliseconds:250)));
    else if(scroll.hasClients)unawaited(scroll.animateTo(0,duration:const Duration(milliseconds:250),curve:Curves.easeOut));
  }
  String client='',searchId='',note='Введите название и год фильма.';
  List<Map<String,dynamic>> results=[],sources=[];
  bool busy=false,visible=true,confirming=false;
  int generation=0;
  final _lease=CandidateLease();
  ModalRoute<dynamic>? _choiceDialog;
  void _dismissStaleDialog(){
    final route=_choiceDialog;_choiceDialog=null;
    if(route==null)return;
    WidgetsBinding.instance.addPostFrameCallback((_){
      if(route.isActive)route.navigator?.removeRoute(route);
    });
  }
  String? _searchTitle;
  int? _searchYear;
  void _discardChoices(String message){
    _dismissStaleDialog();generation++;client='';searchId='';results=[];sources=[];_lease.clear();
    _searchTitle=null;_searchYear=null;searchStatus='';searchBusy=false;busy=launching;note=message;
  }
  void _changed(String _){
    if(_searchTitle==null||(_searchTitle==title.text.trim()&&_searchYear==int.tryParse(year.text.trim())))return;
    cancel();
    setState(()=>_discardChoices('Параметры изменились. Выполните новый поиск.'));
  }
  bool _actionCurrent(){
    if(_lease.current(searchId))return true;
    cancel();setState(()=>_discardChoices('Срок выбора истёк. Нажмите «Найти онлайн», чтобы повторить поиск.'));
    return false;
  }
  @override void didUpdateWidget(covariant OnlineCinemaScreen oldWidget){
    super.didUpdateWidget(oldWidget);
    if(oldWidget.tvId==widget.tvId && oldWidget.native==widget.native)return;
    if(client.isNotEmpty)unawaited(oldWidget.native.invokeMethod<void>('onlineOwnerCancel',{'tvId':oldWidget.tvId,'clientId':client}).catchError((_){}));
    command=null;launching=false;playback={};watch.clearSelection();
    _discardChoices('Выбран другой телевизор. Выполните новый поиск.');
  }
  bool searchBusy=false, launching=false;
  String? command;
  late final PlaybackStatusPoll watch;
  Map<String,dynamic> playback={};
  String token(){final r=Random.secure();return List.generate(16,(_)=>r.nextInt(256).toRadixString(16).padLeft(2,'0')).join();}
  List<Map<String,dynamic>> rows(Object? v)=>(v is List?v:const []).whereType<Map>().take(32).map((x)=>Map<String,dynamic>.from(x)).toList();
  String status(Object? value)=>switch(value){
    'ready'=>'Поиск завершён.','partial'=>'Часть источников не ответила.','empty'=>'Нет результатов',
    'unavailable'=>'Источник не ответил. Повторите поиск при необходимости.',
    'results'=>'Есть результаты','timeout'=>'Не ответил вовремя','busy'=>'Занят',
    'invalid_query'=>'Введите название и год от 1888 до 2100.',
    'online_unready'=>'Онлайн-сервис не готов. Проверьте сервер.',
    'tv_unready'=>'Выбранный телевизор недоступен.',
    'tv_upgrade'=>'Обновите NODE01 на телевизоре.',
    'stale'||'stale_result'=>'Результат устарел. Повторите поиск.',
    'unsupported_source'=>'Этот источник не предоставил поддерживаемый вариант видео.',
    'offered'=>'Отправлено. Ждём ТВ.','accepted'=>'ТВ принял команду.','loading'=>'Видео загружается.',
    'playing'=>'Плеер сообщил о воспроизведении.','paused'=>'Просмотр на паузе.',
    'ended'=>'Просмотр завершён.','failed'=>'Телевизор не подтвердил воспроизведение.',
    'replacement_required'=>'Просмотр изменился. Выберите материал снова.',
    _=>'Не удалось подтвердить результат.',
  };
  Future<Map<String,dynamic>> call(String method,Map<String,dynamic> args)async=>
    await widget.native.invokeMapMethod<String,dynamic>(method,{'tvId':widget.tvId,'clientId':client,...args})??{'status':'unknown'};
  void cancel(){
    if(client.isNotEmpty)unawaited(widget.native.invokeMethod<void>('onlineOwnerCancel',{'tvId':widget.tvId,'clientId':client}).catchError((_){}));
  }
  @override void initState(){
    super.initState();WidgetsBinding.instance.addObserver(this);
    watch=PlaybackStatusPoll(fetch:(id)=>widget.native.invokeMapMethod<String,dynamic>('personalPlaybackStatus',{'id':widget.tvId,'commandId':id}),
      onStatus:(row){if(mounted)setState(()=>playback=row);});
  }
  @override void didChangeAppLifecycleState(AppLifecycleState state){
    final next=state==AppLifecycleState.resumed;
    if(visible==next)return;visible=next;watch.setVisible(visible);
    // Search/preparation and a submitted playback command have independent lifecycles.
    if(!visible&&!launching&&(searchBusy||confirming||client.isNotEmpty&&searchId.isNotEmpty)){
      cancel();if(mounted)setState(()=>_discardChoices('Поиск остановлен. Повторите при необходимости.'));
    }
  }
  @override void dispose(){_lease.clear();generation++;if(!launching)cancel();watch.dispose();scroll.dispose();if(widget.embedding==null){_ownTitle.dispose();_ownYear.dispose();}WidgetsBinding.instance.removeObserver(this);super.dispose();}
  Future<void> search()async{
    final y=int.tryParse(year.text.trim());
    if(!visible||busy||confirming||!scopeCurrent)return;
    if(y==null||y<1888||y>2100||title.text.trim().isEmpty){setState(()=>note=status('invalid_query'));return;}
    final embedding=widget.embedding;
    if(embedding!=null){
      if(embedding.gate!=null)return;
      final entered=title.text.trim(),intent=generation;
      setState((){busy=true;searchBusy=true;});
      bool admitted=false;
      try{admitted=await embedding.authorize();}catch(_){}
      if(!mounted||generation!=intent)return;
      setState((){busy=false;searchBusy=false;});
      if(!admitted||!visible||!scopeCurrent||entered!=title.text.trim()||y!=int.tryParse(year.text.trim()))return;
    }
    cancel();_lease.clear();client=token();final gen=++generation;_searchTitle=title.text.trim();_searchYear=y;
    setState((){busy=true;searchBusy=true;results=[];sources=[];searchId='';searchStatus='';note='Проверяем онлайн-источники…';});
    try{
      final response=await call('onlineOwnerSearch',{'query':title.text.trim(),'year':y});
      if(!mounted||generation!=gen||!visible||!scopeCurrent)return;
      setState((){searchStatus=response['status']?.toString()??'';results=rows(response['items']);sources=rows(response['sources']);searchId=response['searchId'] as String? ?? '';_lease.observe(searchId,response['leaseRemainingMs']);note='${status(response["status"])} Результатов: ${results.length}';});
    }catch(_){if(mounted&&generation==gen)setState((){searchStatus='search_error';note='Не удалось выполнить поиск.';});}
    finally{if(mounted&&generation==gen)setState((){busy=false;searchBusy=false;});}
  }
  Future<bool> ask(String head,String body,String button)async{
    if(!visible||confirming||!mounted||!scopeCurrent)return false;
    setState(()=>confirming=true);
    final yes=await showDialog<bool>(context:context,builder:(ctx){
      _choiceDialog=ModalRoute.of(ctx);
      return AlertDialog(title:Text(head),content:Text(body),actions:[
      TextButton(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
      FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:Text(button))]);});
    _choiceDialog=null;
    if(mounted)setState(()=>confirming=false);return yes==true&&mounted&&visible&&scopeCurrent;
  }
  Future<void> prepare(Map<String,dynamic> row)async{
    if(!visible||busy||confirming||!scopeCurrent||searchId.isEmpty||!_actionCurrent())return;
    final intent=generation;
    if(!await ask('Подготовить видео?','${row["title"]}\nИсточник: ${row["source"]}. Проверим варианты просмотра; ТВ пока не начнёт воспроизведение.','Подготовить')||generation!=intent||searchId.isEmpty||!_actionCurrent())return;
    final gen=generation;Map<String,dynamic>? offer;
    setState((){busy=true;searchBusy=true;});
    try{offer=await call('onlineOwnerPrepare',{'searchId':searchId,'resultId':row['id'],'confirmed':true});}
    catch(_){if(mounted&&generation==gen)setState(()=>note='Источник не ответил.');}
    finally{if(mounted&&generation==gen)setState((){busy=false;searchBusy=false;});}
    if(!mounted||!visible||!scopeCurrent||generation!=gen||offer==null)return;
    final prepared=offer;
    if(prepared['status']!='ready'||prepared['commandId'] is! String||prepared['resultId'] is! String){setState(()=>note=status(prepared['status']));return;}
    final active=prepared['active'] is Map?prepared['active'] as Map:const {};
    final replacing=['loading','playing','paused'].contains(active['status']);
    final replacement=replacing?active['sessionId']:'';
    if(replacement is! String){setState(()=>note='Не удалось проверить текущий просмотр.');return;}
    final options=<int>{0,...(prepared['qualities'] is List?(prepared['qualities'] as List).whereType<int>():<int>[])}.toList()..sort();
    if(!mounted)return;
    int quality=0;setState(()=>confirming=true);
    final chosen=await showDialog<int>(context:context,builder:(ctx){
      _choiceDialog=ModalRoute.of(ctx);
      return StatefulBuilder(builder:(ctx,change)=>AlertDialog(
      title:Text(replacing?'Заменить просмотр на ${widget.tvName}?':'Смотреть на ${widget.tvName}?'),
      content:SingleChildScrollView(child:Column(mainAxisSize:MainAxisSize.min,crossAxisAlignment:CrossAxisAlignment.start,children:[
        Text('${prepared["title"]}\nИсточник: ${prepared["source"]}\nПлеер на ТВ: Lampa.'),
        if(replacing)const Text('Текущий просмотр будет заменён только после подтверждения.'),
        const SizedBox(height:12),DropdownButton<int>(value:quality,isExpanded:true,items:options.map((q)=>DropdownMenuItem(value:q,child:Text(q==0?'Качество: авто':'Качество: ${q}p'))).toList(),onChanged:(q)=>change(()=>quality=q??0))
      ])),
      actions:[TextButton(onPressed:()=>Navigator.pop(ctx),child:const Text('Отмена')),FilledButton(onPressed:()=>Navigator.pop(ctx,quality),child:Text(replacing?'Заменить':'Смотреть'))]));});
    _choiceDialog=null;
    if(mounted)setState(()=>confirming=false);
    if(chosen==null||!mounted||!visible||!scopeCurrent||generation!=gen||!_actionCurrent())return;
    final id=prepared['commandId'] as String;command=id;watch.select(id);
    setState((){busy=true;searchBusy=false;launching=true;});
    try{final ack=await widget.native.invokeMapMethod<String,dynamic>('onlinePlaybackOffer',{'id':widget.tvId,'commandId':id,'resultId':prepared['resultId'],'replace':replacement,'quality':chosen,'confirmed':true});
      if(mounted&&command==id)watch.offer(id,ack??{'status':'unknown'});
    }catch(_){if(mounted&&command==id){watch.offer(id,{'status':'unknown'});unawaited(watch.refresh());}}
    finally{if(mounted&&command==id)setState((){busy=false;launching=false;});}
  }
  @override Widget build(BuildContext context){
    final issue=PlaybackIssue.from(playback);
    final embedding=widget.embedding;
    final gate=embedding?.gate;
    final blocked=gate!=null&&results.isEmpty&&!busy;
    final body=ListView(controller:scroll,padding:const EdgeInsets.all(16),children:[
    if(embedding!=null)...[
      cinemaTitle(),const SizedBox(height:10),
      cinemaQueryField(title,embedding.focus,enabled:!launching&&!confirming,onChanged:_changed,onSubmitted:(_)=>search()),
      const SizedBox(height:8),...embedding.modes,const SizedBox(height:8),
      if(!blocked)TextField(key:const ValueKey('cinema-year'),controller:year,onChanged:_changed,maxLength:4,keyboardType:TextInputType.number,
        enabled:!launching&&!confirming,decoration:const InputDecoration(labelText:'Год выпуска для онлайн',counterText:''),onSubmitted:(_)=>search()),
      const SizedBox(height:10),
      if(gate!=null&&blocked)...gate.body()
      else if(gate!=null)...[Text(gate.title),TextButton(onPressed:gate.action,child:Text(gate.label))]
      else cinemaPrimary(searchStatus=='online_unready'&&results.isEmpty?'Проверить сервер':'Найти',Icons.search,
        busy||confirming?null:searchStatus=='online_unready'&&results.isEmpty?embedding.onCheckServer:search),
      if(!blocked&&results.isEmpty&&searchStatus.isNotEmpty&&embedding.onAlternative!=null)
        TextButton(onPressed:busy?null:embedding.onAlternative,child:const Text('Перейти к торрентам')),
    ]else...[
    Text('Выбранный ТВ: ${widget.tvName}',style:Theme.of(context).textTheme.titleMedium),
    TextField(controller:title,onChanged:_changed,maxLength:120,enabled:!launching&&!confirming,decoration:const InputDecoration(labelText:'Название')),
    TextField(controller:year,onChanged:_changed,maxLength:4,keyboardType:TextInputType.number,enabled:!launching&&!confirming,decoration:const InputDecoration(labelText:'Год выпуска',helperText:'Помогает отличить разные фильмы')),
    FilledButton.icon(onPressed:busy||confirming?null:search,icon:const Icon(Icons.search),label:const Text('Найти онлайн')),
    ],
    if(busy)const LinearProgressIndicator(),
    const SizedBox(height:8),if(!blocked)Semantics(liveRegion:true,child:Text(note)),
    for(final source in sources)ListTile(dense:true,contentPadding:EdgeInsets.zero,title:Text('${source["source"]}'),subtitle:Text('${source["status"]=="unsupported"?"Нет поддерживаемых вариантов":status(source["status"])}${source["shown"] is int&&source["count"]!=source["shown"]?" · показано ${source["shown"]} из ${source["count"]}":source["count"] is num?" · ${source["count"]}":""}${source["rejected"] is int&&source["rejected"]>0?" · отклонено: ${source["rejected"]}":""}${source["uninspected"] is int&&source["uninspected"]>0?" · за пределом проверки: ${source["uninspected"]}":""}')),
    if(results.isNotEmpty)Divider(key:choicesAnchor),
    for(final row in results)ListTile(contentPadding:EdgeInsets.zero,title:Text('${row["title"]}',maxLines:2,overflow:TextOverflow.ellipsis),
      subtitle:Text('${row["source"]} · ${row["qualities"] is List?(row["qualities"] as List).join(", "):"Авто"}${row["subtitles"]==true?" · Субтитры":""}'),trailing:const Icon(Icons.chevron_right),onTap:busy||confirming?null:()=>prepare(row)),
    if(command!=null)...[const Divider(),Text('Просмотр на ${widget.tvName}',style:Theme.of(context).textTheme.titleMedium),if(issue!=null)PlaybackIssueCard(issue:issue,onRefresh:watch.refresh,onChoose:!busy&&!confirming&&results.isNotEmpty&&searchId.isNotEmpty?existingChoices:null)
      else Text(playbackStatusText(playback,status(playback['status']))),
      if(playback['quality'] is num)Text('Выбрано: ${playback["quality"]==0?"авто":"${playback["quality"]}p"} · ${playback["actualHeight"] is num?"фактически ${playback["actualHeight"]}p":"фактическое качество неизвестно"}'),
      if(playback['streamQuality'] is Map)StreamQuality(report:playback['streamQuality'] as Map),
      if(playback['playbackTiming'] is Map)PlaybackTimingCard(timing:playback['playbackTiming'] as Map,online:true,automatic:playback['quality']==0),
      if(issue==null)OutlinedButton.icon(onPressed:watch.refresh,icon:const Icon(Icons.refresh),label:const Text('Обновить состояние'))],
    if(embedding!=null)...embedding.footer,
  ]);
  return embedding!=null?body:Scaffold(appBar:AppBar(title:const Text('Онлайн')),body:body);}
}
