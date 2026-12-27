import 'dart:math';

// A read-only local diagnostic. Never treat readiness or an older sample as
// proof of a new viewing attempt. The phone owns the local comparison scope;
// neither device addresses nor authorization tokens belong in the report.
enum ViewingMode { torrents, online, sample }
enum ViewingAction { chooseTv, server, profile, sources, search, refresh, localSample, onlineInstructions }

class ViewingSnapshot {
  ViewingSnapshot._(this.data);
  final Map data;
  static ViewingSnapshot? from(Object? raw) {
    if (raw is! Map || raw['schemaVersion'] != 1 || raw['status'] != 'ok' ||
        raw['profileRevision'] is! int || raw['gatewayGeneration'] is! int ||
        raw['networkEpoch'] is! int || raw['checkedAt'] is! int) return null;
    return ViewingSnapshot._(Map.of(raw));
  }
  bool flag(String key) => data[key] == true;
  int number(String key) => data[key] is int ? data[key] as int : -1;
  String get phoneVersion {
    final version = data['phoneVersion'];
    return version is String && RegExp(r'^\d+\.\d+\.\d+(?:-[a-zA-Z0-9.]+)?$').hasMatch(version) ? version : 'Нет данных';
  }
  String get scope => '${number('networkEpoch')}:${number('profileRevision')}:${number('gatewayGeneration')}';
  bool get localScopeKnown => number('networkEpoch') > 0 && number('profileRevision') > 0 && number('gatewayGeneration') > 0;
  String get profile => switch (data['profileState']) {
    'confirmed' => 'confirmed', 'error' => 'error', 'pending' => 'pending', 'stale' => 'stale', _ => 'unknown',
  };
  Map get local => data['localPlayback'] is Map ? data['localPlayback'] as Map : const {};
  int? get localId => local['attemptId'] is int && (local['attemptId'] as int) > 0 ? local['attemptId'] as int : null;
  String get localState => switch(local['status']) {
    'presented' => 'presented', 'decoded' => 'decoded', 'checking' => 'checking', 'failed' => 'failed',
    'cancelled' => 'cancelled', 'unverified' => 'unverified', _ => 'unknown',
  };
  Map get content => data['contentPlayback'] is Map ? data['contentPlayback'] as Map : const {};
  int? get contentId => content['attemptId'] is int && (content['attemptId'] as int) > 0 ? content['attemptId'] as int : null;
  String get contentState => switch(content['status']) {
    'player_frames' => 'player_frames', 'decoded' => 'decoded', 'checking' => 'checking', 'failed' => 'failed',
    'cancelled' => 'cancelled', 'unverified' => 'unverified', _ => 'unknown',
  };
}

