import 'dart:async';

/// UI admission only; the native store still authorizes each operation.
/// One timer per visible list, no polling. Never renew a retained search ID.
class CandidateLease {
  final Stopwatch _clock = Stopwatch()..start();
  String _id = '';
  int _deadline = 0;
  Timer? _timer;
  bool _expired = false;

  bool current(String id) =>
      !_expired && id.isNotEmpty && id == _id &&
      _timer?.isActive == true && _clock.elapsedMilliseconds < _deadline;

  void observe(String id, Object? nativeRemainingMs) {
    if (id.isEmpty) { clear(); return; }
    // Older native bridges omit this field. Their fixed cap is 120 seconds;
    // a provided zero or malformed value is never replaced with a fresh cap.
    final duration = nativeRemainingMs == null ? 120000 :
        nativeRemainingMs is int && nativeRemainingMs >= 0 &&
            nativeRemainingMs <= 120000 ? nativeRemainingMs : 0;
    final proposed = _clock.elapsedMilliseconds + duration;
    if (id == _id && (_expired || proposed >= _deadline)) return;
    _timer?.cancel();
    _id = id;
    _deadline = proposed;
    _expired = duration == 0;
    if (!_expired) _timer = Timer(Duration(milliseconds: duration), () => _expired = true);
  }

  void clear() {
    _timer?.cancel();
    _timer = null;
    _id = '';
    _deadline = 0;
    _expired = true;
  }
}
