import 'dart:async';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import '../viewing_check.dart';
import 'cinema_status.dart';
import 'components.dart';
import 'network_routes.dart';

/// The screen performs only a local snapshot on entry/explicit refresh. Search
/// and TV operations are handed to the existing independently confirmed flows.
class ViewingCheckScreen extends StatefulWidget {
  const ViewingCheckScreen({super.key, required this.native, required this.tvId, required this.tvName,this.onOpenSources});
  final MethodChannel native;
  final String? tvId, tvName;
  final VoidCallback? onOpenSources;
  @override
  State<ViewingCheckScreen> createState()=>_ViewingCheckScreenState();
}

class _ViewingCheckScreenState extends State<ViewingCheckScreen> with WidgetsBindingObserver {
  final model=ViewingCheckModel();
  bool busy=false, foreground=true, searchOpen=false;
  Timer? freshness;
  int transferVisit=0;
  bool get selected=>widget.tvId!=null;
  @override
  void initState(){
    super.initState();WidgetsBinding.instance.addObserver(this);
    WidgetsBinding.instance.addPostFrameCallback((_) {if(mounted) refresh();});
  }
  @override
  void dispose(){WidgetsBinding.instance.removeObserver(this);freshness?.cancel();model.invalidate();super.dispose();}
  @override
  void didChangeAppLifecycleState(AppLifecycleState state){
    if(state==AppLifecycleState.resumed){foreground=true;return;}
    foreground=false;transferVisit++;freshness?.cancel();model.invalidate();
    if(mounted)setState(()=>busy=false);
  }
  Future<void> refresh({int? searchTicket,ViewingSearchEvidence? evidence,int? transferTicket,ViewingTransferEvidence? transfer})async{
    if(busy||!foreground||!mounted)return;
    freshness?.cancel();final serial=model.beginRead();setState(()=>busy=true);
    Object? result;
    try{result=await widget.native.invokeMethod('viewingCheckSnapshot',{
      if(selected) 'id':widget.tvId,
      'refreshSources':model.mode==ViewingMode.torrents,
    });}catch(_){result=null;}
    if(!mounted||!foreground||!model.accept(serial,result))return;
    bool accepted=false,transferAccepted=false;
    setState((){
      if(searchTicket!=null)accepted=model.acceptSearch(searchTicket,evidence);
      if(transferTicket!=null)transferAccepted=model.acceptTransfer(transferTicket,transfer);
      busy=false;
    });
    if(evidence!=null&&!accepted)ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content:Text('Условия проверки изменились. Результат не засчитан.')));
    if(transferTicket!=null&&!transferAccepted)ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content:Text('Передача не подтверждена: условия изменились или ответ недоступен.')));
    if(model.fresh){
      final now=DateTime.now(),search=model.searchEvidence,p2p=model.transferEvidence;
      var remaining=const Duration(seconds:60);
      for(final at in [search?.checkedAt,p2p?.at].whereType<DateTime>()){
        final candidate=ViewingSearchEvidence.lifetime-now.difference(at);
        if(candidate<remaining)remaining=candidate;
      }
      freshness=Timer(remaining>Duration.zero?remaining:Duration.zero,(){if(mounted&&foreground)setState(model.expire);});
    }
  }
  Future<void> openSearch() async {
    if(searchOpen||busy||!foreground)return;
    final ticket=model.beginSearch(selected:selected);
    if(ticket==null)return;
    freshness?.cancel();
    setState(()=>searchOpen=true);
    final evidence=await Navigator.of(context).push<ViewingSearchEvidence>(MaterialPageRoute(
      builder:(_)=>NetworkRoutesScreen(native:widget.native,cinemaEntry:true,returnToViewing:true,onOpenSources:widget.onOpenSources)));
    if(!mounted)return;
    setState(()=>searchOpen=false);
    // Keep this screen and obtain a fresh local snapshot (never repeat search).
    // If the app backgrounded or TV/network scope changed, the ticket is invalid.
    if(foreground)await refresh(searchTicket:ticket,evidence:evidence);
  }
  Future<void> measureTransfer()async{
    if(busy||!foreground||!model.canTransfer(selected:selected))return;
    final visit=++transferVisit;
    final agreed=await showDialog<bool>(context:context,builder:(ctx)=>AlertDialog(
      scrollable:true,title:const Text('Проверить передачу'),
      content:const Text('На выбранном ТВ откройте один разрешённый материал. Оставьте только одну активную раздачу. NODE01 измерит текущие данные примерно за 3 секунды; ничего не запустит и не загрузит самостоятельно.'),
      actions:[TextButton(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
        FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:const Text('Измерить'))]));
    if(agreed!=true||!mounted||!foreground||busy||visit!=transferVisit)return;
    final ticket=model.beginTransfer(selected:selected);
    if(ticket==null)return;
    freshness?.cancel();
    setState(()=>busy=true);
    Object? result;
    try{result=await widget.native.invokeMethod('p2pMeasure',{'label':0});}catch(_){}
    if(!mounted||!foreground||visit!=transferVisit)return;
    setState(()=>busy=false);
    await refresh(transferTicket:ticket,transfer:ViewingTransferEvidence.from(result,DateTime.now()));
  }
  void select(ViewingMode mode){setState(()=>model.select(mode));}
  void follow(ViewingAction action){
    if(busy||!foreground)return;
    if(action==ViewingAction.refresh){refresh();return;}
    if(action==ViewingAction.search){openSearch();return;}
    if(action==ViewingAction.localSample){
      setState(()=>model.beginSample(selected:selected));return;
    }
    if(action==ViewingAction.onlineInstructions){
      setState(()=>model.beginOnline(selected:selected));
      showDialog<void>(context:context,builder:(ctx)=>AlertDialog(
        title:const Text('Проверить онлайн на ТВ'),
        content:const Text('Откройте Lampa на выбранном ТВ, выберите доступный вам материал и дождитесь основного видео или ошибки. Вернитесь сюда и обновите результат. Встроенный MP4/HLS-плеер может сообщить о кадрах; внешний плеер и другие форматы пока не подтверждаются.'),
        actions:[TextButton(onPressed:()=>Navigator.pop(ctx),child:const Text('Понятно'))]));
      return;
    }
    Navigator.pop(context,action);
  }
  Future<void> shareReport()async{
    final report=model.report(selected:selected);
    final agreed=await showDialog<bool>(context:context,builder:(ctx)=>AlertDialog(
      title:const Text('Отчёт о проверке'),
      content:SingleChildScrollView(child:SelectableText(report)),
      actions:[TextButton(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
        FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:const Text('Поделиться'))]));
    if(agreed!=true||!mounted||!foreground)return;
    // This is a fixed, local report; never sends to a service automatically.
    try{await widget.native.invokeMethod('shareViewingReport',{'text':report});}
    catch(_){if(mounted)ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content:Text('Не удалось открыть меню отправки.')));}
  }
  String label(ViewingAction action)=>switch(action){
    ViewingAction.chooseTv=>'Выбрать ТВ',ViewingAction.server=>'Открыть сервер',ViewingAction.profile=>'Проверить телевизор',
    ViewingAction.sources=>'Открыть источники',ViewingAction.search=>(model.next(selected:selected).title=='Все источники на паузе'||model.searchEvidence?.status=='pause_unknown'||model.searchEvidence?.status=='backoff')?'Состояние источников':model.searchEvidence==null?'Проверить поиск':'Новый поиск',ViewingAction.refresh=>'Обновить результат',
    ViewingAction.localSample=>model.sampleActive?'Повторить локальный тест':'Начать локальный тест',
    ViewingAction.onlineInstructions=>model.onlineActive?'Новая онлайн-попытка':'Начать проверку онлайн',
  };
  String n(int value)=>value>=0?'$value':'Нет данных';
  @override
  Widget build(BuildContext context){
    final s=model.fresh?model.snapshot:null;
    final result=model.next(selected:selected);
    final search=model.searchEvidence,transfer=model.transferEvidence;
    return Scaffold(appBar:AppBar(title:const Text('Проверить просмотр')),
      body:SafeArea(child:ListView(padding:const EdgeInsets.fromLTRB(16,12,16,24),children:[
        nodeCard([
          nodeSection(Icons.tv_outlined,'Телевизор'),
          Text(widget.tvName??'Не выбран',style:const TextStyle(fontSize:19,fontWeight:FontWeight.w700)),
          CinemaStatusLine('Телефон',s==null?'Нет данных':s.phoneVersion),
          CinemaStatusLine('Код ТВ',s==null?'Нет данных':n(s.number('tvCode'))),
          if(s!=null&&s.number('tvCode')>0&&s.number('phoneCode')>s.number('tvCode'))nodeNote('Клиент ТВ старее телефона. При необходимости обновите его в разделе ТВ.'),
          TextButton.icon(onPressed:busy?null:()=>follow(ViewingAction.chooseTv),icon:const Icon(Icons.swap_horiz),label:const Text('Сменить телевизор')),
        ]),
        nodeCard([
          nodeLabel('Что проверяем'),
          Wrap(spacing:8,runSpacing:8,children:[
            for(final item in const [(ViewingMode.torrents,'Торренты'),(ViewingMode.online,'Онлайн'),(ViewingMode.sample,'Тестовое видео')])
              ChoiceChip(label:Text(item.$2),selected:model.mode==item.$1,onSelected:busy?null:(_)=>select(item.$1)),
          ]),
          nodeNote('Состояние локально; фильм и внешний поиск не запускаются автоматически.'),
        ]),
        nodeCard([
          CinemaStatusHeader(title:busy?'Проверяем состояние…':result.title,detail:busy?'Читаем локальные службы и последний ответ выбранного ТВ.':result.detail,pending:busy),
          if(model.contextChanged)nodeNote('Сеть, профиль или состояние изменились. Старый результат не применяется.'),
          if(s!=null)...[
            CinemaStatusLine('Сервер',s.flag('serverReady')?'Отвечает':'Не готов'),
            CinemaStatusLine('ТВ',s.flag('tvRecent')?'Есть свежий ответ':'Не подтверждён'),
            CinemaStatusLine('Профиль',s.profile=='confirmed'?'Подтверждён':'Не подтверждён'),
            if(model.mode==ViewingMode.torrents)...[
              CinemaStatusLine('Включённые источники',n(s.number('sourcesEnabled'))),
              CinemaStatusLine('Источники на паузе',n(s.number('sourcesPaused'))),
              if(search!=null&&search.isBatch)...[
                CinemaStatusLine('Результаты проверки','${search.batch.length} из ${search.expected}'),
                for(var i=0;i<search.batch.length;i++)...[
                  CinemaStatusLine('Источник ${i+1}',search.batch[i].sourceSummary),
                  CinemaStatusLine('Время ответа','${search.batch[i].elapsedMs} мс'),
                  if(search.batch[i].pauseAt(DateTime.now())>=0)
                    CinemaStatusLine('Остаток паузы','${search.batch[i].pauseAt(DateTime.now())} с'),
                ],
                if(search.batch.length<search.expected)nodeNote('Остальные источники: нет подтверждённого ответа.'),
                nodeNote('Готовые ссылки разных источников могут совпадать. Поиск не подтверждает передачу и кадр.'),
              ]else...[
              CinemaStatusLine('Строк поиска',search==null?'Не проверено':n(search.count)),
              if(search!=null)...[
                if(search.inlineCount>=0)CinemaStatusLine('Готовых уникальных ссылок',n(search.inlineCount)),
                CinemaStatusLine('Время проверки','${search.elapsedMs} мс'),
                if(search.pauseAt(DateTime.now())>=0)CinemaStatusLine('Остаток паузы','${search.pauseAt(DateTime.now())} с'),
                if(search.count<0)nodeNote(search.sourceSummary),
                nodeNote('Проверен один выбранный источник. Поиск не подтверждает дополнительные ссылки, передачу и кадр.'),
              ],
              ],
              CinemaStatusLine('Передача (TorrServer)',transfer==null?(s.flag('torrentReady')?'Служба отвечает':'Не готова'):transfer.title),
              if(transfer!=null&&transfer.status==3)...[
                CinemaStatusLine('Метаданные',transfer.metadata==2?'Получены':transfer.metadata==1?'Ожидаются':'Не подтверждены'),
                CinemaStatusLine('Активные пиры',n(transfer.peers)),
                CinemaStatusLine('Новые полезные данные','${(transfer.bytes/1048576).toStringAsFixed(2)} МиБ за ${(transfer.elapsed/1000).toStringAsFixed(1)} с'),
                if(transfer.target>0)CinemaStatusLine('Предзагрузка','${(transfer.preloaded/1048576).toStringAsFixed(1)} из ${(transfer.target/1048576).toStringAsFixed(1)} МиБ'),
                if(transfer.target==0&&transfer.stage==2)const CinemaStatusLine('Предзагрузка','Выполняется'),
                nodeNote(transfer.observationNote),
              ],
              if(transfer?.status==2)nodeNote('Оставьте одну активную раздачу и повторите тест. NODE01 ничего не останавливает сам.'),
              if(transfer?.status==1)nodeNote('Откройте разрешённый материал на ТВ и начните проверку вручную.'),
              if(transfer!=null)nodeNote('Проверяется активная раздача на телефоне. Кадр и принадлежность выбранному ТВ не подтверждены.'),
              if(model.canTransfer(selected:selected))TextButton.icon(
                onPressed:busy?null:measureTransfer,icon:const Icon(Icons.speed),label:Text(transfer==null?'Проверить передачу':'Повторить проверку передачи')),
              const CinemaStatusLine('Воспроизведение','Не проверено'),
            ],
            if(model.mode==ViewingMode.online)...[
              CinemaStatusLine('Онлайн API',s.flag('onlineReady')?'Отвечает':'Не готов'),
              CinemaStatusLine('Маршрут плеера',model.observed('format')==2?'HLS':model.observed('format')==1?'MP4':'Нет данных'),
              if(model.observed('format')==2)...[
                CinemaStatusLine('Манифест',model.onlineStage(1)?'Плеер получил':'Нет данных'),
                CinemaStatusLine('Плейлист',model.onlineStage(2)?'Плеер получил':'Нет данных'),
                CinemaStatusLine('Медиасегмент',model.onlineStage(4)?'Плеер получил':'Нет данных'),
              ],
              CinemaStatusLine('Кадр основного ролика',model.onlineState=='player_frames'?'Сигнал плеера':model.onlineState=='decoded'?'Декодирование':model.onlineState=='failed'?'Ошибка':'Нет данных'),
              if(model.onlineState=='player_frames'||model.onlineState=='decoded')nodeNote('Показ на физическом экране не измерен независимо.'),
              if(model.observed('width')>0&&model.observed('height')>0)CinemaStatusLine('Размер кадра плеера','${model.observed('width')}×${model.observed('height')}'),
              if(model.observedElapsedMs>=0)CinemaStatusLine('Время до результата','${model.observedElapsedMs} мс'),
              if(model.onlineActive)nodeNote('После запуска основного видео обновите результат. Старые сеансы не засчитываются.'),
            ],
            if(model.mode==ViewingMode.sample)...[
              CinemaStatusLine('Новый локальный тест',model.sampleState=='presented'?'Кадр подтверждён':model.sampleState=='decoded'?'Декодирование':model.sampleState=='checking'?'Выполняется':model.sampleState=='failed'?'Сбой':'Нет подтверждения',tone:model.sampleState=='presented'?CinemaTone.confirmed:CinemaTone.unknown),
              if(model.observedSampleHeight>0)CinemaStatusLine('Качество теста','${model.observedSampleHeight}p'),
              if(model.observedElapsedMs>=0)CinemaStatusLine('Время до результата','${model.observedElapsedMs} мс'),
              if(model.sampleActive)nodeNote('На выбранном ТВ откройте «NODE01 · Проверка видео», выберите качество и нажмите запуск. Затем обновите результат здесь. Старый тест не засчитывается.'),
            ],
            nodeNote('Снимок: ${DateTime.fromMillisecondsSinceEpoch(s.number('checkedAt')).toLocal().toString().substring(0,16)}'),
          ],
          nodeButton(label(result.action),Icons.arrow_forward,busy?null:()=>follow(result.action)),
          if(model.attemptActive)TextButton.icon(onPressed:busy?null:()=>setState(model.cancelSample),icon:const Icon(Icons.close),label:const Text('Отменить проверку на телефоне')),
          if(result.action!=ViewingAction.refresh)TextButton.icon(onPressed:busy?null:refresh,icon:const Icon(Icons.refresh),label:const Text('Обновить состояние')),
        ],focus:true),
        TextButton.icon(onPressed:busy?null:shareReport,icon:const Icon(Icons.share_outlined),label:const Text('Поделиться отчётом')),
      ])));
  }
}