/// An explicitly returned count-only search observation. No titles, URLs,
/// query, address, selection token, or provider text cross this boundary.
class ViewingSearchEvidence {
  const ViewingSearchEvidence._(this.status,this.epoch,this.checkedAt,this.count,this.inlineCount,this.elapsedMs,this.retryAfterSeconds,[this.batch=const [],this.expected=1,this.searchDispatched]);
  final String status;
  final int epoch,count,inlineCount,elapsedMs,retryAfterSeconds;
  final DateTime checkedAt;
  final List<ViewingSearchEvidence> batch;
  final int expected;
  final bool? searchDispatched;
  bool get isBatch=>expected>1;
  int get readySources=>batch.where((e)=>e.status=='ok'&&e.inlineCount>0).length;
  static const lifetime=Duration(seconds:60);
  bool freshAt(DateTime now) {
    final age=now.difference(checkedAt);
    return age>=Duration.zero&&age<lifetime;
  }
  int pauseAt(DateTime now)=>retryAfterSeconds<0?-1:max(0,retryAfterSeconds-max(0,now.difference(checkedAt).inSeconds));
  // The caller has already checked exact locally stored selection identities.
  // Never sum unique links across sources: duplicates between them are unknown.
  static ViewingSearchEvidence? compared(List<ViewingSearchEvidence> rows,{required int expected,required int epoch,required DateTime now}) {
    if(expected<2||expected>3||rows.isEmpty||rows.length>expected||
       rows.any((e)=>e.isBatch||e.epoch!=epoch||!e.freshAt(now)))return null;
    final oldest=rows.map((e)=>e.checkedAt).reduce((a,b)=>a.isBefore(b)?a:b);
    return ViewingSearchEvidence._('batch',epoch,oldest,-1,-1,-1,-1,List.unmodifiable(rows),expected);
  }
  String get sourceSummary=>switch(status){
    'ok'=>'Найдено: $count · готовых ссылок: $inlineCount',
    'empty'=>'Нет результатов',
    'backoff'=>searchDispatched==false?'На паузе · запрос не отправлен':searchDispatched==true?'Локальный запрос завершился паузой':'На паузе · отправка запроса не подтверждена',
    'pause_unknown'=>searchDispatched==false?'Пауза неизвестна · запрос не отправлен': 'Пауза неизвестна · поиск не подтверждён',
    'local_auth'||'local_access_denied'=>'Локальный API отклонил доступ',
    'local_rate_limit'=>'Локальный API ограничил частоту запросов',
    'local_service_unavailable'||'local_http_rejected'=>'Локальный API не подтвердил запрос',
    'timeout'=>'Истекло ожидание локального API',
    'transport_error'=>'Нет ответа',
    _=>'Ответ не подтверждён',
  };
  static ViewingSearchEvidence? from(Map raw,{required int source,required String route,required int epoch,required DateTime now}) {
    if(source<=0||epoch<=0||raw['sourceId']!=source||raw['mode']!=route||raw['_stamp']!=epoch||
       !const ['direct','embedded','external'].contains(route)||raw['_checkedAt'] is! DateTime)return null;
    final status=raw['status'];
    if(status is! String||!const ['ok','empty','backoff','timeout','transport_error','error','unavailable','pause_unknown','local_auth','local_access_denied','local_rate_limit','local_service_unavailable','local_http_rejected'].contains(status))return null;
    int bounded(String key,int max)=>raw[key] is int&&raw[key]>=0&&raw[key]<=max?raw[key] as int:-1;
    final count=bounded('count',10000),inline=bounded('inlineCount',10000),elapsed=bounded('elapsedMs',600000),retry=bounded('retryAfterSeconds',604800);
    if(elapsed<0||status=='ok'&&(count<=0||inline<0||inline>count)||
       status=='empty'&&(count!=0||inline!=0)||(!const ['ok','empty'].contains(status)&&(count>=0||inline>=0)))return null;
    final e=ViewingSearchEvidence._(status,epoch,raw['_checkedAt'] as DateTime,count,inline,elapsed,status=='backoff'?retry:-1,const [],1,
      (status=='backoff'||status=='pause_unknown')&&raw['searchDispatched'] is bool?raw['searchDispatched'] as bool:null);
    return e.freshAt(now)?e:null;
  }
}

/// Result of an explicitly requested two-snapshot local transfer observation.
class ViewingTransferEvidence {
  const ViewingTransferEvidence._(this.status,this.metadata,this.peers,this.bytes,this.elapsed,this.preloaded,this.target,this.stage,this.at);
  final int status,metadata,peers,bytes,elapsed,preloaded,target,stage;
  final DateTime at;
  bool freshAt(DateTime now)=>!now.isBefore(at)&&now.difference(at)<ViewingSearchEvidence.lifetime;
  static ViewingTransferEvidence? from(Object? raw,DateTime at){
    if(raw is! Map||raw['label']!=0)return null;
    int bounded(String key,int max)=>raw[key] is int&&raw[key]>=0&&raw[key]<=max?raw[key] as int:-1;
    final status=bounded('status',7);
    if(status<1)return null;
    if(status!=3)return ViewingTransferEvidence._(status,-1,-1,-1,-1,-1,-1,-1,at);
    final metadata=bounded('metadataState',2),peers=bounded('peers',100000),bytes=bounded('bytes',1<<50),
      elapsed=bounded('elapsedMs',10000),preloaded=bounded('preloadedBytes',1<<50),target=bounded('preloadTarget',1<<50),
      stage=bounded('transferState',3);
    if(metadata<0||peers<0||bytes<0||elapsed<2500||preloaded<0||target<0||stage<0)return null;
    return ViewingTransferEvidence._(status,metadata,peers,bytes,elapsed,preloaded,target,stage,at);
  }
  String get title=>switch(status){
    1=>'Нет активной раздачи',2=>'Несколько активных раздач',4=>'Раздача или сеть изменились',
    5=>'TorrServer не готов',6=>'Ответ TorrServer не подтверждён',7=>'Проверка прервана',
    3 when bytes>0=>'Есть новые P2P-данные',
    3 when metadata==1=>'Ожидаем метаданные',
    3 when target>0&&preloaded>=target=>'Предзагрузка набрана · прироста за замер нет',
    3 when peers==0=>'За замер нет новых данных · в конце пиров нет',
    3=>'Пиры есть · за замер нет новых данных',
    _=>'Передача не подтверждена',
  };
  /// A completed measurement is not a successful file transfer. A short zero
  /// window tells us nothing about blocking; preload target isn't whole cache.
  String get observationNote=>status!=3?'':bytes>0
    ?'Прирост полезных данных наблюдался за время замера; полная загрузка и кадр не подтверждены.'
    :target>0&&preloaded>=target
      ?'Целевой объём предзагрузки набран, но это не подтверждает кэш всего файла. Нулевой прирост за короткий замер не доказывает блокировку.'
      :'Нулевой прирост за короткий замер возможен при чтении из кэша, ожидании данных или отсутствии чтения. Это не доказывает блокировку.';
}

