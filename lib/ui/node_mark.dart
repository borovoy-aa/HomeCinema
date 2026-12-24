import 'package:material_ui/material_ui.dart';

import '../palette.dart';

class NodeMark extends CustomPainter {
  const NodeMark();
  @override
  void paint(Canvas canvas, Size size) {
    canvas.save();
    canvas.scale(size.width / 108, size.height / 108);
    final paint = Paint()..color = cyan;
    final zero = Path()..fillType = PathFillType.evenOdd;
    zero.addRRect(
      RRect.fromRectAndRadius(
        const Rect.fromLTRB(20, 27, 62, 81),
        const Radius.circular(13),
      ),
    );
    zero.moveTo(34, 42);
    zero.lineTo(50, 54);
    zero.lineTo(34, 66);
    zero.close();
    canvas.drawPath(zero, paint);
    final one = Path()
      ..moveTo(70, 39)
      ..lineTo(83, 27)
      ..lineTo(91, 27)
      ..lineTo(91, 81)
      ..lineTo(77, 81)
      ..lineTo(77, 45)
      ..lineTo(70, 51)
      ..close();
    canvas.drawPath(one, paint..color = accent);
    canvas.restore();
  }

  @override
  bool shouldRepaint(covariant NodeMark oldDelegate) => false;
}
