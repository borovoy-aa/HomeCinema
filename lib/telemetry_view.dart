import 'dart:ui' show FontFeature;
import 'dart:math' as math;
import 'package:material_ui/material_ui.dart';
import 'palette.dart';

/// Strictly bounded in-memory history for the visible dashboard. No sampling
/// timer, no disk writes, and no background plotting. Each point is an already
/// completed Android metrics sample; gaps are deliberately not interpolated.
class LoadPoint {
  final int ms;
  final double? cpu, rss, rx, tx, ramFree, batteryTemp;
  const LoadPoint(this.ms, this.cpu, this.rss, this.rx, this.tx,
      [this.ramFree, this.batteryTemp]);
  static double? number(dynamic value) =>
      value is num && value.isFinite && value >= 0 ? value.toDouble() : null;
  factory LoadPoint.sample(int ms, Map raw) => LoadPoint(
    ms, number(raw['appCpu']), number(raw['appRssMb']),
    number(raw['rxMbps']), number(raw['txMbps']),
    number(raw['ramFreeMb']), number(raw['batteryTemp']),
  );
}

class LoadHistory {
  static const limit = 25;
  static const windowMs = 360000;
  List<LoadPoint> _points = const [];
  List<LoadPoint> get points => _points;
  bool add(int ms, Map raw) {
    if (_points.isNotEmpty && ms < _points.last.ms) _points = const [];
    if (_points.isNotEmpty && ms - _points.last.ms < 3000) return false;
    _points = List.unmodifiable([
      ..._points.where((p) => ms - p.ms <= windowMs), LoadPoint.sample(ms, raw),
    ].reversed.take(limit).toList().reversed);
    return true;
  }
}

double chartCeiling(List<LoadPoint> points, double minimum,
    double? Function(LoadPoint) first, double? Function(LoadPoint)? second) {
  double maximum=minimum;
  for(final p in points) {
    maximum=math.max(maximum, first(p)??0.0);
    maximum=math.max(maximum, second?.call(p)??0.0);
  }
  // Round only the axis, never the data values.
  final step=maximum>=1000?100.0:maximum>=100?25.0:5.0;
  return (maximum/step).ceil()*step;
}


class LoadChart extends StatelessWidget {
  final List<LoadPoint> points;
  final String title, value, unit;
  final double? Function(LoadPoint) primary;
  final double? Function(LoadPoint)? secondary;
  final Color color;
  final double minimumMax;
  final bool compact, oled;
  const LoadChart({
    super.key, required this.points, required this.title, required this.value,
    required this.unit, required this.primary, this.secondary,
    required this.color, required this.minimumMax, this.compact = false,
    this.oled = false,
  });

  Widget legend(String label, Color dot, Color textColor) => Row(
    mainAxisSize: MainAxisSize.min,
    children: [
      Container(width: 8, height: 3, decoration: BoxDecoration(color: dot,borderRadius:BorderRadius.circular(2))),
      const SizedBox(width:5),
      Text(label,style:TextStyle(color:textColor,fontSize:11)),
    ],
  );
  @override
  Widget build(BuildContext context) {
    final valid = points.where((p) => primary(p) != null ||
        (secondary != null && secondary!(p) != null)).length;
    final ceiling=chartCeiling(points,minimumMax,primary,secondary);
    final textColor = oled ? const Color(0xffa4a8a7) : dim;
    return Semantics(
      label: '$title $value $unit. Замеров: $valid.',
      child: Container(
        padding: EdgeInsets.all(compact ? 10 : 14),
        decoration: BoxDecoration(
          color: oled ? Colors.black : chartBackground,
          borderRadius: BorderRadius.circular(compact ? 16 : 20),
          border: Border.all(color: oled ? const Color(0xff242b29) : edge),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(children: [
              Container(width: 7, height: 7, decoration: BoxDecoration(color: color, shape: BoxShape.circle)),
              const SizedBox(width: 7),
              Expanded(child: Text(title, style: TextStyle(color: textColor, fontWeight: FontWeight.w600))),
              Text('0–${ceiling.toInt()} $unit', style: TextStyle(color: textColor, fontSize: 11)),
            ]),
            const SizedBox(height: 4),
            Text(value, style: TextStyle(fontSize: compact ? 24 : 28, fontWeight: FontWeight.w700, letterSpacing: -.7,fontFeatures:const [FontFeature.tabularFigures()])),
            const SizedBox(height: 4),
            if (valid < 2)
              SizedBox(height: compact ? 34 : 54, child: Align(
                alignment: Alignment.centerLeft,
                child: Text('Нужны замеры', style: TextStyle(color: textColor, fontSize: 12)),
              ))
            else
              SizedBox(height: compact ? 34 : 58, child: RepaintBoundary(child: CustomPaint(
                painter: _LoadPainter(points, primary, secondary, color, ceiling, oled),
                size: Size.infinite,
              ))),
            if (secondary != null) ...[
              const SizedBox(height: 4),
              Wrap(spacing: 12, runSpacing: 4, children: [
                legend('Приём', color, textColor),
                legend('Передача', loadSend, textColor),
              ]),
            ],
          ],
        ),
      ),
    );
  }
}