class ViewingNext {
  const ViewingNext(this.title, this.detail, this.action);
  final String title, detail;
  final ViewingAction action;
}

class ViewingCheckModel {
  ViewingSnapshot? snapshot;
  ViewingMode mode = ViewingMode.torrents;
  int _serial = 0;
  int? _sampleIdBefore, _attemptId, _observedSampleId;
  String _observedState = 'unknown';
  Map<String,int> _observedData = {};
  String? _attemptScope;
  int _searchSerial=0;
  int? _searchTicket;
  String? _searchScope;
  ViewingSearchEvidence? _search;
  int _transferSerial=0;
  int? _transferTicket;
  String? _transferScope;
  ViewingTransferEvidence? _transfer;
  ViewingTransferEvidence? get transferEvidence{
    final s=snapshot,e=_transfer;
    return mode==ViewingMode.torrents&&fresh&&s!=null&&e!=null&&s.scope==_transferScope&&
      s.flag('serverReady')&&s.flag('torrentReady')&&s.flag('linked')&&s.flag('tvRecent')&&s.profile=='confirmed'&&e.freshAt(DateTime.now())?e:null;
  }
  bool canTransfer({required bool selected}){
    final s=snapshot;
    return selected&&fresh&&mode==ViewingMode.torrents&&s!=null&&s.localScopeKnown&&
      s.flag('serverReady')&&s.flag('torrentReady')&&s.flag('linked')&&s.flag('tvRecent')&&s.profile=='confirmed';
  }
  int? beginTransfer({required bool selected}){
    if(!canTransfer(selected:selected))return null;
    final s=snapshot!;
    _transfer=null;_transferScope=s.scope;return _transferTicket=++_transferSerial;
  }
  bool acceptTransfer(int ticket,ViewingTransferEvidence? evidence){
    if(ticket!=_transferTicket)return false;
    _transferTicket=null;
    final s=snapshot;
    if(evidence==null||!fresh||mode!=ViewingMode.torrents||s==null||s.scope!=_transferScope||
      !s.flag('serverReady')||!s.flag('torrentReady')||!s.flag('linked')||!s.flag('tvRecent')||s.profile!='confirmed'||!evidence.freshAt(DateTime.now()))return false;
    _transfer=evidence;return true;
  }
  void _clearTransfer(){_transferTicket=null;_transferScope=null;_transfer=null;}

  bool contextChanged = false;
  ViewingSearchEvidence? get searchEvidence {
    final s=snapshot,e=_search;
    return mode==ViewingMode.torrents&&fresh&&s!=null&&e!=null&&s.scope==_searchScope&&
      s.flag('serverReady')&&s.flag('parserReady')&&s.flag('linked')&&s.flag('tvRecent')&&s.profile=='confirmed'&&
      e.freshAt(DateTime.now())?e:null;
  }
  int? beginSearch({required bool selected}) {
    if(mode!=ViewingMode.torrents||next(selected:selected).action!=ViewingAction.search||snapshot?.localScopeKnown!=true)return null;
    _search=null;_searchScope=snapshot!.scope;return _searchTicket=++_searchSerial;
  }
  bool acceptSearch(int ticket,ViewingSearchEvidence? evidence) {
    if(ticket!=_searchTicket)return false;
    _searchTicket=null;
    final s=snapshot;
    if(evidence==null||!fresh||mode!=ViewingMode.torrents||s==null||s.scope!=_searchScope||
       !s.flag('serverReady')||!s.flag('parserReady')||!s.flag('linked')||!s.flag('tvRecent')||s.profile!='confirmed'||
       s.number('networkEpoch')!=evidence.epoch||!evidence.freshAt(DateTime.now())||
       evidence.isBatch&&s.number('sourcesEnabled')<evidence.expected)return false;
    _search=evidence;return true;
  }
  void _clearSearch(){_searchTicket=null;_searchScope=null;_search=null;}

