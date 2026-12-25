import 'dart:ui' show FontFeature;
import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../palette.dart';
import '../telemetry_view.dart';

/// A sparse, self-contained instrument display. It consumes only the latest
/// completed sample and never schedules work or paints a continuously moving
/// graph. All controls remain on one screen, even in landscape.
class NodeOledMonitor extends StatelessWidget {
  const NodeOledMonitor({
    super.key,
    required this.metrics,
    required this.fresh,
    required this.status,
    required this.dimmed,
    required this.keepAwake,
    required this.onKeepAwake,
    required this.onClose,
    required this.shift,
  });

  final Map metrics;
  final bool fresh, dimmed, keepAwake;
  final String status;
  final ValueChanged<bool> onKeepAwake;
  final VoidCallback onClose;
  final int shift;

  static const _muted = Color(0xff9aa5b6);
  static const _line = Color(0xff282e3b);

  String _value(String key, {int digits = 0, String unit = ''}) {
    final number = metricNumber(fresh ? metrics : const {}, key, digits: digits);
    return number == '—' || unit.isEmpty ? number : '$number $unit';
  }

  Widget _metric(String label, String value, Color color,
      {bool primary = false}) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    mainAxisSize: MainAxisSize.min,
    children: [
      Text(label, style: const TextStyle(
        color: _muted, fontSize: 11, letterSpacing: .2)),
      const SizedBox(height: 3),
      Text(value, style: TextStyle(
        color: color, fontSize: primary ? 32 : 23,
        fontFeatures: const [FontFeature.tabularFigures()],
        fontWeight: FontWeight.w500, letterSpacing: -.8,
      )),
    ],
  );

  Widget _pair(Widget a, Widget b) => Row(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [Expanded(child: a), const SizedBox(width: 12), Expanded(child: b)],
  );

  Widget _readout(double width, bool short) {
    final cpu = _metric('CPU NODE01', _value('appCpu', digits: 1, unit: '%'),
        accent, primary: true);
    final ram = _metric('RAM NODE01 · RSS', _value('appRssMb', unit: 'МБ'),
        const Color(0xffc3cdff), primary: true);
    final free = _metric('RAM свободно', _value('ramFreeMb', unit: 'МБ'), ink);
    final temp = _metric('Температура батареи',
        _value('batteryTemp', digits: 1, unit: '°C'), ink);
    final battery = _metric('Заряд батареи', _value('batteryPercent', unit: '%'), ink);
    final network = _metric('Сеть телефона · Мбит/с',
        '↓ ${_value('rxMbps', digits: 1)}  ↑ ${_value('txMbps', digits: 1)}', cyan);
    final spacing = short ? 10.0 : 18.0;
    return SizedBox(
      width: width,
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Center(child: Text(status, textAlign: TextAlign.center, style: const TextStyle(
            color: _muted, fontSize: 13, fontWeight: FontWeight.w500))),
          if (!fresh)
            const Center(child: Text('Ожидаем свежий замер',
              style: TextStyle(color: Colors.amberAccent, fontSize: 12))),
          SizedBox(height: spacing),
          const Divider(height: 1, color: _line),
          SizedBox(height: spacing),
          if (short && width >= 440) ...[
            Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Expanded(child: cpu), Expanded(child: ram), Expanded(child: free),
            ]),
            SizedBox(height: spacing),
            Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Expanded(child: temp), Expanded(child: battery), Expanded(child: network),
            ]),
          ] else ...[
            _pair(cpu, ram),
            SizedBox(height: spacing),
            _pair(free, temp),
            SizedBox(height: spacing),
            _pair(battery, network),
          ],
          SizedBox(height: spacing),
          const Divider(height: 1, color: _line),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    backgroundColor: Colors.black,
    body: SafeArea(child: Center(child: ConstrainedBox(
      constraints: const BoxConstraints(maxWidth: 620),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 4),
        child: LayoutBuilder(builder: (context, layout) {
          final short = layout.maxHeight < 430;
          final width = math.min(layout.maxWidth - 10, short ? 580.0 : 420.0)
              .clamp(1.0, 580.0).toDouble();
          return Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Row(children: [
                const Icon(Icons.monitor_outlined, color: cyan, size: 18),
                const SizedBox(width: 9),
                const Expanded(child: Text('NODE01 · OLED', maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(color: _muted, fontWeight: FontWeight.w600,
                    fontSize: 15, letterSpacing: 1))),
                IconButton(onPressed: onClose, icon: const Icon(Icons.close),
                  tooltip: 'Закрыть монитор', color: _muted),
              ]),
              Expanded(
                child: Padding(
                  padding: const EdgeInsets.all(5),
                  child: Center(
                    // Shift only when the existing history advances, not on a
                    // timer. This is not complete panel burn-in protection.
                    child: Transform.translate(
                      offset: Offset((shift % 4 - 1.5) * 2, (shift % 2) * 2),
                      child: FittedBox(
                        fit: BoxFit.scaleDown,
                        child: _readout(width, short),
                      ),
                    ),
                  ),
                ),
              ),
              Row(children: [
                Expanded(child: Text(dimmed ? 'Низкая яркость' : 'Яркость устройства',
                    maxLines: 1, overflow: TextOverflow.ellipsis,
                    style: const TextStyle(color: _muted, fontSize: 12))),
                const SizedBox(width: 4),
                const Text('Не гасить', style: TextStyle(fontSize: 12, color: _muted)),
                Switch(
                  value: keepAwake,
                  onChanged: onKeepAwake,
                  activeThumbColor: cyan,
                  activeTrackColor: const Color(0xff16474f),
                  inactiveThumbColor: _muted,
                  inactiveTrackColor: _line,
                ),
              ]),
              const Center(child: FittedBox(fit: BoxFit.scaleDown,
                child: Text('Экран приложения · не системный AOD · выгорание возможно',
                  style: TextStyle(fontSize: 11, color: _muted)))),
            ],
          );
        }),
      ),
    ))),
  );
}
