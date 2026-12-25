import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../palette.dart';

/// A static illustration. No ticker, blur, platform view or network image.
class _Orbit extends CustomPainter {
  const _Orbit();

  @override
  void paint(Canvas canvas, Size size) {
    canvas.scale(size.width / 160, size.height / 122);
    final paint = Paint();
    final center = const Offset(106, 61);
    final disk = Rect.fromCircle(center: center, radius: 38);
    paint.shader = const RadialGradient(
      center: Alignment(.32, .6),
      radius: .83,
      colors: [
        Color(0xff121a39),
        Color(0xff2a3279),
        Color(0xff6576ed),
        Color(0xff91eaff),
      ],
      stops: [0, .54, .85, 1],
    ).createShader(disk);
    canvas.drawCircle(center, 38, paint);
    canvas.save();
    canvas.translate(center.dx, center.dy);
    canvas.rotate(-.42);
    paint.style = PaintingStyle.stroke;
    for (var i = 0; i < 7; i++) {
      final r = Rect.fromCenter(
        center: Offset.zero,
        width: 122 + i * 7.0,
        height: 27 + i * 3.0,
      );
      paint.strokeWidth = i == 3 ? 1.6 : .75;
      paint.shader = LinearGradient(
        colors: [
          cyan.withValues(alpha: .12),
          i == 3 ? const Color(0xffe8faff) : accent.withValues(alpha: .55),
          i == 3 ? cyan : accent.withValues(alpha: .5),
          accent.withValues(alpha: .1),
        ],
      ).createShader(r);
      final t = math.acos(37 / (r.width / 2));
      canvas.drawArc(r, -t, math.pi + 2 * t, false, paint);
    }
    canvas.restore();
    paint.shader = null;
    paint.style = PaintingStyle.fill;
    for (var i = 1; i <= 54; i++) {
      final p = Offset((i * 71 % 147) + 12.0, (i * i * 7 % 113) + 2.0);
      if ((p - center).distance < 43) continue;
      paint.color = ink.withValues(alpha: (i % 4 + 1) * .16);
      canvas.drawCircle(p, i % 8 == 0 ? 1.2 : .55, paint);
    }
    canvas.drawCircle(const Offset(65, 95), 3.2, paint..color = cyan);
    canvas.drawCircle(
      const Offset(65, 95),
      6.5,
      paint..color = cyan.withValues(alpha: .14),
    );
  }

  @override
  bool shouldRepaint(covariant _Orbit oldDelegate) => false;
}

class StationCard extends StatelessWidget {
  const StationCard({super.key, required this.children});
  final List<Widget> children;

  @override
  Widget build(BuildContext context) => Container(
    margin: const EdgeInsets.only(bottom: 16),
    decoration: BoxDecoration(
      borderRadius: BorderRadius.circular(24),
      border: Border.all(color: focusEdge),
      gradient: const LinearGradient(
        begin: Alignment.topRight,
        end: Alignment.bottomLeft,
        colors: [Color(0xff293972), Color(0xff181f3a), Color(0xff121929)],
        stops: [0, .54, 1],
      ),
    ),
    clipBehavior: Clip.antiAlias,
    child: Material(
      type: MaterialType.transparency,
      child: Stack(
        children: [
          const Positioned(
            right: -10,
            top: -9,
            width: 160,
            height: 122,
            child: IgnorePointer(
              child: RepaintBoundary(child: CustomPaint(painter: _Orbit())),
            ),
          ),
          Padding(
            padding: const EdgeInsets.all(16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: children,
            ),
          ),
        ],
      ),
    ),
  );
}

class StationHeading extends StatelessWidget {
  const StationHeading(
    this.title,
    this.caption, {
    super.key,
    this.color = cyan,
  });
  final String title, caption;
  final Color color;
  @override
  Widget build(BuildContext context) => ConstrainedBox(
    constraints: const BoxConstraints(minHeight: 90),
    child: Padding(
      padding: const EdgeInsets.only(right: 90, bottom: 8),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Container(
                width: 7,
                height: 7,
                decoration: BoxDecoration(shape: BoxShape.circle, color: color),
              ),
              const SizedBox(width: 7),
              Flexible(
                child: Text(
                  caption,
                  style: TextStyle(
                    color: color,
                    fontWeight: FontWeight.w600,
                    fontSize: 13,
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 7),
          Text(
            title,
            style: const TextStyle(
              fontSize: 23,
              fontWeight: FontWeight.w700,
              letterSpacing: -.7,
              height: 1.12,
            ),
          ),
        ],
      ),
    ),
  );
}

class StationRow extends StatelessWidget {
  const StationRow(
    this.icon,
    this.label,
    this.value, {
    super.key,
    this.tone = dim,
    this.onTap,
  });
  final IconData icon;
  final String label, value;
  final Color tone;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) => InkWell(
    borderRadius: BorderRadius.circular(12),
    onTap: onTap,
    child: Padding(
      padding: const EdgeInsets.symmetric(vertical: 9),
      child: Row(
        children: [
          Container(
            width: 36,
            height: 36,
            decoration: BoxDecoration(
              color: tone.withValues(alpha: .10),
              borderRadius: BorderRadius.circular(12),
            ),
            child: Icon(icon, size: 20, color: tone),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  label,
                  style: const TextStyle(
                    fontWeight: FontWeight.w600,
                    fontSize: 15,
                  ),
                ),
                Text(
                  value,
                  style: TextStyle(color: tone, fontSize: 13, height: 1.36),
                ),
              ],
            ),
          ),
          if (onTap != null)
            const Icon(Icons.chevron_right_rounded, color: dim, size: 21),
        ],
      ),
    ),
  );
}
