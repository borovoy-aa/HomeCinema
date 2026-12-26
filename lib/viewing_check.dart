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
  String? _attemptScope;
  bool contextChanged = false;
  bool _fresh = false;
  bool get fresh => _fresh && snapshot != null;
  bool get sampleActive => _attemptId != null;
  int? get attemptId => _attemptId;
  int beginRead() { _fresh = false; return ++_serial; }
  bool accept(int request, Object? result) {
    if (request != _serial) return false;
    ++_serial; // consume the read token, including a failed response
    final next = ViewingSnapshot.from(result);
    contextChanged = next == null && result is Map && result['status'] == 'changed' ||
        snapshot != null && next != null && snapshot!.scope != next.scope;
    if (contextChanged || next == null) _clearAttempt();
    snapshot = next; _fresh = next != null;
    if(next!=null)_observe(next);
    return true;
  }
  void expire() { _fresh = false; }
  void cancelSample() { _clearAttempt(); }
  void invalidate() { ++_serial; _fresh = false; _clearAttempt(); }
  void select(ViewingMode next) {
    if (next != mode) { mode = next; _clearAttempt(); }
  }
  void _clearAttempt() {
    _sampleIdBefore=null; _attemptId=null; _attemptScope=null;
    _observedSampleId=null; _observedState='unknown';
  }
  void _observe(ViewingSnapshot s) {
    if (!sampleActive || s.scope != _attemptScope || _observedState=='stale') return;
    if (_observedSampleId!=null&&s.localId!=_observedSampleId) {_observedState='stale';return;}
    if (s.localId==null||s.localId==_sampleIdBefore) return;
    _observedSampleId??=s.localId;
    // Same physical test may be polled many times. Its terminal result cannot
    // be replaced by a later duplicate, and another TV test needs a new attempt.
    if (['presented','decoded','failed','cancelled','unverified'].contains(_observedState)) return;
    _observedState=s.localState;
  }
  bool beginSample({required bool selected}) {
    if (mode != ViewingMode.sample || next(selected: selected).action != ViewingAction.localSample || !fresh) return false;
    final s = snapshot!;
    if (!s.localScopeKnown) return false;
    _clearAttempt();
    _sampleIdBefore = s.localId;
    _attemptScope = s.scope;
    _attemptId = Random.secure().nextInt(999999999) + 1;
    return true;
  }
  int get observedSampleHeight {
    if(sampleState=='unknown'||sampleState=='stale')return -1;
    final h=snapshot?.local['height'];return h is int&&(h==360||h==1080||h==2160)?h:-1;
  }
  int get observedElapsedMs {
    if(sampleState=='unknown'||sampleState=='stale'||sampleState=='checking')return -1;
    final ms=snapshot?.local['elapsedMs'];return ms is int&&ms>=0&&ms<=45000?ms:-1;
  }
  String get sampleState {
    final s = snapshot;
    if (!fresh || !sampleActive || s == null || s.scope != _attemptScope) return 'unknown';
    return _observedState;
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
        return const ViewingNext('Онлайн-служба отвечает', 'Ссылка, доставка фрагмента и кадр основного видео ещё не проверены.', ViewingAction.onlineInstructions);
      case ViewingMode.torrents:
        if (!s.flag('parserEnabled') || !s.flag('parserReady')) return const ViewingNext('Поиск пока не готов', 'Проверьте состояние Prowlarr в разделе источников.', ViewingAction.sources);
        final total=s.number('sourcesTotal'), enabled=s.number('sourcesEnabled'), paused=s.number('sourcesPaused');
        if (total < 0 || enabled < 0) return const ViewingNext('Не удалось проверить источники', 'Повторите локальную проверку источников.', ViewingAction.refresh);
        if (total == 0) return const ViewingNext('Нет источников поиска', 'Выберите доступный вам источник.', ViewingAction.sources);
        if (enabled == 0) return const ViewingNext('Источники выключены', 'Включите нужные источники вручную.', ViewingAction.sources);
        if (paused < 0) return const ViewingNext('Неизвестно, какие источники на паузе', 'Повторите локальную проверку. Не запускаем автоматический подбор.', ViewingAction.refresh);
        if (paused >= enabled) return const ViewingNext('Все источники на паузе', 'Проверьте состояние источников в Prowlarr. Не сбрасываем паузу автоматически.', ViewingAction.sources);
        return const ViewingNext('Можно проверить поиск', 'Нужны ваш запрос и явное подтверждение выбранных источников. Поиск, передача и кадр проверяются отдельно.', ViewingAction.search);
    }
  }
  String report({required bool selected}) {
    final s = fresh ? snapshot : null;
    final result=next(selected:selected);
    String shown(int value)=>value>=0?'$value':'нет данных';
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
      if(sampleActive) 'Локальная попытка: $_attemptId, результат: $sampleState',
      if(sampleState!='unknown'&&sampleState!='stale'&&_observedSampleId!=null) 'Метка тестового видео ТВ: $_observedSampleId',
      if(observedSampleHeight>0) 'Качество теста: ${observedSampleHeight}p',
      if(observedElapsedMs>=0) 'Время теста: $observedElapsedMs мс',
      'Итог: ${result.title}', result.detail,
      'Внешний основной кадр: нет подтверждения',
    ].join('\n');
  }
}
