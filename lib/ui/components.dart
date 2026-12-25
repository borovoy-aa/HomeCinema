import 'package:material_ui/material_ui.dart';

import '../palette.dart';

Widget nodeButton(String text, IconData icon, VoidCallback? onPressed) =>
    Padding(
      padding: const EdgeInsets.only(top: 12),
      child: FilledButton.icon(
        onPressed: onPressed,
        icon: Icon(icon, size: 20),
        label: Text(text, textAlign: TextAlign.center),
      ),
    );
Widget nodeTitle(String s) => Text(
  s,
  style: const TextStyle(
    fontSize: 19,
    letterSpacing: -.35,
    fontWeight: FontWeight.w700,
  ),
);
Widget nodeNote(String s) => Padding(
  padding: const EdgeInsets.only(top: 7, bottom: 3),
  child: Text(s, style: const TextStyle(fontSize: 14, color: dim, height: 1.4)),
);
Widget nodeCard(List<Widget> children, {bool focus = false}) => Container(
  margin: const EdgeInsets.only(bottom: 14),
  padding: const EdgeInsets.all(16),
  decoration: BoxDecoration(
    borderRadius: BorderRadius.circular(21),
    border: Border.all(color: focus ? focusEdge : edge),
    gradient: LinearGradient(
      begin: Alignment.topLeft,
      end: Alignment.bottomRight,
      colors: focus
          ? const [focusMid, surface]
          : const [Color(0xff171f30), Color(0xff111724)],
    ),
  ),
  child: Material(
    type: MaterialType.transparency,
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: children,
    ),
  ),
);
Widget nodeLabel(String t) => Padding(
  padding: const EdgeInsets.only(top: 4, bottom: 12, left: 2),
  child: Text(
    t.toUpperCase(),
    style: const TextStyle(
      fontSize: 11.5,
      fontWeight: FontWeight.w700,
      color: dim,
      letterSpacing: 1.35,
    ),
  ),
);
Widget nodeSection(IconData icon, String name, [Widget? action]) => Row(
  children: [
    Container(
      width: 34,
      height: 34,
      decoration: BoxDecoration(
        color: accent.withValues(alpha: .09),
        borderRadius: BorderRadius.circular(11),
        border: Border.all(color: accent.withValues(alpha: .16)),
      ),
      child: Icon(icon, color: accent, size: 20),
    ),
    const SizedBox(width: 10),
    Expanded(child: nodeTitle(name)),
    ?action,
  ],
);
