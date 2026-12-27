import 'dart:async';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'media_doctor.dart';

/// Personal folder and explicit playback on one selected TV. Polls the local command only while this screen is visible.
class PersonalMediaScreen extends StatefulWidget {
  const PersonalMediaScreen({super.key, required this.native, this.tvId, this.tvName});
  final MethodChannel native;
  final String? tvId, tvName;

  @override
  State<PersonalMediaScreen> createState() => _PersonalMediaScreenState();
}

class _PersonalMediaScreenState extends State<PersonalMediaScreen> with WidgetsBindingObserver {
  bool busy = false, selected = false, permission = false, loaded = false;
  String revision = '', note = 'Проверяем разрешение…';
  List<Map<String, dynamic>> files = [];
  Map<String,dynamic> playback = {};
  String? commandId;
  bool playBusy = false, pollBusy = false, screenVisible = true;
  Timer? playTimer;
  int polls = 0;
  String get tvName => widget.tvName ?? 'Выбранный ТВ';
  bool get canPlay => widget.tvId != null && permission && revision.isNotEmpty && !busy && !playBusy;

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    screenVisible = state == AppLifecycleState.resumed;
    if (!screenVisible) {
      playTimer?.cancel();
      playTimer = null;
    } else if (commandId != null) {
      unawaited(refreshPlayback());
    }
  }
  @override
  void dispose() {
    playTimer?.cancel();
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    run(() async {
      final state = await widget.native.invokeMapMethod<String, dynamic>('personalMediaStatus');
      if (mounted && state != null) describe(state);
    });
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
    setState(() { note = 'Читаем метаданные…'; files = []; revision = ''; });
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
        'personalMediaInspect', {'revision': revision, 'id': row['id']});
    });
    if (!mounted || report == null) return;
    await showModalBottomSheet<void>(
      context: context, isScrollControlled: true, useSafeArea: true,
      builder: (context) => MediaDoctorSheet(
        name: row['name'] as String? ?? 'Без имени', report: report!),
    );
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
  void applyPlayback(Map<String,dynamic> row) {
    if (!mounted) return;
    setState(() => playback = row);
    playTimer?.cancel();
    playTimer = null;
    final state = row['status'];
    if (!screenVisible || commandId == null) return;
    if (['offered','accepted','loading'].contains(state) && polls < 45) {
      playTimer = Timer(const Duration(seconds: 2), () => unawaited(refreshPlayback()));
    } else if (state == 'playing' || state == 'paused') {
      playTimer = Timer(const Duration(seconds: 15), () => unawaited(refreshPlayback()));
    }
  }
  Future<void> refreshPlayback() async {
    final id=commandId, tv=widget.tvId;
    if (!mounted || !screenVisible || pollBusy || id==null || tv==null) return;
    pollBusy=true;
    try {
      final row=await widget.native.invokeMapMethod<String,dynamic>('personalPlaybackStatus',{'id':tv,'commandId':id});
      if (mounted && id==commandId && row!=null) {
        polls++;
        applyPlayback(row);
      }
    } catch (_) {
      if (mounted && id==commandId) applyPlayback({'status':'unknown'});
    } finally {
      pollBusy=false;
    }
  }
  Future<void> playOnTv(Map<String,dynamic> row) async {
    final tv=widget.tvId;
    if (!canPlay || tv==null || !screenVisible) return;
    setState(() => playBusy=true);
    Map<String,dynamic>? prepared;
    try {
      prepared=await widget.native.invokeMapMethod<String,dynamic>('personalPlaybackPrepare',
        {'revision':revision,'id':row['id'],'tvId':tv});
    } catch (_) {
      if(mounted) applyPlayback({'status':'media_unavailable'});
    }
    if(!mounted) return;
    if(prepared==null || prepared['status']!='ready' || prepared['commandId'] is! String || prepared['resultId'] is! String){
      if(prepared!=null) applyPlayback(prepared);
      setState(()=>playBusy=false);
      return;
    }
    final offer=prepared;
    final active=offer['active'] is Map ? Map<String,dynamic>.from(offer['active'] as Map) : <String,dynamic>{};
    final replacement=active['sessionId'] is String && ['loading','playing','paused'].contains(active['status'])
      ? active['sessionId'] as String : '';
    final selectedTitle=offer['title'] as String? ?? row['name'] as String? ?? 'Видео';
    final confirmed=await showDialog<bool>(context:context,builder:(ctx)=>AlertDialog(
      title:Text(replacement.isEmpty?'Смотреть на $tvName?':'Заменить просмотр на $tvName?'),
      content:SingleChildScrollView(child:Column(mainAxisSize:MainAxisSize.min,crossAxisAlignment:CrossAxisAlignment.start,children:[
        Text(selectedTitle,style:const TextStyle(fontWeight:FontWeight.w600)),
        const SizedBox(height:8),
        Text('${size(offer['bytes'])} · исходное качество файла'),
        const Text('Видео будет читаться с телефона по Wi-Fi без полной копии на ТВ.'),
        if(replacement.isNotEmpty)const Padding(padding:EdgeInsets.only(top:8),child:Text('Текущий просмотр будет остановлен после подтверждения новой команды.')),
      ])),
      actions:[
        TextButton(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
        FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:Text(replacement.isEmpty?'Смотреть':'Заменить просмотр')),
      ],
    ));
    if(!mounted)return;
    if(confirmed!=true||!screenVisible){setState(()=>playBusy=false);return;}
    final id=offer['commandId'] as String;
    commandId=id;polls=0;playTimer?.cancel();playTimer=null;
    try{
      final result=await widget.native.invokeMapMethod<String,dynamic>('personalPlaybackOffer',{
        'id':tv,'commandId':id,'resultId':offer['resultId'],'replace':replacement,'confirmed':true,
      });
      if(mounted&&id==commandId)applyPlayback(result??{'status':'unknown'});
    }catch(_){
      if(mounted&&id==commandId){applyPlayback({'status':'unknown'});await refreshPlayback();}
    }finally{
      if(mounted)setState(()=>playBusy=false);
    }
  }
  Widget playbackCard() {
    final state=playback['status']?.toString();
    return Card(child:Padding(padding:const EdgeInsets.all(14),child:Column(
      crossAxisAlignment:CrossAxisAlignment.start,
      children:[
        Text(tvName,style:const TextStyle(fontWeight:FontWeight.w600)),
        if(playback['title'] is String)Text(playback['title'] as String,maxLines:2,overflow:TextOverflow.ellipsis),
        const SizedBox(height:4),
        Text(playbackLabel(state),key:const ValueKey('personalPlaybackState')),
        if(playback['launchUncertain']==true)const Text('Ответ ADB не подтверждён. Проверяем тот же запуск, не повторяем его.'),
        if(playback['durationMs'] is num)Text('${playbackDuration(playback['positionMs'])} / ${playbackDuration(playback['durationMs'])}'),
        if(playback['actualHeight'] is num)Text('Фактическая высота: ${playback['actualHeight']}p'),
        if(commandId!=null)Wrap(spacing:8,children:[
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

  String size(dynamic value) {
    if (value is! num || value < 0) return 'Размер не указан';
    if (value < 1024) return '${value.toInt()} Б';
    if (value < 1048576) return '${(value / 1024).toStringAsFixed(1)} КБ';
    if (value < 1073741824) return '${(value / 1048576).toStringAsFixed(1)} МБ';
    return '${(value / 1073741824).toStringAsFixed(1)} ГБ';
  }

  @override
  Widget build(BuildContext context) => Scaffold(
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
          if (busy || playBusy) const LinearProgressIndicator(),
          if (playback.isNotEmpty) playbackCard(),
          Text(note, key: const ValueKey('personalMediaStatus')),
          if (files.isNotEmpty) const Padding(
            padding: EdgeInsets.only(top: 12),
            child: Text('Нажмите файл, чтобы открыть его выбранным вами приложением Android. Оно получит доступ на чтение только этого файла. Для видео нажмите значок проверки справа, чтобы узнать кодек, размер и оценку битрейта. Для просмотра на выбранном ТВ нажмите значок телевизора.')),
        ]),
      )),
      SliverList(delegate: SliverChildBuilderDelegate((context, index) {
        final row = files[index], mime = row['mime'] as String? ?? '';
        return ListTile(
          leading: Icon(mime.startsWith('video/') ? Icons.movie_outlined : mime.startsWith('audio/') ? Icons.audiotrack : Icons.image_outlined),
          title: Text(row['name'] as String? ?? 'Без имени', maxLines: 2, overflow: TextOverflow.ellipsis),
          subtitle: Text(size(row['bytes'])),
          trailing: mime.startsWith('video/')
              ? Row(mainAxisSize: MainAxisSize.min, children: [
                  IconButton(
                    tooltip: 'Проверить видео',
                    onPressed: busy || !permission || revision.isEmpty ? null : () => inspect(row),
                    icon: const Icon(Icons.info_outline)),
                  if(widget.tvId!=null)IconButton(
                    tooltip:'Смотреть на ТВ',
                    onPressed:canPlay?()=>playOnTv(row):null,
                    icon:const Icon(Icons.tv_outlined)),
                  const Icon(Icons.open_in_new),
                ])
              : const Icon(Icons.open_in_new),
          enabled: !busy && !playBusy && permission && revision.isNotEmpty,
          onTap: () => run(() async {
            await widget.native.invokeMethod('personalMediaOpen', {'revision': revision, 'id': row['id']});
          }),
        );
      }, childCount: files.length)),
    ]),
  );
}
