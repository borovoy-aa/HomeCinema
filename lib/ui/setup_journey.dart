import 'package:material_ui/material_ui.dart';

import '../palette.dart';
import '../setup_journey.dart';
import 'components.dart';

/// An optional, compact guide on top of the existing device/pairing flows.
/// It uses a snapshot; the dashboard rechecks state before following a step.
class SetupJourneySheet extends StatelessWidget {
  const SetupJourneySheet({
    super.key, required this.journey, required this.action, this.tvName,
  });
  final SetupJourney journey;
  final String action;
  final String? tvName;

  IconData icon(SetupMark mark) => switch (mark) {
    SetupMark.ready => Icons.check_circle_outline,
    SetupMark.attention => Icons.warning_amber_outlined,
    SetupMark.waiting => Icons.schedule_outlined,
    SetupMark.unknown => Icons.help_outline,
    SetupMark.unchecked => Icons.play_circle_outline,
  };

  Color color(SetupMark mark) => switch (mark) {
    SetupMark.ready => successColor,
    SetupMark.attention => Colors.amber,
    SetupMark.waiting => cyan,
    _ => dim,
  };

  @override
  Widget build(BuildContext context) => SafeArea(
    child: SizedBox(
      height: MediaQuery.sizeOf(context).height * .84,
      child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(18, 12, 12, 8),
          child: Row(children: [
            Expanded(child: nodeTitle('Путь к просмотру')),
            IconButton(
              icon: const Icon(Icons.close), tooltip: 'Закрыть путь к просмотру',
              onPressed: () => Navigator.pop(context, false)),
          ]),
        ),
        Expanded(child: ListView(
          padding: const EdgeInsets.fromLTRB(18, 0, 18, 12),
          children: [
            if (tvName != null) nodeNote('Выбранный ТВ: $tvName'),
            nodeNote('Это текущий снимок состояния, а не тест фильма. Настройки не меняются сами.'),
            const SizedBox(height: 12),
            nodeCard([
              for (final step in journey.steps) ...[
                Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
                  Icon(icon(step.mark), color: color(step.mark), size: 22),
                  const SizedBox(width: 10),
                  Expanded(child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(step.title, style: const TextStyle(fontWeight: FontWeight.w700)),
                      Text(step.label, style: TextStyle(color: color(step.mark))),
                      nodeNote(step.detail),
                    ],
                  )),
                ]),
                if (step != journey.steps.last) const Divider(),
              ],
            ]),
          ],
        )),
        Padding(
          padding: const EdgeInsets.fromLTRB(18, 0, 18, 14),
          child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
            nodeLabel('Следующий шаг'),
            FilledButton.icon(
              key: const ValueKey('setup-guide-next'),
              onPressed: () => Navigator.pop(context, true),
              icon: const Icon(Icons.arrow_forward), label: Text(action),
            ),
          ]),
        ),
      ]),
    ),
  );
}
