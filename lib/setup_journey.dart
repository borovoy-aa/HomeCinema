/// Read-only onboarding and recovery model. Inputs are already available in the
/// dashboard; computing this never starts a service or touches the network.
enum SetupMark { ready, attention, waiting, unknown, unchecked }

enum SetupNext { refresh, server, television, profile, sources, playback }

class SetupMilestone {
  const SetupMilestone(this.title, this.mark, this.detail);
  final String title;
  final SetupMark mark;
  final String detail;

  String get label => switch (mark) {
    SetupMark.ready => 'Подтверждено',
    SetupMark.attention => 'Нужно действие',
    SetupMark.waiting => 'Ожидает',
    SetupMark.unknown => 'Нет данных',
    SetupMark.unchecked => 'Не проверено',
  };
}

class SetupJourney {
  const SetupJourney(this.steps, this.next, this.sourcesReady);
  final List<SetupMilestone> steps;
  final SetupNext next;
  // Only a configured local API route; never proof of reachable remote
  // sources, a playable film, or compatibility of any decoder.
  final bool sourcesReady;
}

SetupJourney viewingJourney({
  required Map state,
  required Map config,
  required bool fresh,
  required String? tvId,
  String? clientStatus,
}) {
  final ready = fresh && state['ready'] == true;
  final active = ready || (fresh && state['active'] == true);
  final linked = tvId != null && fresh && state['linked.$tvId'] == true;
  final age = tvId == null ? null : state['seen.$tvId'];
  final clientBlocked = clientStatus == 'absent' || clientStatus == 'outdated';
  final reply = ready && linked && !clientBlocked && age is int && age >= 0 && age <= 150;
  final ack = tvId == null ? null : state['ack.$tvId'];
  final rev = config['rev'];
  final profile = reply && rev is int && ack == '$rev:ok';
  final profileError = reply && rev is int && ack == '$rev:error';
  final profilePending = reply && rev is int && ack == '$rev:pending';
  final indexers = state['indexersEnabled'];
  final online = ready && state['onlineReady'] == true;
  final searchConfigured = ready && config['managedParser'] == true &&
      state['parserReady'] == true && state['torrReady'] == true &&
      indexers is int && indexers > 0;
  final sourcesReady = online || searchConfigured;

  final server = !fresh
      ? const SetupMilestone('Сервер на телефоне', SetupMark.unknown,
          'Обновите состояние. Старые данные не подтверждают готовность.')
      : ready
          ? const SetupMilestone('Сервер на телефоне', SetupMark.ready,
              'Локальный шлюз отвечает.')
          : active
              ? const SetupMilestone('Сервер на телефоне', SetupMark.waiting,
                  'Служба запущена, но шлюз ещё не готов. Проверьте сервер.')
              : const SetupMilestone('Сервер на телефоне', SetupMark.attention,
                  'Откройте раздел «Сервер» и запустите его, когда будете готовы.');

  final television = tvId == null
      ? const SetupMilestone('Телевизор и связь', SetupMark.attention,
          'Телевизор не выбран. Его можно найти в домашней сети или добавить по IP.')
      : !fresh
          ? const SetupMilestone('Телевизор и связь', SetupMark.unknown,
              'Телевизор сохранён, но свежих данных о связи нет.')
          : clientStatus == 'absent'
              ? const SetupMilestone('Телевизор и связь', SetupMark.attention,
                  'Последняя проверка клиента: Lampa не установлена.')
              : clientStatus == 'outdated'
                  ? const SetupMilestone('Телевизор и связь', SetupMark.attention,
                      'Последняя проверка клиента: доступно обновление Lampa.')
                  : !ready
                      ? const SetupMilestone('Телевизор и связь', SetupMark.waiting,
                          'Телевизор сохранён. Сервер пока не готов.')
                      : !linked
                          ? const SetupMilestone('Телевизор и связь', SetupMark.attention,
                              'Телевизор сохранён, но привязка к серверу не подтверждена.')
                          : !reply
                              ? const SetupMilestone('Телевизор и связь', SetupMark.waiting,
                                  'ТВ привязан, но свежего ответа Lampa нет. Откройте клиент на ТВ.')
                              : const SetupMilestone('Телевизор и связь', SetupMark.ready,
                                  'Недавно получен ответ от привязанного клиента Lampa.');

  final profileRow = !fresh
      ? const SetupMilestone('Профиль на ТВ', SetupMark.unknown,
          'Не считаем ранее применённый профиль актуальным без свежего ответа ТВ.')
      : !reply
          ? const SetupMilestone('Профиль на ТВ', SetupMark.waiting,
              'Сначала подтвердите связь с клиентом.')
          : profile
              ? const SetupMilestone('Профиль на ТВ', SetupMark.ready,
                  'ТВ подтвердил текущую версию профиля.')
              : profileError
                  ? const SetupMilestone('Профиль на ТВ', SetupMark.attention,
                      'ТВ сообщил об ошибке применения. Проверьте выбранные расширения.')
                  : profilePending
                      ? const SetupMilestone('Профиль на ТВ', SetupMark.waiting,
                          'Изменения ожидают применения. Откройте Lampa на ТВ.')
                      : const SetupMilestone('Профиль на ТВ', SetupMark.waiting,
                          'Подтверждение текущей версии ещё не получено.');

  final sourceRow = !fresh
      ? const SetupMilestone('Источники просмотра', SetupMark.unknown,
          'Обновите состояние сервера.')
      : !ready
          ? const SetupMilestone('Источники просмотра', SetupMark.waiting,
              'Сначала запустите локальный сервер.')
          : sourcesReady
              ? SetupMilestone('Источники просмотра', SetupMark.ready,
                  [if (online) 'Онлайн API отвечает',
                   if (searchConfigured) 'Поиск: включено $indexers источн.; TorrServer отвечает',
                   'Доступность фильма не проверялась.'].join(' · '))
              : SetupMilestone('Источники просмотра', SetupMark.attention,
                  state['onlineProbeBusy'] == true
                      ? 'Онлайн запускается. Проверьте состояние источников.'
                      : 'Нет подтверждённого маршрута: онлайн или поиск с включёнными источниками и TorrServer.');

  final next = !fresh ? SetupNext.refresh
      : !ready ? SetupNext.server
      : !reply ? SetupNext.television
      : !profile ? SetupNext.profile
      : !sourcesReady ? SetupNext.sources
      : SetupNext.playback;

  return SetupJourney([
    server, television, profileRow, sourceRow,
    const SetupMilestone('Воспроизведение', SetupMark.unchecked,
        'Готовность служб не означает, что видео играет. Отдельно откройте «NODE01 · Проверка видео» на ТВ, если пункт доступен.'),
  ], next, sourcesReady);
}
