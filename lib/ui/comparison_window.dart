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

  void clear() {
    _expiry?.cancel();
    _expiry = null;
  }

  void expireOnce(void Function() onExpire) {
    _expiry ??= Timer(const Duration(minutes: 2), () {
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