class _LoadPainter extends CustomPainter {
  final List<LoadPoint> points;
  final double? Function(LoadPoint) primary;
  final double? Function(LoadPoint)? secondary;
  final Color color;
  final double minimumMax;
  final bool oled;
  const _LoadPainter(this.points, this.primary, this.secondary, this.color, this.minimumMax, this.oled);
  @override
  void paint(Canvas canvas, Size size) {
    if (size.isEmpty || points.length < 2) return;
    final maxValue = minimumMax;
    final end = points.last.ms;
    final start = points.first.ms;
    final span = math.max(15000, end-start);
    final grid = Paint()..color = (oled ? const Color(0xff202726) : chartGrid)..strokeWidth = 1;
    for(final y in [0.25, .5, .75]) {
      canvas.drawLine(Offset(0,size.height*y), Offset(size.width,size.height*y), grid);
    }
    void series(double? Function(LoadPoint) get, Color line, bool fill) {
      final segments = <List<Offset>>[];
      var group = <Offset>[];
      int? last;
      for(final p in points) {
        final v = get(p);
        if(v == null || (last != null && p.ms-last>45000)) {
          if(group.isNotEmpty) segments.add(group);
          group = [];
        }
        if(v != null) {
          group.add(Offset((p.ms-start)/span*size.width,
            size.height-(v/maxValue).clamp(0.0,1.0).toDouble()*(size.height-4)-2));
        }
        last=p.ms;
      }
      if(group.isNotEmpty) segments.add(group);
      for(final g in segments) {
        if(g.length==1) {
          canvas.drawCircle(g.first, 2, Paint()..color=line);
          continue;
        }
        final path = Path()..moveTo(g.first.dx,g.first.dy);
        for(final p in g.skip(1)) { path.lineTo(p.dx,p.dy); }
        if(fill && !oled) {
          final area = Path.from(path)..lineTo(g.last.dx,size.height)..lineTo(g.first.dx,size.height)..close();
          canvas.drawPath(area, Paint()..shader=LinearGradient(
            begin: Alignment.topCenter,end: Alignment.bottomCenter,
            colors:[line.withValues(alpha:.24),line.withValues(alpha:0)],
          ).createShader(Offset.zero&size));
        }
        canvas.drawPath(path, Paint()..style=PaintingStyle.stroke..strokeWidth=2
          ..strokeJoin=StrokeJoin.round..strokeCap=StrokeCap.round..color=line);
      }
    }
    series(primary,color,true);
    if(secondary != null) series(secondary!,loadSend,false);
  }
  @override
  bool shouldRepaint(covariant _LoadPainter old) =>
      old.points != points || old.color != color || old.minimumMax != minimumMax || old.oled != oled;
}

String metricNumber(Map metrics,String key,{int digits=0}) {
  final value=LoadPoint.number(metrics[key]);
  return value==null ? '—' : value.toStringAsFixed(digits);
}