  bool _fresh = false;
  bool get fresh => _fresh && snapshot != null;
  bool get attemptActive => _attemptId != null;
  bool get sampleActive => mode==ViewingMode.sample&&attemptActive;
  bool get onlineActive => mode==ViewingMode.online&&attemptActive;
  int? get attemptId => _attemptId;
  int beginRead() { _fresh = false; return ++_serial; }
  bool accept(int request, Object? result) {
    if (request != _serial) return false;
    ++_serial; // consume the read token, including a failed response
    final next = ViewingSnapshot.from(result);
    contextChanged = next == null && result is Map && result['status'] == 'changed' ||
        snapshot != null && next != null && snapshot!.scope != next.scope;
    if (contextChanged || next == null) {_clearAttempt();_clearSearch();_clearTransfer();}
    snapshot = next; _fresh = next != null;
    if(next!=null)_observe(next);
    return true;
  }
  void expire() { _fresh = false; _search=null; _clearTransfer(); }
  void cancelSample() { _clearAttempt(); }
  void invalidate() { ++_serial; _fresh = false; _clearAttempt(); _clearSearch(); _clearTransfer(); }
  void select(ViewingMode next) {
    if (next != mode) { mode = next; _clearAttempt(); _clearSearch(); _clearTransfer(); }
  }
  void _clearAttempt() {
    _sampleIdBefore=null; _attemptId=null; _attemptScope=null;
    _observedSampleId=null; _observedState='unknown';_observedData={};
  }
  void _observe(ViewingSnapshot s) {
    if (!attemptActive || s.scope != _attemptScope || _observedState=='stale') return;
    final id=sampleActive?s.localId:s.contentId;
    if (_observedSampleId!=null&&id!=_observedSampleId) {_observedState='stale';return;}
    if (id==null||id==_sampleIdBefore) return;
    _observedSampleId??=id;
    if (['presented','player_frames','decoded','failed','cancelled','unverified'].contains(_observedState)) return;
    _observedState=sampleActive?s.localState:s.contentState;
    final evidence=sampleActive?s.local:s.content;
    _observedData={for(final key in ['height','width','frames','elapsedMs','format','stageMask','failure','http'])
      if(evidence[key] is int&&(evidence[key] as int)>=0) key:evidence[key] as int};
  }
  bool beginSample({required bool selected}) {
    if(mode!=ViewingMode.sample||next(selected:selected).action!=ViewingAction.localSample)return false;
    return _begin();
  }
  bool beginOnline({required bool selected}) {
    if(mode!=ViewingMode.online||next(selected:selected).action!=ViewingAction.onlineInstructions)return false;
    return _begin();
  }
  bool _begin(){
    final s=snapshot;
    if(!fresh||s==null||!s.localScopeKnown)return false;
    _clearAttempt();
    _sampleIdBefore=mode==ViewingMode.sample?s.localId:s.contentId;
    _attemptScope=s.scope;_attemptId=Random.secure().nextInt(999999999)+1;return true;
  }
  String get attemptState {
    final s = snapshot;
    if (!fresh || !attemptActive || s == null || s.scope != _attemptScope) return 'unknown';
    return _observedState;
  }
  String get sampleState=>sampleActive?attemptState:'unknown';
  String get onlineState=>onlineActive?attemptState:'unknown';
  int observed(String key) {
    if(attemptState=='unknown'||attemptState=='stale')return -1;
    final value=_observedData[key];return value??-1;
  }
  int get observedSampleHeight {
    final h=sampleActive?observed('height'):-1;return h==360||h==1080||h==2160?h:-1;
  }
  int get observedElapsedMs {
    final ms=observed('elapsedMs');return ms>=0&&ms<=45000?ms:-1;
  }
  bool onlineStage(int mask)=>onlineActive&&observed('stageMask')>=0&&(observed('stageMask')&mask)!=0;
  String get onlineFailure {
    final http=observed('http'),reason=observed('failure');
    if(http==401||http==403)return 'Источник отказал в доступе (HTTP $http).';
    if(http>=400&&http<=599)return 'Ошибка HTTP $http.';
    return switch(reason){1||2=>'Манифест не загрузился.',3=>'Манифест не распознан.',4||5=>'Плейлист не загрузился.',
      6||7=>'Первый медиасегмент не загрузился.',8=>'Ошибка ключа или защищённого потока.',9=>'Ошибка буферизации.',
      10||12=>'Плеер сообщил об ошибке видео.',_=>'Плеер сообщил об ошибке, подробностей нет.'};
  }
  ViewingNext next({required bool selected}) {
    if (!fresh) return const ViewingNext('Нет свежих данных', 'Обновите локальное состояние. Поиск при этом не запускается.', ViewingAction.refresh);
    final s = snapshot!;
    if (!s.flag('serverReady')) return const ViewingNext('Сервер ещё не готов', 'Проверьте, запущена ли станция на телефоне.', ViewingAction.server);
    if (!selected) return const ViewingNext('Телевизор не выбран', 'Выберите один телевизор для проверки.', ViewingAction.chooseTv);
    if (!s.flag('linked') || !s.flag('tvRecent')) return const ViewingNext('Нет свежей связи с ТВ', 'Откройте NODE01 на выбранном телевизоре и проверьте привязку.', ViewingAction.profile);
    if (s.profile != 'confirmed') return const ViewingNext('Настройки ещё не применены', 'Проверка связи с ТВ прошла, но подтверждения текущего профиля нет.', ViewingAction.profile);
    // This local test remains available even if sources or external services fail.
    switch (mode) {
      case ViewingMode.sample:
        if (!s.localScopeKnown) return const ViewingNext('Сеть или профиль не подтверждены', 'Обновите состояние перед проверкой кадра.', ViewingAction.refresh);
        if (sampleActive) {
          return switch(sampleState) {
            'presented' => const ViewingNext('Тестовое видео работает', 'Подтверждён кадр нового локального ролика. Онлайн ещё не проверяли.', ViewingAction.localSample),
            'decoded' => const ViewingNext('Кадры декодированы', 'Тест получил сигнал декодера, но показ первого кадра не подтверждён.', ViewingAction.localSample),
            'checking' => const ViewingNext('Тест выполняется на ТВ', 'Дождитесь окончания и обновите результат.', ViewingAction.refresh),
            'failed' => const ViewingNext('Тестовое видео не запустилось', 'Проверьте детали и повторите тест на ТВ.', ViewingAction.localSample),
            'stale' => const ViewingNext('Тест больше не актуален', 'На ТВ изменился тест или истёк результат. Начните новый.', ViewingAction.localSample),
            'unverified' || 'cancelled' => const ViewingNext('Кадр не подтверждён', 'Повторите тест на выбранном телевизоре.', ViewingAction.localSample),
            _ => const ViewingNext('Ожидаем новый тест на ТВ', 'Откройте NODE01 · Проверка видео на телевизоре и обновите результат после запуска.', ViewingAction.refresh),
          };
        }
        return const ViewingNext('Можно проверить локальное видео', 'Это отдельный тест связи и декодирования; он не обращается к внешним источникам.', ViewingAction.localSample);
      case ViewingMode.online:
        if (!s.flag('onlineReady')) return const ViewingNext('Онлайн-модуль не готов', 'Проверьте Lampac в разделе источников.', ViewingAction.sources);
        if(!s.localScopeKnown)return const ViewingNext('Сеть или профиль не подтверждены','Обновите локальное состояние перед попыткой.',ViewingAction.refresh);
        if(onlineActive)return switch(onlineState){
          'player_frames'=>const ViewingNext('Плеер сообщил о кадрах','Получены два меняющихся кадра встроенного проигрывателя основного маршрута. Физический экран и внешний источник независимо не подтверждены.',ViewingAction.onlineInstructions),
          'decoded'=>const ViewingNext('Декодирование подтверждено плеером','Декодер работает, показ кадра не подтверждён.',ViewingAction.onlineInstructions),
          'failed'=>ViewingNext('Онлайн не запустился',onlineFailure,ViewingAction.onlineInstructions),
          'stale'=>const ViewingNext('Попытка больше не актуальна','Источник, тест или срок результата изменился. Начните новый.',ViewingAction.onlineInstructions),
          'unverified'||'cancelled'=>const ViewingNext('Нет данных о первом кадре','Внешний или неподдерживаемый плеер не считаем успешным.',ViewingAction.onlineInstructions),
          _=>const ViewingNext('Ожидаем основной ролик на ТВ','Выберите доступный вам материал. После рекламы или ошибки обновите результат; неподдерживаемый плеер всегда остаётся неизвестным.',ViewingAction.refresh),
        };
        return const ViewingNext('Онлайн-служба отвечает', 'Ссылка, доставка фрагмента и кадр основного видео ещё не проверены.', ViewingAction.onlineInstructions);
      case ViewingMode.torrents:
        if(!s.localScopeKnown)return const ViewingNext('Сеть или профиль не подтверждены','Обновите локальное состояние перед запросом.',ViewingAction.refresh);
        if (!s.flag('parserEnabled') || !s.flag('parserReady')) return const ViewingNext('Поиск пока не готов', 'Проверьте состояние Prowlarr в разделе источников.', ViewingAction.sources);
        final total=s.number('sourcesTotal'), enabled=s.number('sourcesEnabled'), paused=s.number('sourcesPaused');
        if (total < 0 || enabled < 0) return const ViewingNext('Не удалось проверить источники', 'Повторите локальную проверку источников.', ViewingAction.refresh);
        if (total == 0) return const ViewingNext('Нет источников поиска', 'Выберите доступный вам источник.', ViewingAction.sources);
        if (enabled == 0) return const ViewingNext('Источники выключены', 'Включите нужные источники вручную.', ViewingAction.sources);
        if (paused < 0) return const ViewingNext('Неизвестно, какие источники на паузе', 'Повторите локальную проверку. Не запускаем автоматический подбор.', ViewingAction.refresh);
        if (paused >= enabled) return const ViewingNext('Все источники на паузе', 'Поиск временно приостановлен после ошибок. Откройте состояние конкретного источника, чтобы увидеть срок паузы. Повторные запросы до окончания паузы не помогут.', ViewingAction.search);
        final search=searchEvidence;
        if(search!=null)return switch(search.status){
          'batch'=>ViewingNext('Источники с готовыми ссылками: ${search.readySources} из ${search.expected}',
            'Получены результаты проверки: ${search.batch.length}. Ссылки между источниками могут совпадать. Поиск не подтверждает передачу и кадр; они проверяются отдельно.',ViewingAction.search),
          'ok' when search.inlineCount>0=>ViewingNext('Найдено: ${search.count}', 'Готовых уникальных ссылок: ${search.inlineCount}. Поиск не подтверждает передачу и кадр; они проверяются отдельно.',ViewingAction.search),
          'ok'=>ViewingNext('Найдено ${search.count}. Пока нечего открыть','Готовых ссылок нет; преобразование других кандидатов здесь не выполнялось. Можно проверить другой источник.',ViewingAction.search),
          'empty'=>const ViewingNext('Найдено: 0','Источник вернул пустой ответ. Попробуйте другой запрос или источник.',ViewingAction.search),
          'backoff'=>const ViewingNext('Источник на паузе','Дождитесь окончания ограничения и проверьте снова. Пауза не сбрасывается.',ViewingAction.search),
          'pause_unknown'=>const ViewingNext('Статус паузы неизвестен','Откройте состояние источника. Не повторяйте поиск до проверки статуса.',ViewingAction.search),
          'local_auth'||'local_access_denied'=>const ViewingNext('Локальный сервис отклонил доступ','Проверьте настройки Prowlarr. Это не ошибка внешнего источника.',ViewingAction.sources),
          'local_rate_limit'=>const ViewingNext('Слишком много запросов','Локальный сервис ограничил запросы. Дождитесь восстановления, не повторяйте поиск сейчас.',ViewingAction.refresh),
          'local_service_unavailable'||'local_http_rejected'=>const ViewingNext('Локальный сервис не подтвердил запрос','Проверьте состояние Prowlarr; причина ответа внешнего источника неизвестна.',ViewingAction.server),
          'timeout'=>const ViewingNext('Истекло ожидание локального сервиса','Причина ответа внешнего источника неизвестна. Проверьте состояние сервиса.',ViewingAction.search),
          _=>const ViewingNext('Поиск не подтверждён','Ответ источника не получен или не распознан. Посмотрите подробности проверки.',ViewingAction.search),
        };
        return const ViewingNext('Можно проверить поиск', 'Нужны ваш запрос и явное подтверждение выбранных источников. Поиск, передача и кадр проверяются отдельно.', ViewingAction.search);
    }
  }
  String report({required bool selected}) {
    final s = fresh ? snapshot : null;
    final result=next(selected:selected);
    String shown(int value)=>value>=0?'$value':'нет данных';
    final search=searchEvidence,transfer=transferEvidence;
    return [ 'NODE01 · проверка просмотра', 'Схема: 1',
      'Режим: ${mode.name}', 'ТВ выбран: ${selected ? 'да' : 'нет'}',
      if(s!=null) ...[
        'Версия телефона: ${s.phoneVersion}, код ${s.number('phoneCode')}',
        'Код ТВ: ${s.number('tvCode') > 0 ? s.number('tvCode') : 'нет данных'}',
        'Сервер: ${s.flag('serverReady') ? 'отвечает' : 'не готов'}',
        'Профиль: ${s.profile}',
        'Источников: ${shown(s.number('sourcesTotal'))}, включено: ${shown(s.number('sourcesEnabled'))}, пауза: ${shown(s.number('sourcesPaused'))}',
        'TorrServer: ${s.flag('torrentReady') ? 'отвечает' : 'не готов'}',
        'Онлайн API: ${s.flag('onlineReady') ? 'отвечает' : 'не готов'}',
      ],
      if(search!=null&&search.isBatch)...[
        'Сравнение: ${search.batch.length} из ${search.expected} источников, с готовыми ссылками: ${search.readySources}',
        for(var i=0;i<search.batch.length;i++)
          'Источник ${i+1}: ${search.batch[i].sourceSummary}, ${search.batch[i].elapsedMs} мс${search.batch[i].pauseAt(DateTime.now())>=0?', пауза ${search.batch[i].pauseAt(DateTime.now())} с':''}',
        if(search.batch.length<search.expected)'Остальные: нет подтверждённого ответа',
        'Поиск не подтверждает передачу и кадр',
      ]else if(search!=null)...[
        'Проверка поиска: ${search.status}, время: ${search.elapsedMs} мс',
        if(search.count<0)search.sourceSummary,
        if(search.count>=0)'Строк поиска: ${search.count}, готовых уникальных ссылок: ${search.inlineCount}',
        if(search.pauseAt(DateTime.now())>=0)'Остаток паузы: ${search.pauseAt(DateTime.now())} с',
        'Поиск не подтверждает разрешение дополнительных ссылок, передачу и кадр',
      ],
      if(transfer!=null)...[
        'Передача: ${transfer.title}',
        if(transfer.status==3)...[
          'Метаданные: ${transfer.metadata}, пиры: ${transfer.peers}',
          'Полезные байты: ${transfer.bytes} за ${transfer.elapsed} мс',
          if(transfer.target>0)'Предзагрузка: ${transfer.preloaded} из ${transfer.target} байт',
          transfer.observationNote,
        ],
        'Принадлежность раздачи выбранному ТВ и кадр не подтверждены',
      ],
      if(sampleActive) 'Локальная попытка: $_attemptId, результат: $sampleState',
      if(sampleState!='unknown'&&sampleState!='stale'&&_observedSampleId!=null) 'Метка тестового видео ТВ: $_observedSampleId',
      if(observedSampleHeight>0) 'Качество теста: ${observedSampleHeight}p',
      if(onlineActive) 'Онлайн-попытка: $_attemptId, результат плеера: $onlineState',
      if(onlineActive&&attemptState!='unknown'&&attemptState!='stale'&&_observedSampleId!=null) 'Метка плеера ТВ: $_observedSampleId',
      if(onlineActive&&observed('format')>0) 'Формат плеера: ${observed('format')==2?'HLS':'MP4'}',
      if(onlineActive&&observed('stageMask')>=0) 'Этапы HLS: ${observed('stageMask')} (1 манифест, 2 плейлист, 4 фрагмент, 8 совпал медиаплеер)',
      if(onlineActive&&observed('width')>0&&observed('height')>0) 'Кадры плеера: ${observed('width')}×${observed('height')}',
      if(onlineState=='failed') onlineFailure,
      if(observedElapsedMs>=0) 'Время теста: $observedElapsedMs мс',
      'Итог: ${result.title}', result.detail,
      'Внешний основной кадр: нет подтверждения',
    ].join('\n');
  }
}
