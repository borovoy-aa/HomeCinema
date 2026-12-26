import 'package:material_ui/material_ui.dart';

import '../palette.dart';

/// The compact, static cinema card from NODE01-Route.pdf, pages 1 and 5.
/// Values express observed evidence, not inferred playback success.
class CinemaStatusHeader extends StatelessWidget {
  const CinemaStatusHeader({super.key, required this.title,
    required this.detail, this.caption = 'КИНО', this.pending = false});
  final String title, detail, caption;
  final bool pending;

  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      Align(
        alignment: Alignment.centerLeft,
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
          decoration: BoxDecoration(
            color: cyan.withValues(alpha: .12),
            borderRadius: BorderRadius.circular(9),
          ),
          child: Text(caption, style: const TextStyle(
            color: cyan, fontSize: 11, letterSpacing: .8,
            fontWeight: FontWeight.w600)),
        ),
      ),
      const SizedBox(height: 14),
      Text(title, style: const TextStyle(
        fontSize: 23, height: 1.16, fontWeight: FontWeight.w600,
        letterSpacing: -.5)),
      const SizedBox(height: 8),
      Text(detail, style: const TextStyle(color: dim, height: 1.4)),
      if (pending) const Padding(
        padding: EdgeInsets.only(top: 12), child: LinearProgressIndicator()),
      const Divider(height: 24),
    ],
  );
}

enum CinemaTone { confirmed, attention, unknown }

class CinemaStatusLine extends StatelessWidget {
  const CinemaStatusLine(this.label, this.value, {
    super.key, this.tone = CinemaTone.unknown});
  final String label, value;
  final CinemaTone tone;
  Color get color => switch (tone) {
    CinemaTone.confirmed => cyan,
    CinemaTone.attention => const Color(0xffffc77d),
    CinemaTone.unknown => dim,
  };

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.symmetric(vertical: 7),
    child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
      Padding(padding: const EdgeInsets.only(top: 6), child: Container(
        width: 7, height: 7,
        decoration: BoxDecoration(color: color, shape: BoxShape.circle))),
      const SizedBox(width: 9),
      Expanded(child: Text(label, style: const TextStyle(height: 1.3))),
      const SizedBox(width: 8),
      Expanded(child: Text(value, textAlign: TextAlign.end,
        style: TextStyle(color: color, height: 1.3))),
    ]),
  );
}
