import 'package:material_ui/material_ui.dart';
import '../palette.dart';
import 'components.dart';

/// D0 leaves the original screen and native request contract untouched.
const tvToolkitEnabled = bool.fromEnvironment('NODE01_TV_TOOLKIT');

/// A report is an authenticated historical event, not an online check, an ADB
/// identity, or a permission grant. Reject incomplete/currently unrelated data.
DateTime? toolkitInboundTime(Object? raw, String id, Object? phoneVersion, DateTime now) {
  if (raw is! Map || raw['id'] != id || phoneVersion is! String || phoneVersion.isEmpty ||
      raw['phoneVersion'] != phoneVersion) return null;
  for (final k in ['generation', 'scope', 'epoch', 'revision']) {
    final n = raw[k];
    if (n is! int || n <= 0) return null;
  }
  final row = raw['inbound'];
  if (row is! Map || row['source'] != 'authenticated_profile') return null;
  final code = row['tvCode'], millis = row['observedAt'];
  if (code is! int || code <= 0 || millis is! int || millis <= 0 ||
      millis > now.millisecondsSinceEpoch || now.millisecondsSinceEpoch - millis > 150000) return null;
  return DateTime.fromMillisecondsSinceEpoch(millis);
}

class TvToolkitCard extends StatelessWidget {
  const TvToolkitCard({super.key, required this.name, required this.id,
    required this.state, required this.fresh, required this.onRemote, required this.onFiles,
    required this.onCheck, required this.onApps, required this.onHistory, required this.onSources,
    required this.onConnect, this.onChoose, this.duplicateLabel});
  final String name, id;
  final String? duplicateLabel;
  final Map state;
  final bool fresh;
  final VoidCallback? onRemote, onFiles, onCheck, onApps, onHistory, onSources, onConnect, onChoose;

  @override
  Widget build(BuildContext context) {
    final at = fresh ? toolkitInboundTime(state['toolkit'], id, state['version'], DateTime.now()) : null;
    final parser = fresh && state['parserReady'] == true;
    final total = fresh ? state['toolkitSourceCount'] : null;
    final time = at == null ? null : MaterialLocalizations.of(context).formatTimeOfDay(
      TimeOfDay.fromDateTime(at), alwaysUse24HourFormat: true);
    Widget action(IconData icon, String name, VoidCallback? tap, [String? hint]) => ListTile(
      contentPadding: EdgeInsets.zero, leading: Icon(icon, color: accent), title: Text(name),
      subtitle: hint == null ? null : Text(hint), onTap: tap);
    return nodeCard([
      nodeSection(Icons.tv, 'Мой телевизор'),
      const SizedBox(height: 8),
      Row(children: [
        Expanded(child: Text(name, style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 20))),
        if (onChoose != null) TextButton(onPressed: onChoose, child: const Text('Сменить')),
      ]),
      if(duplicateLabel!=null) nodeNote('${duplicateLabel!}. Уточнить имя можно в подключении.'),
      nodeNote(time == null ? 'ТВ сохранён. Связь с приложением на телефоне не проверена.'
          : 'В $time телевизор обратился к приложению на телефоне.'),
      const Divider(),
      if (onRemote != null && fresh && state['linked.$id'] == true)
        ExpansionTile(
          key: ValueKey('toolkit-remote-choice:$id'),
          tilePadding: EdgeInsets.zero,
          leading: const Icon(Icons.gamepad_outlined, color: accent),
          title: const Text('Пульт'),
          subtitle: const Text('Управление через отладку ТВ'),
          children: [
            nodeNote('Личность ТВ не проверена. Если адрес в сети изменился, команды могут попасть на другой телевизор.'),
            action(Icons.chevron_right, 'Открыть пульт ADB', onRemote),
          ],
        )
      else
        action(Icons.gamepad_outlined, 'Пульт', onRemote, 'Проверить способ управления'),
      action(Icons.folder_outlined, 'Отправить файл', onFiles, 'Выбор файла и получателя. На ТВ потребуется подтверждение.'),
      action(Icons.fact_check_outlined, 'Проверить работу', onCheck, 'Поиск, передача данных и видео проверяются отдельно.'),
      ExpansionTile(
        key: PageStorageKey('toolkit-tools:$id'), tilePadding: EdgeInsets.zero,
        childrenPadding: EdgeInsets.zero, title: const Text('Подробнее'),
        children: [
          action(Icons.apps, 'Приложения', onApps, onApps == null ? 'Сначала настройте подключение.' : null),
          action(Icons.link, 'Подключение', onConnect),
          action(Icons.history, 'История и восстановление', onHistory,
              onHistory == null ? 'Сначала настройте подключение.' : null),
          if (parser && total == 0) action(Icons.search, 'Настроить источники', onSources,
              'Prowlarr запущен. В последней сводке нет источников.')
          else nodeNote(parser ? 'Prowlarr запущен. Это не результат поиска.' : 'Поиск на телефоне не проверен.'),
          nodeNote('Ответ ТВ не подтверждает работу пульта, сохранение файла или показ видео.'),
        ]),
    ]);
  }
}
