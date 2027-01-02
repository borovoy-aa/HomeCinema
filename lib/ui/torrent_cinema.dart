import 'dart:async';
import 'dart:convert';
import 'dart:math';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'stream_quality.dart';
import 'candidate_lease.dart';
import 'tv_fit.dart';
import 'playback_status_poll.dart';
import 'playback_issue.dart';
import 'cinema_embedding.dart';

/// Ordinary, owner-only search. Diagnostics remain independent. No source
/// request on open/typing, no URL or key in UI, no autoplay on search result.
class TorrentCinemaScreen extends StatefulWidget {
  const TorrentCinemaScreen({super.key,required this.native,required this.tvId,required this.tvName,this.onSearchStatus,this.onSearchFailure,this.onSearchDiagnostic,this.onManageSources,this.scopeCurrent,this.onTvStatus,this.embedding});
  final MethodChannel native;
  final VoidCallback? onSearchStatus,onSearchFailure,onTvStatus;
  final void Function(bool failed,bool Function() current)? onSearchDiagnostic;
  final Future<void> Function(bool disabled, bool Function() current)? onManageSources;
  final bool Function()? scopeCurrent;
  final String tvId,tvName;
  final CinemaEmbedding? embedding;
  @override
  State<TorrentCinemaScreen> createState()=>_TorrentCinemaScreenState();
}
class _TorrentCinemaScreenState extends State<TorrentCinemaScreen> with WidgetsBindingObserver {
  late final _ownQuery=TextEditingController();
  TextEditingController get query=>widget.embedding?.query??_ownQuery;
  final _lease=CandidateLease();
  ModalRoute<dynamic>? _choiceDialog;
  int _dialogToken=0;
  static void _removeDialog(ModalRoute<dynamic>? route){
    if(route==null)return;
    WidgetsBinding.instance.addPostFrameCallback((_){
      if(route.isActive)route.navigator?.removeRoute(route);
    });
  }
  void _dismissChoice(){
    ++_dialogToken;confirming=false;
    final route=_choiceDialog;_choiceDialog=null;_removeDialog(route);
  }
  String recoveryNotice='',groupEvidence='';
  bool recovering=false;
  int recoveryEpoch=0;
  int _visibilityEpoch=0;
  Set<int> _recoverableSources={};
  String _dispatchedFallback='';
  bool _selectedBusy=false;
  bool get _hasSelectedFallback=>searchId.isNotEmpty&&searchId!=_dispatchedFallback&&results.isEmpty&&_recoverableSources.isNotEmpty;
  void openSearchDiagnostics(){
    if(!mounted||!visible||!scopeCurrent||busy||recovering||compareBusy||confirming)return;
    final origin=ModalRoute.of(context);
    if(origin?.isCurrent!=true)return;
    final failed=searchStatus=='search_error';
    final callback=widget.onSearchDiagnostic;
    if(callback==null){(failed?(widget.onSearchFailure??widget.onSearchStatus):widget.onSearchStatus)?.call();return;}
    // A diagnostic may pop before its source catalog arrives. Its owner is
    // this specific search and foreground visit, not merely the route.
    final visit=++recoveryEpoch,version=generation,visibility=_visibilityEpoch;
    final target=widget.tvId,entered=query.text;
    bool live()=>mounted&&visible&&scopeCurrent&&origin?.isActive==true&&
      recoveryEpoch==visit&&generation==version&&_visibilityEpoch==visibility&&widget.tvId==target&&query.text==entered;
    callback(failed,live);
  }
  bool get scopeCurrent=>(widget.scopeCurrent?.call()??true)&&(widget.embedding?.current()??true);
  void clearRecovery(){recoveryEpoch++;_recoverableSources={};_selectedBusy=false;recovering=false;recoveryNotice='';groupEvidence='';recoveryCode='';recoveryWaitUntil=0;}
  String recoveryCode='';
  int recoveryWaitUntil=0;
  String? get recoveryLabel=>switch(recoveryCode){
    'no_sources' when widget.onManageSources!=null=>'Добавить источник',
    'sources_disabled' when widget.onManageSources!=null=>'Включить источник',
    'pause_unknown'=>'Обновить состояние',
    'group_failure'=>'Показать причины',
    'local_service_unavailable'=>'Проверить сервер',
    'local_rate_limit'=>'Показать срок ожидания',
    _=>null,
  };
  Future<void> recover()async{
    if(recoveryLabel==null||!visible||busy||compareBusy||confirming||recovering||
       !scopeCurrent||ModalRoute.of(context)?.isCurrent!=true){return;}
    final action=recoveryCode,version=generation,visit=++recoveryEpoch;
    final target=widget.tvId,origin=ModalRoute.of(context);
    bool live()=>mounted&&visible&&scopeCurrent&&origin?.isActive==true&&version==generation&&
      recoveryEpoch==visit&&widget.tvId==target;
    setState((){recovering=true;recoveryNotice='';});
    try{
      if(action=='group_failure'){
        setState(()=>recoveryNotice=groupEvidence);
        return;
      }
      if(action=='local_rate_limit'){
        final group=_waitScope=='groups';
        final deadline=recoveryWaitUntil;
        final left=deadline-_serviceClock.elapsedMilliseconds;
        final prefix=group?'Ограничение группы источников.':'Ограничение локального сервиса.';
        setState(()=>recoveryNotice=deadline<=0?'$prefix Срок не указан. Повторите вручную позже.':
          left<=0?'$prefix Указанное время прошло. Можно вручную повторить поиск.':
          '$prefix Повторите вручную не раньше чем через ${(left+999)~/1000} с.');
        return;
      }
      if(action=='no_sources'||action=='sources_disabled'){
        await widget.onManageSources!(action=='sources_disabled',live);
        if(!live()||origin?.isCurrent!=true)return;
        // The advanced editor is external. HomeCinema refreshes source state
        // on actual return; a pre-return snapshot must not be reported as a save.
        if(action=='sources_disabled'){
          setState(()=>recoveryNotice='Когда источник будет включён, нажмите «Найти». Новый поиск не отправлен.');
          return;
        }
      }
      // Never infer fresh source state from networkReadiness alone: it is a
      // cached projection. checkSources explicitly refreshes local API only.
      final before=await widget.native.invokeMethod<int>('networkRouteStamp');
      if(!live())return;
      final checked=before!=null&&before>0&&await widget.native.invokeMethod<bool>(
        'checkSources',{'onlyIfReturned':false})==true;
      if(!live())return;
      Map<String,dynamic>? read;
      if(checked)read=await widget.native.invokeMapMethod<String,dynamic>('networkReadiness');
      if(!live())return;
      final after=await widget.native.invokeMethod<int>('networkRouteStamp');
      if(!live())return;
      final count=read?['sourcesEnabled'],paused=read?['sourcesPaused'],parser=read?['parser'];
      final ok=checked&&after==before&&parser is Map&&parser['status']=='ready'&&count is int&&count>=0;
      final detail=!ok?'Состояние сервиса на телефоне не подтверждено. Проверьте запуск в разделе «Кино» и повторите проверку.':
        action=='local_service_unavailable'?'Сервис поиска отвечает. Доступность источников ещё не проверена.':
        count==0?'Нет включённых источников.':paused is int&&paused>=0&&paused<=count?
        'На паузе: $paused из $count. ${paused<count?"Когда будете готовы, нажмите «Найти».":"Дождитесь окончания паузы."}':'Источников включено: $count. Состояние пауз не подтверждено.';
      setState(()=>recoveryNotice='$detail Новый поиск не отправлен.');
    }catch(_){
      if(live())setState(()=>recoveryNotice='Не удалось подтвердить состояние. Новый поиск не отправлен.');
    }finally{
      if(mounted&&visit==recoveryEpoch)setState(()=>recovering=false);
    }
  }
  String _waitScope='';
  String moreToken='',searchNote='',searchStatus='';
  bool compareAvailable=false,compareBusy=false;
  Map<String,dynamic> comparison={};
  String client='',searchId='',resultId='',selectedTitle='',note='Введите название доступного вам материала.';
  List<Map<String,dynamic>> results=[],files=[];
  Map<String,dynamic> playback={},tvFit={};
  bool busy=false,visible=true,confirming=false,searchBusy=false,launching=false;
  int generation=0;
  String? commandId;
  late final PlaybackStatusPoll watch;
  final scroll=ScrollController();
  final choicesAnchor=GlobalKey();
  void existingChoices(){
    final context=choicesAnchor.currentContext;
    if(context!=null)unawaited(Scrollable.ensureVisible(context,duration:const Duration(milliseconds:250)));
    else if(scroll.hasClients)unawaited(scroll.animateTo(0,duration:const Duration(milliseconds:250),curve:Curves.easeOut));
  }
  String token(){final random=Random.secure();return List.generate(16,(_)=>random.nextInt(256).toRadixString(16).padLeft(2,'0')).join();}
  @override
  void initState(){
    super.initState();WidgetsBinding.instance.addObserver(this);
    watch=PlaybackStatusPoll(fetch:(id)=>widget.native.invokeMapMethod<String,dynamic>('personalPlaybackStatus',{'id':widget.tvId,'commandId':id}),
      onStatus:(row){if(mounted)setState(()=>playback=row);});
  }
  @override
  void didChangeAppLifecycleState(AppLifecycleState s){
    final next=s==AppLifecycleState.resumed;
    if(visible==next)return;_visibilityEpoch++;visible=next;watch.setVisible(visible);
    if(!visible&&recovering){
      // Ignore an interrupted action, but keep the failed query and its route
      // when the user explicitly opened external source settings.
      recoveryEpoch++;recovering=false;recoveryNotice='';
      if(mounted)setState((){});
    }
    if(!visible&&!launching&&(searchBusy||confirming||client.isNotEmpty&&(searchId.isNotEmpty||compareAvailable||compareBusy))){
      _dismissChoice();generation++;_lease.clear();cancelSearch();client='';
      if(mounted)setState((){_selectedBusy=false;_recoverableSources={};searchBusy=false;busy=false;results=[];files=[];searchId='';resultId='';moreToken='';searchNote='';searchStatus='';compareAvailable=false;compareBusy=false;comparison={};note='Поиск остановлен. При необходимости повторите.';});
    }
  }
  void cancelSearch(){
    if(client.isNotEmpty)unawaited(widget.native.invokeMethod<void>('torrentOwnerCancel',{'tvId':widget.tvId,'clientId':client}).catchError((_){}));
  }
  @override
  void didUpdateWidget(covariant TorrentCinemaScreen oldWidget){
    super.didUpdateWidget(oldWidget);
    if(oldWidget.tvId!=widget.tvId||oldWidget.native!=widget.native){
      clearRecovery();_dismissChoice();
      if(client.isNotEmpty)unawaited(oldWidget.native.invokeMethod<void>('torrentOwnerCancel',{'tvId':oldWidget.tvId,'clientId':client}).catchError((_){}));
      generation++;_lease.clear();_answeredQuery='';_groupReadyAt=0;client='';searchBusy=false;busy=false;confirming=false;launching=false;compareBusy=false;compareAvailable=false;comparison={};searchId='';resultId='';moreToken='';searchNote='';searchStatus='';results=[];files=[];commandId=null;playback={};watch.clearSelection();note='Выбран другой телевизор. Выполните новый поиск.';
    }
  }
  @override
  void dispose(){_lease.clear();generation++;if(!launching)cancelSearch();watch.dispose();scroll.dispose();if(widget.embedding==null){_ownQuery.dispose();}WidgetsBinding.instance.removeObserver(this);super.dispose();}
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
    'source_backoff'=>'Поиск приостановлен Prowlarr после ошибок. Откройте состояние источников, чтобы узнать срок и причину паузы.',
    'source_status_unconfirmed'=>'Не удалось проверить доступность найденных вариантов.',
    'links_unavailable'=>'Не удалось получить ссылки на найденные варианты.',
    'identity_conflict'=>'Идентификаторы раздачи не совпали. Ссылка отклонена.',
    'pause_unknown'=>'Не удалось проверить паузы. Запрос не отправлен. Обновите состояние источников.',
    'local_rate_limit'=>'Локальный Prowlarr ограничил частоту запросов. Повторите позже.',
    'local_service_unavailable'=>'Локальный Prowlarr временно недоступен. Проверьте состояние сервера.',
    'group_failure'=>'Группы источников не ответили. Проверьте состояние Prowlarr.',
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
  // No polling or timer. Read the monotonic deadline only on an explicit action.
  final _serviceClock=Stopwatch()..start();
  int _serviceReadyAt=0,_groupReadyAt=0;
  String _answeredQuery='';
  Future<bool> _waitForService({bool more=false}) async {
    final same=_answeredQuery==query.text.trim();
    final ready=more||!same?_serviceReadyAt:max(_serviceReadyAt,_groupReadyAt);
    final left=ready-_serviceClock.elapsedMilliseconds;
    if(left<=0)return false;
    final gen=generation;
    if(!same&&searchId.isNotEmpty){
      cancelSearch();_dropChoices();client='';_answeredQuery='';_groupReadyAt=0;
    }
    if(searchId.isNotEmpty){
      bool valid=false;
      try{valid=await widget.native.invokeMethod<bool>('torrentOwnerLeaseCurrent',{
        'tvId':widget.tvId,'clientId':client,'searchId':searchId,'query':_answeredQuery})==true;}catch(_){}
      if(!mounted||gen!=generation)return true;
      if(!valid){setState((){_dropChoices();note='Срок действия вариантов истёк или подключение изменилось. Повторите поиск после паузы.';});return true;}
    }
    setState(()=>note='Локальный Prowlarr попросил подождать. Повторите вручную не раньше чем через ${(left+999)~/1000} с.');
    return true;
  }
  bool _actionCurrent(){
    if(!scopeCurrent)return false;
    if(_lease.current(searchId))return true;
    cancelSearch();generation++;client='';setState((){_dropChoices();closeComparison();note='Срок выбора истёк. Нажмите «Найти», чтобы повторить поиск.';});return false;
  }
  void _dropChoices(){clearRecovery();_lease.clear();results=[];files=[];searchId='';resultId='';selectedTitle='';moreToken='';searchNote='';searchStatus='';}
  Future<void> search()async{
    if(!visible||busy||recovering||compareBusy||confirming||!scopeCurrent||query.text.trim().isEmpty)return;
    final entered=query.text.trim(),before=generation,embedding=widget.embedding;
    if(embedding!=null){
      if(embedding.gate!=null)return;
      setState((){busy=true;searchBusy=true;});
      bool admitted=false;
      try{
        if(!await _waitForService()&&mounted&&before==generation&&visible&&scopeCurrent&&query.text.trim()==entered){
          admitted=await embedding.authorize();
        }
      }catch(_){}
      if(!mounted||before!=generation)return;
      setState((){busy=false;searchBusy=false;});
      if(!admitted||!visible||!scopeCurrent||query.text.trim()!=entered)return;
    }else if(await _waitForService()||!mounted||before!=generation||busy||!visible||query.text.trim()!=entered){return;}
    final keep=entered==_answeredQuery&&client.isNotEmpty&&searchId.isNotEmpty;
    if(!keep){cancelSearch();client=token();}
    final gen=++generation;
    setState((){busy=true;searchBusy=true;if(!keep)_dropChoices();moreToken='';compareAvailable=false;compareBusy=false;comparison={};note='Ищем в подключённых источниках…';});
    try{
      final found=await call('torrentOwnerSearch',{'clientId':client,'query':query.text.trim()});
      if(!mounted||generation!=gen||!visible||!scopeCurrent)return;
      setState((){
        _answeredQuery=entered;
        if(!keep||found['retainedSearchId']!=searchId)_dropChoices();
        applySearchResult(found);compareAvailable=found['compareAvailable']==true;
      });
    }catch(_){if(mounted&&generation==gen)setState((){_dropChoices();searchStatus='search_error';note='Не удалось подтвердить результаты. Повторите поиск.';});}
    finally{if(mounted&&generation==gen)setState((){busy=false;searchBusy=false;});}
  }
  void applySearchResult(Map<String,dynamic> found){
    searchStatus=found['status']?.toString()??'';
    recoveryNotice='';
    recoveryCode=searchStatus=='partial'&&found['groupsPartial']==true?'group_failure':searchStatus;
    _waitScope=found['retryScope']=='groups'?'groups':'service';
    final groups=found['groups'],answered=found['responded'];
    final confirmedGroups=groups is int&&groups>0&&answered is int&&answered>=0&&answered<=groups;
    final groupParts=<String>[if(confirmedGroups)'Ответили групп: $answered из $groups.'];
    final states=found['groupStates'];
    const reasons={'timeout':'истекло время ожидания','auth':'отказ в доступе','malformed':'неожиданный ответ',
      'rate_limit':'ограничена частота запросов','unavailable':'сервис недоступен','error':'нет успешного ответа','busy':'ответ не подтверждён'};
    if(states is List&&confirmedGroups&&states.length==groups){
      for(final entry in reasons.entries){
        final n=states.where((s)=>s==entry.key).length;
        if(n>0)groupParts.add('${entry.value}: $n.');
      }
    }
    // GroupFailure v40 supplies the bounded application-generated label even
    // when it does not supply structured group counters.
    if(groupParts.isEmpty&&found['detail'] is String){
      final label=found['detail'] as String;
      if(label.startsWith('Локальный API Prowlarr: ')&&label.length<=512)groupParts.add(label);
    }
    groupEvidence='${groupParts.join(' ')} Причина для конкретного источника не установлена.'.trim();
    if(found['retainedSearchId']!=searchId){searchId=found['searchId'] as String? ?? '';results=rows(found['items']);}
    _lease.observe(searchId,found['leaseRemainingMs']);
    final offered=found['recoverableSourceIds'];
    _recoverableSources=searchId.isNotEmpty&&searchId!=_dispatchedFallback&&results.isEmpty&&offered is List?
      offered.whereType<int>().where((id)=>id>0).take(128).toSet():<int>{};
    moreToken=found['moreToken'] is String?found['moreToken'] as String:'';
    final resolver=found['resolverStatus'],resolverWait=found['resolverRetrySeconds'];
    final limited=resolver=='local_rate_limit'||resolver=='local_service_unavailable';
    final groupWait=found['groupRetrySeconds']??(found['groupsPartial']==true||found['retryScope']=='groups'?found['retryAfterSeconds']:null);
    if(groupWait is int&&groupWait>0&&groupWait<=604800)_groupReadyAt=_serviceClock.elapsedMilliseconds+groupWait*1000;
    final wait=limited?resolverWait:found['retryScope']=='groups'?null:const {'local_rate_limit','local_service_unavailable'}.contains(searchStatus)?found['retryAfterSeconds']:null;
    for(final w in [wait,found['serviceRetrySeconds']]){if(w is int&&w>0&&w<=604800)_serviceReadyAt=max(_serviceReadyAt,_serviceClock.elapsedMilliseconds+w*1000);}
    final reportedWait=_waitScope=='groups'?groupWait:wait??found['serviceRetrySeconds'];
    recoveryWaitUntil=reportedWait is int&&reportedWait>0&&reportedWait<=604800?
      _serviceClock.elapsedMilliseconds+reportedWait*1000:0;
    final input=found['input'];
    if(input is num){
      final parts=<String>['Получено ${input.toInt()}. ${results.isEmpty?'Открыть пока нечего':'Доступно для выбора: ${results.length}'}'];
      void count(String field,String label){final value=found[field];if(value is num&&value>0)parts.add('$label: ${value.toInt()}');}
      if(found['retainedSearchId'] is String)parts.insert(0,'Предыдущие результаты. Обновить выдачу не удалось.');
      final why=switch(found['failureReason']){
        'transport'=>'ответ локального сервиса не получен полностью',
        'auth'=>'Prowlarr отказал в доступе', 'not_found'=>'ссылка больше не доступна',
        'service'=>'локальный сервис не ответил успешно', 'malformed'=>'неожиданный формат ответа',
        'timeout'=>'истекло время ожидания', 'paused'=>'источник временно приостановлен', _=>'нет подтверждённого ответа'};
      if(searchStatus=='identity_conflict')parts.add(status(searchStatus));
      if(found['failureStage']=='status_check')parts.add('Источник вернул варианты. Не удалось проверить их доступность: $why');
      if(found['failureStage']=='link')parts.add('Не все ссылки получены: $why');
      count('deferred','Отложены до проверки состояния');
      count('rejectedScope','Не относятся к запрошенным источникам');count('invalid','Неверный формат');count('duplicates','Дубли');count('conversionFailed','Ссылки не получены');
      count('identityConflicts','Из них с несовпадающим идентификатором раздачи');
      count('skipped','Не проверены');count('finalRejected','Не поддерживаются');count('finalDuplicates','Дубли конечного списка');count('truncated','За пределом списка');
      if(found['groupsPartial']==true || (found['groupsPartial']==null&&found['status']=='partial')){
        final groups=found['groups'],answered=found['responded'];
        parts.insert(0,groups is int&&answered is int?'Не проверено групп: ${groups-answered} из $groups':'Часть групп не ответила');
        if(found['groupDetail'] is String && (found['groupDetail'] as String).isNotEmpty)parts.add(found['groupDetail'] as String);
      }
      if(limited){
        final why=resolver=='local_rate_limit'?'Prowlarr ограничил получение ссылок (429).':'Prowlarr временно не может выдать ссылки (503).';
        final when=wait is int&&wait>0?'Повторите вручную не раньше чем через $wait с.':'Срок не указан. Повторите вручную позже.';
        parts.insert(0,'$why $when');
      }
      if(found['serviceStatus']=='local_rate_limit'||found['serviceStatus']=='local_service_unavailable'){
        final seconds=found['serviceRetrySeconds'];
        parts.add('Не удалось получить состояние индексаторов. ${status(found['serviceStatus'])} ${seconds is int&&seconds>0?'Повторите вручную через $seconds с.':'Срок повтора не указан.'}');
      }
      if(found['pauseKnown']==false)parts.add('Статус пауз не подтверждён: обновите состояние');
      count('pausedSources','Источников на паузе');
      if((found['skipped'] is num&&(found['skipped'] as num)>0)&&moreToken.isEmpty&&!limited)parts.add('Продолжение недоступно; выполните новый поиск');
      note=searchStatus=='source_backoff'?'${status(searchStatus)}\n${parts.join(' · ')}':parts.join(' · ');
    }else{
      note=found['status']=='ready'?'Результатов: ${results.length}':found['status']=='partial'?
          'Часть источников не ответила. Результатов: ${results.length}':status(found['status']);
      if(recoveryCode=='group_failure')note='Источники не ответили. Посмотрите, что удалось установить.';
      if(recoveryCode=='local_service_unavailable')note='Сервис поиска на телефоне недоступен.';
      if(recoveryCode=='local_rate_limit')note='Сервис попросил подождать. Новый поиск не запускается автоматически.';
      final returned=found['returned'];if(returned is num&&returned>results.length)note+=' · Не все записи поддерживаются.';
    }
    if(input is! num&&found['retainedSearchId'] is String)note='Предыдущие результаты. $note';
    searchNote=note;
  }
  void closeComparison(){
    if(compareAvailable&&client.isNotEmpty)unawaited(widget.native.invokeMethod<void>('torrentOwnerCompareCancel',{'tvId':widget.tvId,'clientId':client}).catchError((_){}));
    compareAvailable=false;comparison={};
  }
  Future<void> compareWithTv()async{
    if(!visible||busy||confirming||!compareAvailable||compareBusy)return;
    final gen=generation,arm=comparison.isEmpty;
    setState(()=>compareBusy=true);
    try{
      final found=await call('torrentOwnerCompare',{'arm':arm});
      if(!mounted||!visible||generation!=gen)return;
      setState(()=>comparison=found);
    }catch(_){
      if(mounted&&visible&&generation==gen)setState(()=>comparison={'status':'unknown'});
    }finally{
      if(mounted&&generation==gen)setState(()=>compareBusy=false);
    }
  }
  String comparisonStage(Object? stage)=>switch(stage){
    'readiness'=>'Готовность поиска',
    'sources'=>'Состояние источников',
    'response'=>'Ответ групп источников',
    'records'=>'Полученные записи',
    'projection'=>'Подготовка ссылок',
    'none'=>'На проверенных этапах отличий нет',
    'request'=>'Параметры запросов отличаются',
    _=>'Не удалось определить',
  };
  Widget comparisonSample(String title,Object? value){
    final row=value is Map?value:const {};
    String count(String key)=>row[key] is num?'${row[key]}':'неизвестно';
    final outcome=switch(row['outcome']){
      'answered'=>'Ответ получен','partial'=>'Частичный ответ',
      'unknown'=> 'Не подтверждён',
      null=>'Не подтверждён',_=>status(row['outcome']),
    };
    return Padding(padding:const EdgeInsets.symmetric(vertical:6),child:Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
      Text(title,style:Theme.of(context).textTheme.titleSmall),
      Text('$outcome · Возраст на момент проверки: ${count('ageSeconds')} с'),
      Text('Источников включено: ${count('enabledSources')} · Групп ответило: ${count('responded')} из ${count('groups')}'),
      Text('Записей получено: ${count('input')} · Ссылок подготовлено: ${count('returned')}'),
      if(row['selectable'] is num)Text('Доступно для выбора на телефоне: ${count('selectable')}'),
    ]));
  }
  Widget comparisonCard(){
    final state=comparison['status'];
    final waiting=state=='waiting'||state=='pending';
    if(comparison.isEmpty)return OutlinedButton.icon(onPressed:busy||confirming||compareBusy?null:compareWithTv,icon:const Icon(Icons.compare_arrows),label:const Text('Сравнить с ТВ'));
    return Card(child:Padding(padding:const EdgeInsets.all(12),child:Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
      Text('Сравнение с ТВ',style:Theme.of(context).textTheme.titleMedium),
      const Text('Сравнивается первый запрос поиска телефона и отдельный запрос выбранного ТВ. Продолжение поиска не учитывается.'),
      if(state=='waiting')const Text('Теперь выполните на ТВ поиск того же названия доступного вам материала. Затем нажмите «Посмотреть результат». Запрос с другим названием не сопоставится.'),
      if(state=='pending')const Text('Запрос ТВ принят шлюзом. Ответ ещё не получен.'),
      if(state=='stale')const Text('Срок сравнения истёк или подключение изменилось. Выполните новый поиск на телефоне.'),
      if(state=='unknown')const Text('Сравнение не подтверждено. Выполните новый поиск на телефоне.'),
      if(comparison['phone'] is Map)comparisonSample('Запрос телефона',comparison['phone']),
      if(comparison['tvGateway'] is Map)comparisonSample('Запрос ТВ: шлюз NODE01',comparison['tvGateway']),
      if(state=='complete'||state=='different_request')...[
        Text(state=='different_request'?'Запросы с разными параметрами сравнивать нельзя.':'Первое расхождение: ${comparisonStage(comparison['firstDifference'])}'),
        const Text('Список на экране ТВ: неизвестно. Шлюз не подтверждает, что ТВ отобразил результаты.'),
      ],
      if(waiting||state=='complete'||state=='different_request')OutlinedButton.icon(onPressed:busy||confirming||compareBusy?null:compareWithTv,
        icon:const Icon(Icons.refresh),label:Text(waiting?'Посмотреть результат':'Обновить сведения')),
    ])));
  }
  Future<void> checkMore()async{
    if(!visible||busy||compareBusy||confirming||moreToken.isEmpty||searchId.isEmpty||resultId.isNotEmpty)return;
    final intent=generation;if(await _waitForService(more:true)||!mounted||intent!=generation||busy||!visible)return;
    final gen=generation,token=moreToken;setState((){busy=true;searchBusy=true;moreToken='';note='Проверяем оставшиеся ссылки…';});
    try{
      final found=await call('torrentOwnerMore',{'searchId':searchId,'moreToken':token});
      if(!mounted||!visible||gen!=generation)return;
      setState((){
        if(found['status']=='parser_auth'){_dropChoices();closeComparison();searchStatus='parser_auth';note=status(searchStatus);}
        else if(found['items'] is List){applySearchResult(found);}
        else {note='$searchNote · Продолжение недоступно. ${status(found['status'])}';}
      });
    }catch(_){if(mounted&&gen==generation)setState(()=>note='$searchNote · Продолжение недоступно; выполните новый поиск.');}
    finally{if(mounted&&generation==gen)setState((){busy=false;searchBusy=false;});}
  }
  // This is a new, explicit request, not a continuation or automatic retry.
  // Prowlarr owns the lease and the opaque saved-source fingerprint.
  Future<void> searchAnotherSource()async{
    if(!_hasSelectedFallback||busy||recovering||confirming||compareBusy||!visible||!scopeCurrent||
      ModalRoute.of(context)?.isCurrent!=true||!_actionCurrent()){return;}
    final origin=ModalRoute.of(context);
    final gen=generation,visit=_visibilityEpoch,scope=searchId,owner=client,entered=query.text.trim();
    final tv=widget.tvId,allowed=Set<int>.of(_recoverableSources);
    bool live()=>mounted&&visible&&scopeCurrent&&origin?.isActive==true&&generation==gen&&
      _visibilityEpoch==visit&&widget.tvId==tv&&searchId==scope&&client==owner&&query.text.trim()==entered;
    void unavailable(String text){if(live())setState(()=>recoveryNotice=text);}
    bool lease()=>live()&&_lease.current(scope);
    setState((){busy=true;_selectedBusy=true;recoveryNotice='Проверяем доступные варианты…';});
    try{
      if(await _waitForService(more:true)||!lease()){unavailable('');return;}
      final stamp=await widget.native.invokeMethod<int>('networkRouteStamp');
      if(!lease())return;
      if(stamp==null||stamp<=0){unavailable('Сеть не подтверждена. Выполните новый поиск.');return;}
      Future<bool> routeCurrent()async=>lease()&&await widget.native.invokeMethod<int>('networkRouteStamp')==stamp&&lease();
      final current=await _callLeaseCurrent(scope,owner,entered,tv);
      if(!lease())return;
      if(!current){unavailable('Этот поиск устарел. Нажмите «Найти» для нового запроса.');return;}
      final raw=await widget.native.invokeMethod<String>('sourceCatalog');
      if(!lease())return;
      if(!await routeCurrent()){unavailable('Сеть изменилась. Выполните новый поиск.');return;}
      final decoded=jsonDecode(raw??'[]');
      final catalog=decoded is List?decoded.whereType<Map>().toList():<Map>[];
      final counts=<int,int>{};
      for(final row in catalog){
        final id=row['savedSourceId'];
        if(id is int&&allowed.contains(id))counts[id]=(counts[id]??0)+1;
      }
      final candidates=<Map>[
        for(final row in catalog)if(row['savedSourceId'] is int&&counts[row['savedSourceId']]==1&&
          row['installed']==true&&row['enabled']==true&&row['name'] is String&&
          (row['name'] as String).trim().isNotEmpty&&row['savedSourceFingerprint'] is String&&
          (row['savedSourceFingerprint'] as String).isNotEmpty)row,
      ];
      if(candidates.isEmpty){
        unavailable('Нет подтверждённых других источников для этого запроса. Настройки не изменены.');
        return;
      }
      if(!mounted||!lease()||origin?.isCurrent!=true)return;
      final token=++_dialogToken;
      var decided=false;
      final selected=await showDialog<Map>(context:context,builder:(ctx){
        final route=ModalRoute.of(ctx);
        if(!lease()||token!=_dialogToken){_removeDialog(route);}
        else {_choiceDialog=route;}
        void choose(Map? row){
          if(decided)return;decided=true;Navigator.pop(ctx,row);
        }
        return AlertDialog(
          title:const Text('Выберите другой источник'),
          content:SizedBox(width:400,height:340,child:ListView.builder(
            itemCount:candidates.length+1,
            itemBuilder:(ctx,index)=>index==0?Text('Один поисковый запрос «$entered» будет отправлен только выбранному источнику, к которому у вас разрешён доступ. Настройки не меняются. Ничего не скачивается автоматически.'):
              Padding(padding:const EdgeInsets.only(top:10),child:OutlinedButton(
                key:ValueKey('selected-source-${candidates[index-1]['savedSourceId']}'),
                onPressed:()=>choose(candidates[index-1]),
                child:Text('Искать: ${candidates[index-1]['name']}'))),
          )),
          actions:[TextButton(onPressed:()=>choose(null),child:const Text('Отмена'))],
        );
      });
      if(!mounted||token!=_dialogToken)return;
      _choiceDialog=null;
      if(!lease())return;
      if(selected==null){unavailable('');return;}
      if(origin?.isCurrent!=true)return;
      if(!await routeCurrent()){unavailable('Сеть изменилась. Выполните новый поиск.');return;}
      if(origin?.isCurrent!=true||!lease())return;
      // The offer authorizes at most one explicit attempt (even on refusal).
      final id=selected['savedSourceId'] as int;
      setState((){_dispatchedFallback=scope;_recoverableSources={};searchBusy=true;recoveryNotice='Ищем в выбранном источнике…';});
      final found=await call('torrentOwnerSearchSelected',{'searchId':scope,'query':entered,'savedSourceId':id,
        'savedSourceFingerprint':selected['savedSourceFingerprint'],'confirmed':true});
      if(!live())return;
      if(!await routeCurrent()){
        if(live())setState(()=>selectedRefusal({'status':'stale'}));
        return;
      }
      if(!live())return;
      setState((){
        final statusCode=found['status'];
        final projection=found['selectedSourceId']==id&&found['searchId']==scope&&found['items'] is List&&
          found['leaseRemainingMs'] is int&&(found['leaseRemainingMs'] as int)>0&&(found['leaseRemainingMs'] as int)<=120000&&
          found['input'] is int&&(found['input'] as int)>=0&&
          const ['ready','empty','partial','identity_conflict','links_unavailable','source_status_unconfirmed','local_rate_limit','local_service_unavailable'].contains(statusCode);
        if(projection){
          closeComparison();applySearchResult(found);
          recoveryNotice='';
          note='Выбранный источник «${selected['name']}». $note';
          searchNote=note;
        }else {selectedRefusal(found);}
      });
    }catch(_){
      if(live()){setState((){
        if(_dispatchedFallback==scope){selectedRefusal({'status':'search_error'});}
        else {recoveryNotice='Не удалось подтвердить другой источник. Настройки не изменены.';}
      });}
    }finally{
      if(mounted&&generation==gen)setState((){busy=false;_selectedBusy=false;searchBusy=false;});
    }
  }
  Future<bool> _callLeaseCurrent(String id,String owner,String entered,String tv)async=>
    await widget.native.invokeMethod<bool>('torrentOwnerLeaseCurrent',{'tvId':tv,'clientId':owner,'searchId':id,'query':entered})==true;
  void selectedRefusal(Map<String,dynamic> found){
    // Refusal has no projection. Never turn it into zero returned results.
    final raw=found['status'];
    final code=const ['tv_unready','stale','source_backoff','pause_unknown','local_rate_limit','local_service_unavailable',
      'group_failure','parser_auth','busy','timeout','search_error'].contains(raw)?raw as String:'stale';
    applySearchResult({'status':code,'retainedSearchId':searchId,'searchId':searchId,
      'retryAfterSeconds':found['retryAfterSeconds'],'retryScope':found['retryScope']});
    final seconds=found['retryAfterSeconds'];
    final wait=seconds is int&&seconds>0&&seconds<=604800?' Не ранее чем через $seconds с.':'';
    note='${status(code)}$wait Новый поиск не запускается автоматически.';
    searchNote=note;
    recoveryNotice='';
  }
  Future<bool> ask(String title,String message,String button)async{
    if(!visible||confirming)return false;
    final token=++_dialogToken;
    setState(()=>confirming=true);
    final ok=await showDialog<bool>(context:context,builder:(ctx){
      final route=ModalRoute.of(ctx);
      if(!mounted||token!=_dialogToken||!visible)_removeDialog(route);
      else _choiceDialog=route;
      return AlertDialog(title:Text(title),content:Text(message),actions:[
        TextButton(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
        FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:Text(button))
      ]);
    });
    if(!mounted||token!=_dialogToken)return false;
    _choiceDialog=null;setState(()=>confirming=false);return ok==true&&visible;
  }
  Future<void> metadata(Map<String,dynamic> row)async{
    if(!visible||busy||confirming||compareBusy||searchId.isEmpty||!_actionCurrent())return;
    final intent=generation;
    if(!await ask('Получить список файлов?','${row["title"]}\nПодключимся к выбранной доступной вам раздаче, чтобы получить метаданные. Просмотр на ТВ пока не начнётся.','Получить файлы')||intent!=generation||searchId.isEmpty||!_actionCurrent())return;
    if(!mounted)return;setState((){closeComparison();resultId=row['id'] as String;selectedTitle='${row["title"]}';files=[];});
    await loadMetadata(true);
  }
  Future<void> loadMetadata(bool start)async{
    if(!visible||busy||resultId.isEmpty||!_actionCurrent())return;
    final gen=generation;setState((){busy=true;searchBusy=true;tvFit={};note='Запрашиваем метаданные…';});
    try{
      final meta=await call('torrentOwnerMetadata',{'searchId':searchId,'resultId':resultId,'confirmed':start});
      if(!mounted||generation!=gen||!visible)return;
      setState((){files=rows(meta['files']);tvFit=meta['tvFit'] is Map?Map<String,dynamic>.from(meta['tvFit'] as Map):{};note=meta['status']=='files_ready'?(meta['truncated']==true?'Показаны первые ${files.length} из ${meta["eligibleFiles"]} видеофайлов. Выберите файл из списка.':'Выберите видеофайл'):status(meta['status']);
        if(meta['peers'] is num)note+=' · Пиров: ${meta["peers"]}';if(meta['usefulBytes'] is num)note+=' · Данные: ${size(meta["usefulBytes"])}';});
    }catch(_){if(mounted&&generation==gen)setState(()=>note='Метаданные недоступны.');}
    finally{if(mounted&&generation==gen)setState((){busy=false;searchBusy=false;});}
  }
  Future<void> play(Map<String,dynamic> file)async{
    if(!visible||busy||confirming||!_actionCurrent())return;
    final gen=generation;Map<String,dynamic>? prepared;setState((){busy=true;searchBusy=true;});
    try{prepared=await call('torrentOwnerPrepare',{'searchId':searchId,'resultId':resultId,'index':file['index']});}
    catch(_){if(mounted&&generation==gen)setState(()=>note='Файл недоступен.');}
    finally{if(mounted&&generation==gen)setState((){busy=false;searchBusy=false;});}
    if(!mounted||!visible||generation!=gen||prepared==null)return;
    final offer=prepared;
    if(offer['status']!='ready'||offer['commandId'] is! String||offer['resultId'] is! String){setState(()=>note=status(offer['status']));return;}
    final active=offer['active'] is Map?offer['active'] as Map:const {};
    final replacing=['loading','playing','paused'].contains(active['status']);
    final replace=replacing?active['sessionId']:'';
    if(replace is! String){setState(()=>note='Текущий просмотр неизвестен. Проверьте состояние ТВ.');return;}
    if(!await ask(replacing?'Заменить просмотр на ${widget.tvName}?':'Смотреть на ${widget.tvName}?',
      '${offer["title"]} · ${size(offer["bytes"])}\nИсходное качество файла. Фактический кадр подтвердит плеер ТВ.${replacing?" Текущий просмотр будет заменён только после подтверждения.":""}',replacing?'Заменить':'Смотреть'))return;
    if(!mounted||generation!=gen||!visible||!_actionCurrent())return;
    final id=offer['commandId'] as String;commandId=id;watch.select(id);
    setState((){busy=true;searchBusy=false;launching=true;});
    try{
      final ack=await widget.native.invokeMapMethod<String,dynamic>('personalPlaybackOffer',{'id':widget.tvId,'commandId':id,'resultId':offer['resultId'],'replace':replace,'confirmed':true});
      if(mounted&&commandId==id)watch.offer(id,ack??{'status':'unknown'});
    }catch(_){if(mounted&&commandId==id){watch.offer(id,{'status':'unknown'});unawaited(watch.refresh());}}
    finally{if(mounted&&commandId==id)setState((){busy=false;launching=false;});}
  }
  void queryChanged(String v){recoveryEpoch++;if(_answeredQuery.isNotEmpty&&v.trim()!=_answeredQuery){cancelSearch();generation++;setState((){_dropChoices();closeComparison();client='';_answeredQuery='';_groupReadyAt=0;note='Нажмите «Найти» для нового названия.';});}else if(compareAvailable)setState(closeComparison);}
  @override
  Widget build(BuildContext context){
    final issue=PlaybackIssue.from(playback);
    final embedding=widget.embedding;
    final gate=embedding?.gate;
    final diagnostic=resultId.isEmpty&&recoveryLabel==null&&(widget.onSearchStatus!=null||widget.onSearchDiagnostic!=null)&&
      const ['source_backoff','search_error','route_pending','no_sources','sources_disabled','timeout','parser_unready','parser_malformed','parser_auth'].contains(searchStatus);
    final blocked=gate!=null&&results.isEmpty&&!busy&&recoveryLabel==null&&!diagnostic;
    final primaryRecovery=embedding!=null&&resultId.isEmpty&&results.isEmpty&&!blocked&&(recoveryLabel!=null||diagnostic);
    final body=ListView(controller:scroll,padding:const EdgeInsets.all(16),children:[
    if(embedding!=null)...[
      cinemaTitle(),const SizedBox(height:10),
      cinemaQueryField(query,embedding.focus,enabled:!busy&&!recovering&&!confirming&&!compareBusy,onChanged:queryChanged,onSubmitted:(_)=>search()),
      const SizedBox(height:8),...embedding.modes,const SizedBox(height:10),
      if(gate!=null&&blocked)...gate.body()
      else if(gate!=null&&!primaryRecovery)...[Text(gate.title),TextButton(onPressed:gate.action,child:Text(gate.label))]
      else if(!primaryRecovery)cinemaPrimary('Найти',Icons.search,busy||recovering||confirming||compareBusy?null:search),
    ]else...[
    Text('Выбранный ТВ: ${widget.tvName}',style:Theme.of(context).textTheme.titleMedium),
    TextField(controller:query,maxLength:120,enabled:!busy&&!recovering&&!confirming&&!compareBusy,onChanged:queryChanged,textInputAction:TextInputAction.search,onSubmitted:(_)=>search(),decoration:const InputDecoration(labelText:'Название',helperText:'Только доступные вам материалы')),
    FilledButton.icon(onPressed:busy||recovering||confirming||compareBusy?null:search,icon:const Icon(Icons.search),label:const Text('Найти')),
    ],
    if((busy&&!_selectedBusy)||compareBusy)const LinearProgressIndicator(),
    const SizedBox(height:8),if(!blocked)Semantics(liveRegion:true,child:Text(note)),
    if(resultId.isEmpty&&widget.onTvStatus!=null&&const ['tv_upgrade','tv_unready'].contains(searchStatus))
      OutlinedButton.icon(onPressed:busy||compareBusy||confirming?null:widget.onTvStatus,
        icon:const Icon(Icons.system_update_alt),label:const Text('Открыть карточку телевизора')),
    if(resultId.isEmpty&&recoveryLabel!=null)...[
      if(primaryRecovery)cinemaPrimary(recoveryLabel!,Icons.info_outline,busy||compareBusy||confirming||recovering?null:recover)
      else OutlinedButton.icon(onPressed:busy||compareBusy||confirming||recovering?null:recover,
        icon:const Icon(Icons.info_outline),label:Text(recoveryLabel!)),
      if(recovering)Semantics(liveRegion:true,child:const Text('Подождите…')),
      if(recoveryNotice.isNotEmpty)Semantics(liveRegion:true,child:Text(recoveryNotice)),
    ],
    if(diagnostic)
      if(primaryRecovery)cinemaPrimary('Состояние источников',Icons.info_outline,busy||compareBusy||confirming?null:openSearchDiagnostics)
      else OutlinedButton.icon(onPressed:busy||compareBusy||confirming?null:openSearchDiagnostics,
        icon:const Icon(Icons.info_outline),label:const Text('Состояние источников')),
    if(embedding!=null&&primaryRecovery&&embedding.onAlternative!=null)
      TextButton(onPressed:busy||recovering?null:embedding.onAlternative,child:const Text('Перейти к онлайн')),
    if(primaryRecovery&&gate==null&&!const ['local_rate_limit','source_backoff'].contains(searchStatus))
      TextButton(onPressed:busy||recovering||confirming||compareBusy?null:search,child:const Text('Повторить поиск')),
    if(resultId.isEmpty&&_hasSelectedFallback)...[
      OutlinedButton.icon(onPressed:busy||recovering||confirming||compareBusy?null:searchAnotherSource,
        icon:const Icon(Icons.search),label:const Text('Искать в другом источнике')),
      if(recoveryLabel==null&&recoveryNotice.isNotEmpty)Semantics(liveRegion:true,child:Text(recoveryNotice)),
    ],
    if(_selectedBusy&&!_hasSelectedFallback)const Text('Ждём ответ выбранного источника…'),
    if(resultId.isEmpty&&moreToken.isNotEmpty)OutlinedButton.icon(onPressed:busy||compareBusy||confirming?null:checkMore,icon:const Icon(Icons.refresh),label:const Text('Проверить ещё')),
    if(resultId.isEmpty&&compareAvailable)comparisonCard(),
    if(resultId.isEmpty&&results.isNotEmpty)...[
      Divider(key:choicesAnchor),Text('Результаты',style:Theme.of(context).textTheme.titleMedium),
      for(final row in results)ListTile(contentPadding:EdgeInsets.zero,title:Text('${row["title"]}',maxLines:2,overflow:TextOverflow.ellipsis),
        subtitle:Text('${row["source"]}${row["bytes"] is num?" · "+size(row["bytes"]):""}${row["seeders"] is num?" · Сиды: ${row["seeders"]}":""}'),
        trailing:const Icon(Icons.chevron_right),selected:row['id']==resultId,onTap:busy||compareBusy||confirming?null:()=>metadata(row)),
    ],
    if(resultId.isNotEmpty)...[
      Divider(key:choicesAnchor),Text('Файлы выбранной раздачи',style:Theme.of(context).textTheme.titleMedium),
      Text(selectedTitle,maxLines:2,overflow:TextOverflow.ellipsis),
      TextButton.icon(onPressed:busy||confirming?null:()=>setState((){resultId='';selectedTitle='';files=[];note=searchNote.isEmpty?'Результатов: ${results.length}':searchNote;}),icon:const Icon(Icons.arrow_back),label:const Text('К результатам')),
      OutlinedButton.icon(onPressed:busy||confirming?null:()=>loadMetadata(false),icon:const Icon(Icons.refresh),label:const Text('Обновить список файлов')),
      if(files.isNotEmpty)Padding(padding:const EdgeInsets.symmetric(vertical:8),child:TvFit(report:tvFit,relay:true,compact:true)),
      for(final file in files)ListTile(contentPadding:EdgeInsets.zero,title:Text('${file["title"]}',maxLines:2,overflow:TextOverflow.ellipsis),
        subtitle:Text(size(file['bytes'])),trailing:const Icon(Icons.play_arrow),onTap:busy||confirming?null:()=>play(file)),
    ],
    if(commandId!=null)...[
      const Divider(),Text('Просмотр на ${widget.tvName}',style:Theme.of(context).textTheme.titleMedium),
      if(issue!=null)PlaybackIssueCard(issue:issue,onRefresh:watch.refresh,onChoose:!busy&&!confirming&&searchId.isNotEmpty&&(files.isNotEmpty||resultId.isEmpty&&results.isNotEmpty)?existingChoices:null)
      else Text(playbackStatusText(playback,status(playback['status']))),if(playback['actualHeight'] is num)Text('Подтверждено: ${playback["actualHeight"]}p'),
      if(playback['streamQuality'] is Map)StreamQuality(report:playback['streamQuality'] as Map),
      if(playback['playbackTiming'] is Map)PlaybackTimingCard(timing:playback['playbackTiming'] as Map),
      if(issue==null)OutlinedButton.icon(onPressed:watch.refresh,icon:const Icon(Icons.refresh),label:const Text('Обновить состояние просмотра')),
      const Text('Пауза и перемотка доступны в управлении текущим просмотром в разделе «Кино».'),
    ],
    if(embedding!=null)...embedding.footer,
  ]);
  return embedding!=null?body:Scaffold(appBar:AppBar(title:const Text('Торренты')),body:body);}
}
