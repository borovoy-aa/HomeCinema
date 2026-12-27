/// Presentation of Prowlarr's read-only cooldown evidence.
/// Never interpret an expired local estimate as permission to send a query.
String pauseWait(Object? value) {
  if (value is! num || !value.isFinite || value <= 0) {
    return 'Время окончания не подтверждено';
  }
  final seconds = value.ceil();
  return seconds < 60 ? 'около $seconds сек.' : 'около ${(seconds / 60).ceil()} мин.';
}

String pausedSourceLabel(Map row) {
  final dispatch = row['searchDispatched'];
  final what = dispatch == false
      ? 'Пропущен: поиск не отправлен'
      : dispatch == true
          ? 'Локальный запрос завершился паузой'
          : 'Источник на паузе';
  final reason = pauseFailureReason(row);
  return '$what · ${pauseWait(row['retryAfterSeconds'])}${reason == null ? '' : '\n$reason'}';
}

String? batchPauseNotice(Iterable<Map> results, int expected) {
  if (expected <= 0 || results.length != expected ||
      !results.every((row) => row['status'] == 'backoff')) return null;
  final skipped = results.where((row) => row['searchDispatched'] == false).length;
  final attempted = results.where((row) => row['searchDispatched'] == true).length;
  return 'Все выбранные источники на паузе ($expected из $expected). '
      '${skipped == expected ? 'Ни один запрос поиска не отправлен.' : [
        if (skipped > 0) 'Пропущено: $skipped.',
        if (attempted > 0) 'Начато попыток: $attempted.',
        if (expected - skipped - attempted > 0) 'Не подтверждено, отправлялись ли остальные запросы.',
      ].join(' ')} '
      'Вернитесь к списку источников и обновите их состояние.';
}


/// Only fixed, correlated native failure categories are displayed as evidence.
String? pauseFailureReason(Map? row) {
  if (row?['failureEvidence'] != 'local_log') return null;
  return switch (row?['failureCategory']) {
    'dns' => 'DNS не определил адрес источника.',
    'connect' => 'Не удалось установить соединение с источником.',
    'timeout' => 'Источник не ответил вовремя.',
    'tls' => 'Ошибка защищённого соединения.',
    'auth' => 'Не подтверждена авторизация в источнике.',
    'rate_limit' => 'Источник ограничил частоту запросов.',
    'access_denied' => 'Источник отказал в доступе.',
    'upstream' => 'Источник сообщал об ошибке.',
    _ => null,
  };
}

String? pauseFailureAction(Map? row) {
  if (pauseFailureReason(row) == null) return null;
  final action = row?['failureAction'];
  return action is String && action.isNotEmpty && action.length <= 500 ? action : null;
}


/// A cooldown identity is supplied by the native inventory and exact-source
/// diagnostic. Elapsed seconds or a reused numeric source id are not identity.
String? verifiedPauseIdentity(Object? raw) =>
    raw is String && RegExp(r'^[0-9a-f]{64}$').hasMatch(raw) ? raw : null;

String connectionProbeReason(Map row) => switch (row['connectionState']) {
  'DNS' => 'DNS не определил пригодный адрес источника.',
  'TCP' => 'Не удалось соединиться с адресом источника.',
  'TLS_TRANSPORT' || 'TLS' => 'Защищённое соединение не установлено.',
  'CERTIFICATE' => 'Не удалось подтвердить сертификат источника.',
  'TIMEOUT' => 'Проверка подключения не завершилась вовремя.',
  'CHANGED' => 'Сеть изменилась во время проверки.',
  'OK' => 'Подключение проверено.',
  _ => 'Причина ошибки подключения не подтверждена.',
};
