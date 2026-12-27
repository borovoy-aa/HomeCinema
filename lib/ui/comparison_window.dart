import 'dart:async';

/// A consent dialog and its follow-up requests belong to one foreground visit.
/// A one-shot expiry clears the displayed snapshot without another search.
class ComparisonWindow {
  int _visit = 0;
  bool _foreground = true;
  Timer? _expiry;

  int get visit => _visit;
  bool accepts(int visit) => _foreground && visit == _visit;

  void background() {
    _foreground = false;
    _visit++;
    clear();
  }

  void resume() => _foreground = true;

  static String prompt(String query, List<Map<String, dynamic>> targets) {
    final lines = targets.map((target) {
      final route = switch (target['scope']) {
        'direct' => 'напрямую',
        'embedded' => 'встроенный прокси',
        'external' => 'свой прокси',
        _ => 'текущее подключение',
      };
      return '• ${target['name']} · $route';
    });
    return '${lines.join('\n')}\n\n'
        'До одного запроса «$query» на источник. Источники на паузе пропускаются. '
        'Без скачивания видео и изменения настроек.\n\n'
        'Подтвердите, что вам разрешён доступ к источникам и материалу.';
  }

  void clear() {
    _expiry?.cancel();
    _expiry = null;
  }

  void expireOnce(void Function() onExpire,{Duration lifetime=const Duration(minutes: 2)}) {
    _expiry ??= Timer(lifetime, () {
      _expiry = null;
      onExpire();
    });
  }

  // Unknown states and changed identities invalidate the rest of the selection.
  static bool canContinue(Object? status) => const {
    'ok',
    'empty',
    'backoff',
    'timeout',
    'transport_error',
  }.contains(status);

  static const expired = 'Результаты устарели. Запустите проверку ещё раз.';
  static const interrupted = 'Проверка прервана. Подтвердите её заново.';
}
