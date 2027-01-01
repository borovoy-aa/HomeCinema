import 'dart:async';
import 'dart:math';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'media_doctor.dart';
import 'stream_quality.dart';
import 'playback_status_poll.dart';
import 'playback_issue.dart';

/// Personal folder and explicit playback on one selected TV. Polls the local command only while this screen is visible.
class PersonalMediaScreen extends StatefulWidget {
  const PersonalMediaScreen({super.key, required this.native, this.tvId, this.tvName, this.playbackOnly=false});
  final MethodChannel native;
  final String? tvId, tvName;
  final bool playbackOnly;

  @override
  State<PersonalMediaScreen> createState() => _PersonalMediaScreenState();
}

class _PersonalMediaScreenState extends State<PersonalMediaScreen> with WidgetsBindingObserver {
  bool busy = false, selected = false, permission = false, loaded = false, historyEnabled=false;
  int historyCount=0;
  String revision = '', note = 'Проверяем разрешение…';
  List<Map<String, dynamic>> files = [];
  final searchController=TextEditingController();
  final choicesAnchor=GlobalKey();
  void existingChoices(){
    final context=choicesAnchor.currentContext;
    if(context!=null)unawaited(Scrollable.ensureVisible(context,duration:const Duration(milliseconds:250)));
  }
  String searchQuery="";
  List<Map<String,dynamic>> get visibleFiles=>searchQuery.isEmpty?files:files.where((r)=>(r["name"] as String? ?? "").toLowerCase().contains(searchQuery)).toList(growable:false);
  Map<String,dynamic> playback = {};
  String? commandId;
  bool playBusy = false, awaitingConfirmation = false, screenVisible = true, restoring = false;
  String? controlId;
  bool controlBusy=false;
  int controlPolls=0;
  Timer? controlTimer;
  String controlNote='';
  double? seekPreview;
  late final PlaybackStatusPoll watch;
  String get tvName => widget.tvName ?? 'Выбранный ТВ';
  bool get canPlay => widget.tvId != null && permission && revision.isNotEmpty && !busy && !playBusy && !awaitingConfirmation && !controlBusy;

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    screenVisible = state == AppLifecycleState.resumed;
    watch.setVisible(screenVisible);
    if (!screenVisible) {
      controlTimer?.cancel();controlTimer=null;
    } else {
      if(commandId==null&&widget.playbackOnly)unawaited(restoreActivePlayback());
      if (controlId != null && controlBusy) unawaited(refreshControl());
    }
  }
  @override
  void dispose() {
    watch.dispose();controlTimer?.cancel();searchController.dispose();
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    watch=PlaybackStatusPoll(fetch:(id)=>widget.native.invokeMapMethod<String,dynamic>('personalPlaybackStatus',{'id':widget.tvId,'commandId':id}),
      onStatus:(row){if(mounted)setState(()=>playback=row);});
    if(widget.playbackOnly){unawaited(restoreActivePlayback());return;}
    run(() async {
      final state = await widget.native.invokeMapMethod<String, dynamic>('personalMediaStatus');
      if (mounted && state != null) describe(state);
      if(widget.tvId!=null&&mounted)await restoreActivePlayback();
    });
  }

  Future<void> restoreActivePlayback() async {
    if(!mounted||!screenVisible||restoring||widget.tvId==null)return;
    restoring=true;
    try{
      final row=await widget.native.invokeMapMethod<String,dynamic>('personalPlaybackStatus',{'id':widget.tvId});
      if(mounted&&screenVisible&&row!=null&&row['commandId'] is String&&['loading','playing','paused'].contains(row['status'])){
        commandId=row['commandId'] as String;watch.select(commandId!);
        watch.offer(commandId!,row);
      }else if(mounted&&widget.playbackOnly){setState(()=>playback={'status':row?['status']=='idle'?'idle':'unknown'});}
    }catch(_){if(mounted&&widget.playbackOnly)setState(()=>playback={'status':'unknown'});}
    finally{restoring=false;}
  }

  Future<void> run(Future<void> Function() task) async {
    if (busy) return;
    setState(() => busy = true);
    try {
      await task();
    } on PlatformException catch (error) {
      if (mounted) setState(() {
        files = [];
        revision = '';
        note = error.message ?? 'Папка или выбранный файл недоступны.';
      });
    } catch (_) {
      if (mounted) setState(() {
        files = [];
        revision = '';
        note = 'Папка или выбранный файл недоступны.';
      });
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  void describe(Map<String, dynamic> state) {
    setState(() {
      loaded = true;
      selected = state['selected'] == true;
      permission = state['permission'] == true;
      historyEnabled=state['historyEnabled']==true;
      historyCount=(state['historyCount'] as num?)?.toInt()??0;
      files = [];
      revision = '';
      note = permission
          ? 'Папка подключена. Нажмите «Обновить список».'
          : selected
              ? 'Доступ к папке потерян. Выберите её заново или отключите.'
              : 'Выберите локальную папку с личными медиа.';
    });
  }

  Future<void> choose() => run(() async {
    final state = await widget.native.invokeMapMethod<String, dynamic>('personalMediaChoose');
    if (mounted && state != null) describe(state);
  });

  Future<void> scan() => run(() async {
    setState(() { note = 'Читаем метаданные…'; files = []; revision = ''; searchQuery='';searchController.clear(); });
    final state = await widget.native.invokeMapMethod<String, dynamic>('personalMediaScan');
    if (!mounted || state == null) return;
    describe(state);
    if (state['permission'] != true) return;
    setState(() {
      revision = state['revision'] as String? ?? '';
      final raw = state['files'];
      files = raw is List
          ? raw.whereType<Map>().map((v) => Map<String, dynamic>.from(v)).toList()
          : [];
      final folders = state['folders'] as int? ?? 0;
      final scanned = state['scanned'] as int? ?? 0;
      note = 'Найдено медиа: ${files.length}. Просмотрено записей: $scanned.'
          '${state['truncated'] == true ? ' Показана ограниченная выборка.' : ''}'
          '${folders > 0 ? ' Подпапки ($folders) не сканировались.' : ''}';
    });
  });

  Future<void> forget() => run(() async {
    final state = await widget.native.invokeMapMethod<String, dynamic>('personalMediaForget');
    if (mounted && state != null) describe(state);
  });

  Future<void> inspect(Map<String, dynamic> row) async {
    Map<String, dynamic>? report;
    await run(() async {
      report = await widget.native.invokeMapMethod<String, dynamic>(
        'personalMediaInspect', {'revision': revision, 'id': row['id'], if(widget.tvId!=null)'tvId':widget.tvId});
    });
    if (!mounted || report == null) return;
    await showModalBottomSheet<void>(
      context: context, isScrollControlled: true, useSafeArea: true,
      builder: (context) => MediaDoctorSheet(
        name: row['name'] as String? ?? 'Без имени', report: report!),
    );
  }

  Future<void> saveOnTv(Map<String,dynamic> row) async {
    final tv=widget.tvId, selection=revision;
    if(!canPlay||tv==null||!screenVisible)return;
    setState(()=>awaitingConfirmation=true);
    final confirmed=await showDialog<bool>(context:context,builder:(ctx)=>AlertDialog(
      title:Text('Сохранить на $tvName?'),
      content:SingleChildScrollView(child:Column(mainAxisSize:MainAxisSize.min,crossAxisAlignment:CrossAxisAlignment.start,children:[
        Text(row['name'] as String? ?? 'Видео'),
        Text(size(row['bytes'])),
        const SizedBox(height:8),
        const Text('На ТВ откройте «Файлы». Перед началом будет видно свободное место и потребуется подтверждение. Выключать телефон можно после успешного сохранения и открытия копии на ТВ. Отключение папки не удалит уже сохранённую копию.'),
      ])),
      actions:[TextButton(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
        FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:const Text('Предложить файл'))],
    ));
    if(!mounted)return;
    setState(()=>awaitingConfirmation=false);
    if(confirmed!=true||!screenVisible||!canPlay||selection!=revision||tv!=widget.tvId)return;
    setState(()=>playBusy=true);
    String message;
    try{
      final answer=await widget.native.invokeMapMethod<String,dynamic>('personalMediaOfferToTv',
        {'revision':selection,'id':row['id'],'tvId':tv,'confirmed':true});
      message=switch(answer?['status']){
        'offered' => 'Предложение ждёт подтверждения. Откройте «Файлы» на ТВ. Для отмены откройте «Файлы» на телефоне.',
        'tv_unready' => 'Проверьте выбранный ТВ и запустите сервер NODE01.',
        'unsupported' => 'Этот файл не подходит для сохранения на ТВ. Проверьте формат, имя и размер (до 8 ГБ).',
        _ => 'Не удалось предложить файл. Проверьте разрешение папки, связь с ТВ и предыдущую передачу.',
      };
    }catch(_){message='Выбранный файл или разрешение папки недоступны. Обновите список.';}
    if(!mounted)return;
    setState((){playBusy=false;note=message;});
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content:Text(message)));
  }

  String playbackLabel(String? value) => switch (value) {
    'offered' => 'Команда отправлена',
    'accepted' => 'Телевизор принял команду',
    'loading' => 'Загружается видео',
    'playing' => 'Идёт просмотр',
    'paused' => 'Пауза',
    'ended' => 'Просмотр завершён',
    'failed' => 'Не удалось воспроизвести',
    'cancelled' => 'Команда отменена',
    'expired' => 'Срок команды истёк',
    'replaced' => 'Открыто другое видео',
    'replacement_required' => 'Просмотр уже запущен. Подтвердите замену ещё раз.',
    'tv_unready' => 'ТВ не готов. Обновите приложение ТВ и откройте NODE01.',
    'stale_result' => 'Выбор файла устарел. Подготовьте видео ещё раз.',
    'stale_resume' => 'Сохранённая позиция изменилась. Выберите видео ещё раз.',
    'pending' => 'Предыдущая команда ещё выполняется.',
    'media_unavailable' => 'Файл или разрешение папки недоступны.',
    'busy' || 'capacity' => 'Станция занята. Повторите позже.',
    'unknown' => 'Нет подтверждённого результата. Проверьте состояние ТВ.',
    _ => 'Команда не подтверждена.',
  };
  String playbackDuration(dynamic ms) {
    final seconds = ms is num ? (ms.toInt() ~/ 1000).clamp(0,86400) : 0;
    return '${seconds ~/ 60}:${(seconds % 60).toString().padLeft(2,'0')}';
  }
  void applyPlayback(Map<String,dynamic> row){
    if(!mounted)return;
    final id=commandId;
    if(id==null)setState(()=>playback=row);
    else watch.offer(id,row);
  }
  Future<void> refreshPlayback()=>watch.refresh();
  Future<void> playOnTv(Map<String,dynamic> row) async {
    final tv=widget.tvId;
    if (!canPlay || tv==null || !screenVisible) return;
    setState(() => playBusy=true);
    Map<String,dynamic>? prepared;
    try {
      prepared=await widget.native.invokeMapMethod<String,dynamic>('personalPlaybackPrepare',
        {'revision':revision,'id':row['id'],'tvId':tv});
    } catch (_) {
      if(mounted)setState(()=>note=playbackLabel('media_unavailable'));
    }
    if(!mounted) return;
    if(prepared==null || prepared['status']!='ready' || prepared['commandId'] is! String || prepared['resultId'] is! String){
      if(prepared!=null)setState(()=>note=playbackLabel(prepared?['status']?.toString()));
      setState(()=>playBusy=false);
      return;
    }
    final offer=prepared;
    final active=offer['active'] is Map ? Map<String,dynamic>.from(offer['active'] as Map) : <String,dynamic>{};
    final replacement=active['sessionId'] is String && ['loading','playing','paused'].contains(active['status'])
      ? active['sessionId'] as String : '';
    final selectedTitle=offer['title'] as String? ?? row['name'] as String? ?? 'Видео';
    final resume=(offer['resumePositionMs'] as num?)?.toInt()??0;
    // The confirmation is not a running network operation. Do not animate
    // an indeterminate progress bar under the modal.
    setState((){playBusy=false;awaitingConfirmation=true;});
    final confirmed=await showDialog<int>(context:context,builder:(ctx)=>AlertDialog(
      title:Text(replacement.isEmpty?'Смотреть на $tvName?':'Заменить просмотр на $tvName?'),
      content:SingleChildScrollView(child:Column(mainAxisSize:MainAxisSize.min,crossAxisAlignment:CrossAxisAlignment.start,children:[
        Text(selectedTitle,style:const TextStyle(fontWeight:FontWeight.w600)),
        const SizedBox(height:8),
        Text('${size(offer['bytes'])} · исходное качество файла'),
        const Text('Видео будет читаться с телефона по Wi-Fi без полной копии на ТВ. Оставьте телефон и NODE01 включёнными.'),
        if(replacement.isNotEmpty)const Padding(padding:EdgeInsets.only(top:8),child:Text('Текущий просмотр будет остановлен после подтверждения новой команды.')),
      ])),
      actions:[
        TextButton(onPressed:()=>Navigator.pop(ctx),child:const Text('Отмена')),
        if(resume>0)TextButton(onPressed:()=>Navigator.pop(ctx,0),child:const Text('С начала')),
        FilledButton(onPressed:()=>Navigator.pop(ctx,resume>0?resume:0),child:Text(resume>0?'Продолжить с ${playbackDuration(resume)}':replacement.isEmpty?'Смотреть':'Заменить просмотр')),
      ],
    ));
    if(!mounted)return;
    if(confirmed==null||!screenVisible){setState(()=>awaitingConfirmation=false);return;}
    setState((){awaitingConfirmation=false;playBusy=true;controlNote='';});
    final id=offer['commandId'] as String;
    commandId=id;watch.select(id);
    try{
      final result=await widget.native.invokeMapMethod<String,dynamic>('personalPlaybackOffer',{
        'id':tv,'commandId':id,'resultId':offer['resultId'],'replace':replacement,'confirmed':true,
        if(confirmed>0)'positionMs':confirmed,
      });
      if(mounted&&id==commandId)applyPlayback(result??{'status':'unknown'});
    }catch(_){
      if(mounted&&id==commandId){applyPlayback({'status':'unknown'});await refreshPlayback();}
    }finally{
      if(mounted)setState(()=>playBusy=false);
    }
  }
  Future<void> changeHistory(bool enabled) async {
    final answer=await showDialog<bool>(context:context,builder:(ctx)=>AlertDialog(
      title:Text(enabled?'Включить историю просмотров?':'Выключить историю?'),
      content:Text(enabled?'NODE01 будет хранить только локальные позиции личных видео на телефоне. Можно продолжить на другом привязанном ТВ.':'Сохранённые позиции будут удалены. Видео останутся без изменений.'),
      actions:[TextButton(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
        FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:Text(enabled?'Включить':'Выключить и очистить'))],
    ));
    if(!mounted||answer!=true)return;
    await run(()async{
      final state=await widget.native.invokeMapMethod<String,dynamic>('personalHistoryEnable',{'enabled':enabled,'confirmed':true});
      if(mounted&&state!=null){setState((){
        historyEnabled=state['historyEnabled']==true;historyCount=(state['historyCount'] as num?)?.toInt()??0;
        for(final row in files){row.remove('resumePositionMs');row.remove('resumeDurationMs');}
      });}
    });
  }
  Future<void> clearHistory([Map<String,dynamic>? row]) async{
    final answer=await showDialog<bool>(context:context,builder:(ctx)=>AlertDialog(
      title:Text(row==null?'Очистить историю просмотров?':'Удалить сохранённую позицию?'),
      content:const Text('Файлы не будут удалены. Если история включена, текущий просмотр может сохранить новую позицию.'),
      actions:[TextButton(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
        FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:const Text('Очистить'))],
    ));
    if(!mounted||answer!=true)return;
    await run(()async{
      final state=await widget.native.invokeMapMethod<String,dynamic>('personalHistoryClear',{
        'confirmed':true,if(row!=null)'revision':revision,if(row!=null)'id':row['id'],
      });
      if(mounted&&state!=null)setState((){
        historyCount=(state['historyCount'] as num?)?.toInt()??0;
        for(final entry in files){if(row==null||entry==row){entry.remove('resumePositionMs');entry.remove('resumeDurationMs');}}
      });
    });
  }
  String newControlId() {
    final random=Random.secure();
    return List.generate(16,(_)=>random.nextInt(256).toRadixString(16).padLeft(2,'0')).join();
  }
  Future<void> sendControl(String operation,int position) async {
    final session=playback['sessionId'],tv=widget.tvId;
    if(!mounted||!screenVisible||controlBusy||playBusy||session is! String||tv==null||
      !['playing','paused'].contains(playback['status'])||playback['playerFresh']==false)return;
    final id=newControlId();
    setState((){controlId=id;controlBusy=true;controlPolls=0;controlNote='Передаём команду…';seekPreview=null;});
    try{
      final answer=await widget.native.invokeMapMethod<String,dynamic>('personalPlaybackControl',{
        'id':tv,'controlId':id,'sessionId':session,'operation':operation,'positionMs':position,
      });
      if(mounted&&controlId==id)applyControl(answer??{'status':'unknown'});
    }catch(_){
      // ADB may have delivered the command despite a lost response. Only
      // look up the SAME ID, never send the desired operation a second time.
      if(mounted&&controlId==id)await refreshControl();
    }
  }
  Future<void> refreshControl() async {
    final id=controlId,tv=widget.tvId;
    if(!mounted||!screenVisible||id==null||tv==null||!controlBusy)return;
    try{
      final answer=await widget.native.invokeMapMethod<String,dynamic>('personalPlaybackControlStatus',{'id':tv,'controlId':id});
      if(mounted&&controlId==id){controlPolls++;applyControl(answer??{'status':'unknown'});}
    }catch(_){if(mounted&&controlId==id)applyControl({'status':'unknown'});}
  }
  void applyControl(Map<String,dynamic> answer){
    controlTimer?.cancel();controlTimer=null;
    if(!mounted)return;
    final status=answer['status'];
    if(status=='pending'&&controlPolls<16){
      setState(()=>controlNote='Ждём подтверждение плеера…');
      if(screenVisible)controlTimer=Timer(const Duration(milliseconds:750),()=>unawaited(refreshControl()));
      return;
    }
    setState((){
      controlBusy=false;
      controlNote=status=='applied'?'Команда подтверждена':
        status=='expired'||status=='pending'?'Команда не подтверждена. Проверьте просмотр.':
        status=='no_session'||status=='tv_unready'?'Активный просмотр недоступен.':
        'Команда не подтверждена. Проверьте состояние ТВ.';
    });
    if(screenVisible)unawaited(refreshPlayback());
  }
  Widget playbackCard() {
    final state=playback['status']?.toString();
    final issue=PlaybackIssue.from(playback);
    final canControl=['playing','paused'].contains(state)&&playback['playerFresh']!=false&&playback['sessionId'] is String;
    final duration=(playback['durationMs'] as num?)?.toDouble()??0;
    final position=(seekPreview??(playback['positionMs'] as num?)?.toDouble()??0).clamp(0.0,duration>0?duration:0).toDouble();
    return Card(child:Padding(padding:const EdgeInsets.all(14),child:Column(
      crossAxisAlignment:CrossAxisAlignment.start,
      children:[
        Text(tvName,style:const TextStyle(fontWeight:FontWeight.w600)),
        if(playback['title'] is String)Text(playback['title'] as String,maxLines:2,overflow:TextOverflow.ellipsis),
        const SizedBox(height:4),
        if(issue!=null)PlaybackIssueCard(issue:issue,onRefresh:playBusy?null:refreshPlayback,
          onChoose:!widget.playbackOnly&&canPlay&&visibleFiles.any((r)=>r['mime'] is String&&(r['mime'] as String).startsWith('video/'))?existingChoices:null)
        else Text(playbackStatusText(playback,playbackLabel(state)),key:const ValueKey('personalPlaybackState')),
        if(playback['launchUncertain']==true)const Text('Ответ ADB не подтверждён. Проверяем тот же запуск, не повторяем его.'),
        if(playback['durationMs'] is num)Text('${playbackDuration(playback['positionMs'])} / ${playbackDuration(playback['durationMs'])}'),
        if(playback['kind']=='online'&&playback['quality'] is num)Text('Выбрано: ${playback["quality"]==0?"авто":"${playback["quality"]}p"}'),
        if(playback['actualHeight'] is num)Text('Фактическая высота: ${playback['actualHeight']}p')
        else if(playback['kind']=='online')const Text('Фактическое качество неизвестно'),
        if(canControl)...[
          if(duration>0)Slider(
            key:const ValueKey('personalPlaybackSeek'),value:position,max:duration,
            onChanged:playBusy||controlBusy?null:(value)=>setState(()=>seekPreview=value),
            onChangeEnd:playBusy||controlBusy?null:(value)=>unawaited(sendControl('seek',value.round())),
          ),
          FilledButton.icon(
            onPressed:playBusy||controlBusy?null:()=>sendControl(state=='playing'?'pause':'play',0),
            icon:Icon(state=='playing'?Icons.pause:Icons.play_arrow),
            label:Text(state=='playing'?'Пауза':'Воспроизвести'),
          ),
        ],
        if(controlNote.isNotEmpty)Text(controlNote,key:const ValueKey('personalPlaybackControlStatus')),
        if(playback['streamQuality'] is Map)StreamQuality(report:playback['streamQuality'] as Map),
        if(playback['playbackTiming'] is Map)PlaybackTimingCard(timing:playback['playbackTiming'] as Map,online:playback['kind']=='online',automatic:playback['quality']==0),

        if(commandId!=null&&issue==null)Wrap(spacing:8,children:[
          TextButton.icon(onPressed:playBusy?null:refreshPlayback,icon:const Icon(Icons.refresh),label:const Text('Проверить просмотр')),
          if(['offered','accepted'].contains(state))
            TextButton(onPressed:playBusy?null:() async {
              await widget.native.invokeMethod('personalPlaybackCancel',{'id':widget.tvId});
              if(mounted)await refreshPlayback();
            },child:const Text('Отменить запуск')),
        ]),
      ],
    )));
  }

  void searchLocal() {
    final query=searchController.text.trim().toLowerCase();
    setState(()=>searchQuery=query);
  }
  String size(dynamic value) {
    if (value is! num || value < 0) return 'Размер не указан';
    if (value < 1024) return '${value.toInt()} Б';
    if (value < 1048576) return '${(value / 1024).toStringAsFixed(1)} КБ';
    if (value < 1073741824) return '${(value / 1048576).toStringAsFixed(1)} МБ';
    return '${(value / 1073741824).toStringAsFixed(1)} ГБ';
  }

  @override
  Widget build(BuildContext context) {
    if(widget.playbackOnly)return Scaffold(appBar:AppBar(title:const Text('Текущий просмотр')),
      body:ListView(padding:const EdgeInsets.all(16),children:[
        if(playback.isEmpty)const Center(child:CircularProgressIndicator())
        else if(commandId!=null)playbackCard()
        else ...[
          Text(tvName,style:Theme.of(context).textTheme.titleMedium),
          Text(playback['status']=='idle'?'На выбранном ТВ нет активного просмотра.':'Не удалось подтвердить текущий просмотр.'),
          OutlinedButton.icon(onPressed:restoreActivePlayback,icon:const Icon(Icons.refresh),label:const Text('Проверить просмотр')),
        ],
      ]));
    final shown=visibleFiles;
    return Scaffold(
    appBar: AppBar(title: const Text('Личные медиа')),
    body: CustomScrollView(slivers: [
      SliverToBoxAdapter(child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          const Text('Локальная медиапапка', style: TextStyle(fontSize: 22,fontWeight: FontWeight.bold)),
          const SizedBox(height: 8),
          const Text('Только файлы из выбранной папки на телефоне или карте памяти. Без загрузки в интернет, без фонового сканирования. Список включает до 250 записей одного уровня.'),
          const SizedBox(height: 12),
          Wrap(spacing: 8, runSpacing: 8, children: [
            FilledButton.icon(
              onPressed: busy ? null : choose,
              icon: const Icon(Icons.folder_open),
              label: Text(selected ? 'Выбрать другую' : 'Выбрать папку')),
            OutlinedButton.icon(
              onPressed: busy || !permission ? null : scan,
              icon: const Icon(Icons.refresh),
              label: const Text('Обновить список')),
            if (selected) TextButton.icon(
              onPressed: busy ? null : forget,
              icon: const Icon(Icons.link_off),
              label: const Text('Отключить папку')),
            if (!loaded && !busy) TextButton(
              onPressed: () => run(() async {
                final state = await widget.native.invokeMapMethod<String, dynamic>('personalMediaStatus');
                if (mounted && state != null) describe(state);
              }),
              child: const Text('Проверить разрешение')),
          ]),
          const SizedBox(height: 10),
          if (widget.tvId != null) Text('Экран для просмотра: $tvName',key:const ValueKey('personalPlaybackTarget'))
          else const Text('Чтобы смотреть на ТВ, сначала выберите телевизор в разделе «ТВ».'),
          if (widget.tvId!=null) SwitchListTile(
            contentPadding:EdgeInsets.zero,title:const Text('Продолжать просмотр'),
            subtitle:Text(historyEnabled?'Сохранено позиций: $historyCount':'Локальная история выключена'),
            value:historyEnabled,onChanged:busy||playBusy?null:changeHistory,
          ),
          if(historyEnabled&&historyCount>0)TextButton.icon(onPressed:busy||playBusy?null:()=>clearHistory(),
            icon:const Icon(Icons.delete_outline),label:const Text('Очистить историю')),
          if (busy || playBusy) const LinearProgressIndicator(),
          if (playback.isNotEmpty) playbackCard(),
          SizedBox(key:choicesAnchor),
          Text(note, key: const ValueKey('personalMediaStatus')),
          if(files.isNotEmpty)...[
            const SizedBox(height:12),
            TextField(controller:searchController,maxLength:120,key:const ValueKey('personalMediaQuery'),
              textInputAction:TextInputAction.search,
              onSubmitted:(_)=>searchLocal(),
              decoration:InputDecoration(labelText:'Поиск по личным файлам',counterText:'',
                suffixIcon:IconButton(tooltip:'Найти в папке',onPressed:searchLocal,icon:const Icon(Icons.search)))),
            if(searchQuery.isNotEmpty)Row(children:[
              Expanded(child:Text('Найдено: ${shown.length} из ${files.length}',key:const ValueKey('personalMediaSearchCount'))),
              TextButton(onPressed:(){searchController.clear();searchLocal();},child:const Text('Сбросить')),
            ]),
          ],
          if (files.isNotEmpty) const Padding(
            padding: EdgeInsets.only(top: 12),
            child: Text('Нажмите файл, чтобы открыть его выбранным вами приложением Android. Оно получит доступ на чтение только этого файла. Для видео нажмите значок проверки справа, чтобы узнать кодек, размер и оценку битрейта. Для просмотра на выбранном ТВ нажмите значок телевизора.')),
        ]),
      )),
      SliverList(delegate: SliverChildBuilderDelegate((context, index) {
        final row = shown[index], mime = row['mime'] as String? ?? '';
        final video=mime.startsWith('video/');
        return Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
        ListTile(
          leading: Icon(mime.startsWith('video/') ? Icons.movie_outlined : mime.startsWith('audio/') ? Icons.audiotrack : Icons.image_outlined),
          title: Text(row['name'] as String? ?? 'Без имени', maxLines: 2, overflow: TextOverflow.ellipsis),
          subtitle: Text(row['resumePositionMs'] is num?'${size(row['bytes'])} · продолжить с ${playbackDuration(row['resumePositionMs'])}':size(row['bytes'])),
          trailing: mime.startsWith('video/')
              ? Row(mainAxisSize: MainAxisSize.min, children: [
                  IconButton(
                    tooltip: 'Проверить видео',
                    onPressed: busy || !permission || revision.isEmpty ? null : () => inspect(row),
                    icon: const Icon(Icons.info_outline)),
                  if(row['resumePositionMs'] is num)IconButton(tooltip:'Удалить сохранённую позицию',onPressed:busy||playBusy?null:()=>clearHistory(row),icon:const Icon(Icons.delete_outline))
                  else const Icon(Icons.open_in_new),
                ])
              : const Icon(Icons.open_in_new),
          enabled: !busy && !playBusy && permission && revision.isNotEmpty,
          onTap: () => run(() async {
            await widget.native.invokeMethod('personalMediaOpen', {'revision': revision, 'id': row['id']});
          }),
        ),
        if(video&&widget.tvId!=null)Padding(
          padding:const EdgeInsets.symmetric(horizontal:12),
          child:Wrap(spacing:8,runSpacing:4,children:[
            Tooltip(message:'Смотреть на ТВ',child:TextButton.icon(
              onPressed:canPlay?()=>playOnTv(row):null,
              icon:const Icon(Icons.tv_outlined),label:const Text('Смотреть с телефона'))),
            TextButton.icon(onPressed:canPlay&&row['bytes'] is num&&(row['bytes'] as num)>=16&&(row['bytes'] as num)<=8589934592?()=>saveOnTv(row):null,
              icon:const Icon(Icons.download_outlined),label:const Text('Сохранить на ТВ')),
          ]),
        ),
        ]);
      }, childCount: shown.length)),
    ]),
  );
  }
}
