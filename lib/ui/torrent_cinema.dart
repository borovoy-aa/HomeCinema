import 'dart:async';
import 'dart:math';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'stream_quality.dart';

/// Ordinary, owner-only search. Diagnostics remain independent. No source
/// request on open/typing, no URL or key in UI, no autoplay on search result.
class TorrentCinemaScreen extends StatefulWidget {
  const TorrentCinemaScreen({super.key,required this.native,required this.tvId,required this.tvName});
  final MethodChannel native;
  final String tvId,tvName;
  @override
  State<TorrentCinemaScreen> createState()=>_TorrentCinemaScreenState();
}
class _TorrentCinemaScreenState extends State<TorrentCinemaScreen> with WidgetsBindingObserver {
  final query=TextEditingController();
  String moreToken='',searchNote='';
  String client='',searchId='',resultId='',selectedTitle='',note='Введите название доступного вам материала.';
  List<Map<String,dynamic>> results=[],files=[];
  Map<String,dynamic> playback={};
  bool busy=false,visible=true,confirming=false,pollBusy=false;
  int generation=0,polls=0;
  String? commandId;
  Timer? timer;
  String token(){final random=Random.secure();return List.generate(16,(_)=>random.nextInt(256).toRadixString(16).padLeft(2,'0')).join();}
  @override
  void initState(){super.initState();WidgetsBinding.instance.addObserver(this);}
  @override
  void didChangeAppLifecycleState(AppLifecycleState s){
    visible=s==AppLifecycleState.resumed;
    if(!visible){
      timer?.cancel();
      if(commandId==null&&client.isNotEmpty){
        generation++;cancelSearch();
        if(mounted)setState((){busy=false;results=[];files=[];searchId='';resultId='';note='Поиск остановлен. При необходимости повторите.';});
      }
    }else if(commandId!=null){unawaited(refreshPlayback());}
  }
  void cancelSearch(){
    if(client.isNotEmpty)unawaited(widget.native.invokeMethod<void>('torrentOwnerCancel',{'tvId':widget.tvId,'clientId':client}).catchError((_){}));
  }
  @override
  void dispose(){generation++;cancelSearch();timer?.cancel();query.dispose();WidgetsBinding.instance.removeObserver(this);super.dispose();}
  String size(Object? value){
    final n=value is num?value:0;
    return n>=1073741824?'${(n/1073741824).toStringAsFixed(2)} ГиБ':n>=1048576?'${(n/1048576).toStringAsFixed(1)} МиБ':'${(n/1024).toStringAsFixed(1)} КиБ';
  }
  List<Map<String,dynamic>> rows(Object? value)=>(value is List?value:const []).whereType<Map>().take(128).map((v)=>Map<String,dynamic>.from(v)).toList();
  String status(Object? s)=>switch(s){
    'tv_upgrade'=>'Обновите клиент NODE01 на выбранном ТВ и дождитесь связи.',
    'tv_unready'=>'Выбранный ТВ недоступен. Проверьте привязку и соединение.',
    'parser_unready'=>'Поиск не готов. Проверьте сервер и источники.',
    'invalid_query'=>'Введите корректное название.',
    'search_error'=>'Поиск не завершился. Проверьте доступность источников.',
    'media_unavailable'=>'Выбранный файл временно недоступен.',
    'route_pending'=>'Подключение источников не подтверждено. Откройте проверку поиска.',
    'no_sources'=>'Источников нет. Добавьте источник в разделе настройки поиска.',
    'sources_disabled'=>'Все источники выключены. Включите нужные в настройках поиска.',
    'parser_malformed'=>'Локальный поиск вернул неверный формат. Проверьте состояние сервера.',
    'source_backoff'=>'Источники временно на паузе после ошибок. Проверьте состояние в Prowlarr и повторите позже.',
    'parser_auth'=>'Локальный поиск отклонил авторизацию.',
    'timeout'=>'Источники не ответили за отведённое время.',
    'busy'=>'Поиск занят. Повторите вручную позже.',
    'stale'=>'Результат устарел или ТВ изменился. Выполните поиск заново.',
    'torrent_unready'=>'TorrServer не готов.',
    'metadata_pending'=>'Ожидаем метаданные. Проверьте список файлов вручную позже.',
    'metadata_error'=>'Метаданные не получены. Проверьте сеть или выберите другой результат.',
    'no_video'=>'Поддерживаемых видеофайлов не найдено.',
    'offered'=>'Команда отправлена, ждём подтверждение ТВ.',
    'accepted'=>'Телевизор принял команду.',
    'loading'=>'Загрузка видео. Кадр ещё не подтверждён.',
    'playing'=>'Идёт просмотр: первый кадр подтверждён.',
    'paused'=>'Просмотр на паузе.',
    'ended'=>'Просмотр завершён.',
    'failed'=>'ТВ сообщил об ошибке воспроизведения.',
    'replacement_required'=>'Просмотр изменился. Выберите файл заново.',
    _=>'Действие не подтверждено. Проверьте состояние.',
  };
  Future<Map<String,dynamic>> call(String method,Map<String,dynamic> args)async=>
    await widget.native.invokeMapMethod<String,dynamic>(method,{'tvId':widget.tvId,'clientId':client,...args})??{'status':'unknown'};
  Future<void> search()async{
    if(!visible||busy||confirming||query.text.trim().isEmpty)return;
    cancelSearch();final gen=++generation;client=token();
    setState((){busy=true;results=[];files=[];searchId='';resultId='';moreToken='';searchNote='';note='Ищем в подключённых источниках…';});
    try{
      final found=await call('torrentOwnerSearch',{'clientId':client,'query':query.text.trim()});
      if(!mounted||generation!=gen||!visible)return;
      setState((){
        applySearchResult(found);
      });
    }catch(_){if(mounted&&generation==gen)setState(()=>note='Не удалось выполнить поиск.');}
    finally{if(mounted&&generation==gen)setState(()=>busy=false);}
  }
  void applySearchResult(Map<String,dynamic> found){
    searchId=found['searchId'] as String? ?? '';results=rows(found['items']);
    moreToken=found['moreToken'] is String?found['moreToken'] as String:'';
    final input=found['input'];
    if(input is num){
      final parts=<String>['Получено ${input.toInt()}. ${results.isEmpty?'Открыть пока нечего':'Доступно для выбора: ${results.length}'}'];
      void count(String field,String label){final value=found[field];if(value is num&&value>0)parts.add('$label: ${value.toInt()}');}
      count('invalid','Неверный формат');count('duplicates','Дубли');count('conversionFailed','Ссылки не получены');
      count('skipped','Не проверены');count('finalRejected','Не поддерживаются');count('finalDuplicates','Дубли конечного списка');count('truncated','За пределом списка');
      if(found['status']=='partial')parts.add('Часть групп не ответила');
      count('pausedSources','Источников на паузе');
      if((found['skipped'] is num&&(found['skipped'] as num)>0)&&moreToken.isEmpty)parts.add('Продолжение недоступно; выполните новый поиск');
      note=parts.join(' · ');
    }else{
      note=found['status']=='ready'?'Результатов: ${results.length}':found['status']=='partial'?
          'Часть источников не ответила. Результатов: ${results.length}':status(found['status']);
      final returned=found['returned'];if(returned is num&&returned>results.length)note+=' · Не все записи поддерживаются.';
    }
    searchNote=note;
  }
  Future<void> checkMore()async{
    if(!visible||busy||confirming||moreToken.isEmpty||searchId.isEmpty||resultId.isNotEmpty)return;
    final gen=generation,token=moreToken;setState((){busy=true;moreToken='';note='Проверяем оставшиеся ссылки…';});
    try{
      final found=await call('torrentOwnerMore',{'searchId':searchId,'moreToken':token});
      if(!mounted||!visible||gen!=generation)return;
      setState((){
        if(found['items'] is List){applySearchResult(found);}
        else {note='$searchNote · Продолжение недоступно. ${status(found['status'])}';}
      });
    }catch(_){if(mounted&&gen==generation)setState(()=>note='$searchNote · Продолжение недоступно; выполните новый поиск.');}
    finally{if(mounted&&generation==gen)setState(()=>busy=false);}
  }
  Future<bool> ask(String title,String message,String button)async{
    if(!visible||confirming)return false;
    setState(()=>confirming=true);
    final ok=await showDialog<bool>(context:context,builder:(ctx)=>AlertDialog(title:Text(title),content:Text(message),actions:[
      TextButton(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
      FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:Text(button))
    ]));
    if(mounted)setState(()=>confirming=false);return ok==true&&mounted&&visible;
  }
  Future<void> metadata(Map<String,dynamic> row)async{
    if(busy||confirming||searchId.isEmpty)return;
    if(!await ask('Получить список файлов?','${row["title"]}\nПодключимся к выбранной доступной вам раздаче, чтобы получить метаданные. Просмотр на ТВ пока не начнётся.','Получить файлы'))return;
    if(!mounted)return;setState((){resultId=row['id'] as String;selectedTitle='${row["title"]}';files=[];});
    await loadMetadata(true);
  }
  Future<void> loadMetadata(bool start)async{
    if(!visible||busy||resultId.isEmpty)return;
    final gen=generation;setState((){busy=true;note='Запрашиваем метаданные…';});
    try{
      final meta=await call('torrentOwnerMetadata',{'searchId':searchId,'resultId':resultId,'confirmed':start});
      if(!mounted||generation!=gen||!visible)return;
      setState((){files=rows(meta['files']);note=meta['status']=='files_ready'?'Выберите видеофайл':status(meta['status']);
        if(meta['peers'] is num)note+=' · Пиров: ${meta["peers"]}';if(meta['usefulBytes'] is num)note+=' · Данные: ${size(meta["usefulBytes"])}';});
    }catch(_){if(mounted&&generation==gen)setState(()=>note='Метаданные недоступны.');}
    finally{if(mounted&&generation==gen)setState(()=>busy=false);}
  }
  Future<void> play(Map<String,dynamic> file)async{
    if(!visible||busy||confirming)return;
    final gen=generation;Map<String,dynamic>? prepared;setState(()=>busy=true);
    try{prepared=await call('torrentOwnerPrepare',{'searchId':searchId,'resultId':resultId,'index':file['index']});}
    catch(_){if(mounted&&generation==gen)setState(()=>note='Файл недоступен.');}
    finally{if(mounted&&generation==gen)setState(()=>busy=false);}
    if(!mounted||!visible||generation!=gen||prepared==null)return;
    final offer=prepared;
    if(offer['status']!='ready'||offer['commandId'] is! String||offer['resultId'] is! String){setState(()=>note=status(offer['status']));return;}
    final active=offer['active'] is Map?offer['active'] as Map:const {};
    final replacing=['loading','playing','paused'].contains(active['status']);
    final replace=replacing?active['sessionId']:'';
    if(replace is! String){setState(()=>note='Текущий просмотр неизвестен. Проверьте состояние ТВ.');return;}
    if(!await ask(replacing?'Заменить просмотр на ${widget.tvName}?':'Смотреть на ${widget.tvName}?',
      '${offer["title"]} · ${size(offer["bytes"])}\nИсходное качество файла. Фактический кадр подтвердит плеер ТВ.${replacing?" Текущий просмотр будет заменён только после подтверждения.":""}',replacing?'Заменить':'Смотреть'))return;
    if(!mounted||generation!=gen||!visible)return;
    commandId=offer['commandId'] as String;polls=0;setState(()=>busy=true);
    try{
      final ack=await widget.native.invokeMapMethod<String,dynamic>('personalPlaybackOffer',{'id':widget.tvId,'commandId':commandId,'resultId':offer['resultId'],'replace':replace,'confirmed':true});
      if(mounted&&generation==gen)applyPlayback(ack??{'status':'unknown'});
    }catch(_){if(mounted&&generation==gen){applyPlayback({'status':'unknown'});unawaited(refreshPlayback());}}
    finally{if(mounted&&generation==gen)setState(()=>busy=false);}
  }
  void applyPlayback(Map<String,dynamic> row){
    if(!mounted)return;setState(()=>playback=row);timer?.cancel();if(!visible)return;
    if(['offered','accepted','loading'].contains(row['status'])&&polls<45)timer=Timer(const Duration(seconds:2),()=>unawaited(refreshPlayback()));
    else if(['playing','paused'].contains(row['status']))timer=Timer(const Duration(seconds:15),()=>unawaited(refreshPlayback()));
  }
  Future<void> refreshPlayback()async{
    final id=commandId;if(!mounted||!visible||pollBusy||id==null)return;
    pollBusy=true;try{final row=await widget.native.invokeMapMethod<String,dynamic>('personalPlaybackStatus',{'id':widget.tvId,'commandId':id});
      if(mounted&&visible&&commandId==id){polls++;applyPlayback(row??{'status':'unknown'});}
    }catch(_){if(mounted&&commandId==id)applyPlayback({'status':'unknown'});}finally{pollBusy=false;}
  }
  @override
  Widget build(BuildContext context)=>Scaffold(appBar:AppBar(title:const Text('Торренты')),body:ListView(padding:const EdgeInsets.all(16),children:[
    Text('Выбранный ТВ: ${widget.tvName}',style:Theme.of(context).textTheme.titleMedium),
    TextField(controller:query,maxLength:120,enabled:!busy&&!confirming,textInputAction:TextInputAction.search,onSubmitted:(_)=>search(),decoration:const InputDecoration(labelText:'Название',helperText:'Только доступные вам материалы')),
    FilledButton.icon(onPressed:busy||confirming?null:search,icon:const Icon(Icons.search),label:const Text('Найти')),
    if(busy)const LinearProgressIndicator(),
    const SizedBox(height:8),Text(note),
    if(resultId.isEmpty&&moreToken.isNotEmpty)OutlinedButton.icon(onPressed:busy||confirming?null:checkMore,icon:const Icon(Icons.refresh),label:const Text('Проверить ещё')),
    if(resultId.isEmpty&&results.isNotEmpty)...[
      const Divider(),Text('Результаты',style:Theme.of(context).textTheme.titleMedium),
      for(final row in results)ListTile(contentPadding:EdgeInsets.zero,title:Text('${row["title"]}',maxLines:2,overflow:TextOverflow.ellipsis),
        subtitle:Text('${row["source"]}${row["bytes"] is num?" · "+size(row["bytes"]):""}${row["seeders"] is num?" · Сиды: ${row["seeders"]}":""}'),
        trailing:const Icon(Icons.chevron_right),selected:row['id']==resultId,onTap:busy||confirming?null:()=>metadata(row)),
    ],
    if(resultId.isNotEmpty)...[
      const Divider(),Text('Файлы выбранной раздачи',style:Theme.of(context).textTheme.titleMedium),
      Text(selectedTitle,maxLines:2,overflow:TextOverflow.ellipsis),
      TextButton.icon(onPressed:busy||confirming?null:()=>setState((){resultId='';selectedTitle='';files=[];note=searchNote.isEmpty?'Результатов: ${results.length}':searchNote;}),icon:const Icon(Icons.arrow_back),label:const Text('К результатам')),
      OutlinedButton.icon(onPressed:busy||confirming?null:()=>loadMetadata(false),icon:const Icon(Icons.refresh),label:const Text('Обновить список файлов')),
      for(final file in files)ListTile(contentPadding:EdgeInsets.zero,title:Text('${file["title"]}',maxLines:2,overflow:TextOverflow.ellipsis),
        subtitle:Text(size(file['bytes'])),trailing:const Icon(Icons.play_arrow),onTap:busy||confirming?null:()=>play(file)),
    ],
    if(commandId!=null)...[
      const Divider(),Text('Просмотр на ${widget.tvName}',style:Theme.of(context).textTheme.titleMedium),
      Text(status(playback['status'])),if(playback['actualHeight'] is num)Text('Подтверждено: ${playback["actualHeight"]}p'),
      if(playback['streamQuality'] is Map)StreamQuality(report:playback['streamQuality'] as Map),
      if(playback['playbackTiming'] is Map)PlaybackTimingCard(timing:playback['playbackTiming'] as Map),
      OutlinedButton.icon(onPressed:refreshPlayback,icon:const Icon(Icons.refresh),label:const Text('Обновить состояние просмотра')),
      const Text('Пауза и перемотка доступны в управлении текущим просмотром на главном экране.'),
    ],
  ]));
}
