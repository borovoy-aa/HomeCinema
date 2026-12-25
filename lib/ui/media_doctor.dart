import 'package:material_ui/material_ui.dart';

import 'components.dart';

/// Displays only bounded Android extractor metadata from an explicit local-file
/// inspection. It does not predict a different device's decoder capabilities.
class MediaDoctorSheet extends StatelessWidget {
  const MediaDoctorSheet({super.key, required this.name, required this.report});
  final String name;
  final Map<String, dynamic> report;

  List<Map> tracks(String key) {
    final raw = report[key];
    return raw is List ? raw.whereType<Map>().take(16).toList() : const [];
  }

  String duration(num ms) {
    final seconds = ms.toInt() ~/ 1000;
    String pair(int value) => value.toString().padLeft(2, '0');
    return '${seconds ~/ 3600}:${pair((seconds ~/ 60) % 60)}:${pair(seconds % 60)}';
  }

  String video(Map track) {
    final width = track['width'], height = track['height'], fps = track['fps'];
    final parts = [track['codec']?.toString() ?? 'Кодек неизвестен'];
    if (width is num && height is num) {
      parts.add('${width.toInt()} × ${height.toInt()}');
    }
    if (fps is num && fps.isFinite) {
      parts.add('${fps.toStringAsFixed(fps % 1 == 0 ? 0 : 1)} кадр/с');
    }
    return parts.join(' · ');
  }

  String audio(Map track) {
    final channels = track['channels'], rate = track['sampleRate'];
    final parts = [track['codec']?.toString() ?? 'Кодек неизвестен'];
    if (channels is num) parts.add('${channels.toInt()} кан.');
    if (rate is num) parts.add('${(rate / 1000).toStringAsFixed(1)} кГц');
    return parts.join(' · ');
  }

  @override
  Widget build(BuildContext context) {
    final status = report['status'];
    final videoTracks = tracks('video'), audioTracks = tracks('audio');
    final read = (status == 'ok' || status == 'partial') && videoTracks.isNotEmpty;
    final average = report['averageMbps'], length = report['durationMs'];
    return SafeArea(
      bottom: true,
      child: SizedBox(
        height: MediaQuery.sizeOf(context).height * .80,
        child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(18, 12, 12, 0),
            child: Row(children: [
              Expanded(child: nodeTitle('Smart Play · проверка видео')),
              IconButton(
                onPressed: () => Navigator.pop(context),
                icon: const Icon(Icons.close), tooltip: 'Закрыть проверку'),
            ]),
          ),
          Expanded(child: ListView(
          padding: const EdgeInsets.fromLTRB(18, 4, 18, 20),
          children: [
            Padding(
              padding: const EdgeInsets.only(bottom: 12),
              child: Text(name, maxLines: 2, overflow: TextOverflow.ellipsis)),
            nodeCard([
              nodeSection(Icons.video_library_outlined, read ? 'Метаданные файла' : 'Формат не определён'),
              if (!read)
                nodeNote(status == 'limited'
                    ? 'Достигнут лимит чтения метаданных. Это не означает, что файл повреждён.'
                    : 'Android не смог прочитать дорожки этого файла. Это не означает, что телевизор его не воспроизведёт.')
              else ...[
                if (status == 'partial') nodeNote('Android прочитал лишь часть дорожек. Остальные неизвестны.'),
                const SizedBox(height: 10),
                for (final track in videoTracks)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 6),
                    child: Text(video(track), style: const TextStyle(fontWeight: FontWeight.w600))),
                const Divider(),
                Text(audioTracks.isEmpty ? 'Аудиодорожки не определены' : 'Аудиодорожки'),
                for (final track in audioTracks) Padding(
                  padding: const EdgeInsets.only(top: 5),
                  child: Text(audio(track))),
                if (length is num) nodeNote('Длительность по дорожкам: ${duration(length)}'),
                if (average is num && average.isFinite && average > 0)
                  nodeNote('Средний битрейт файла (оценка): ${average.toStringAsFixed(1)} Мбит/с. Пиковый битрейт неизвестен.')
                else nodeNote('Средний битрейт не определён: недостаточно метаданных.'),
              ],
            ], focus: read),
            nodeCard([
              nodeSection(Icons.tv, 'Совместимость ТВ не проверена'),
              nodeNote('Проверка выполняется на телефоне. Поддержка кодека, HDR, звука и контейнера на конкретном ТВ и в его плеере неизвестна. NODE01 пока не передаёт этот локальный файл на телевизор.'),
            ]),
            nodeCard([
              nodeSection(Icons.info_outline, 'Если видео тормозит'),
              nodeNote(average is num && average.isFinite && average > 0
                  ? 'Сравните средний битрейт с результатом «NODE01 · Скорость сети (локальная)» в меню на ТВ. Для просмотра нужна скорость выше этого значения с запасом на пики. Это не гарантия непрерывного воспроизведения.'
                  : 'Запустите «NODE01 · Скорость сети (локальная)» в меню на ТВ. Без битрейта файла сравнить скорость с нагрузкой нельзя.'),
              nodeNote('При ошибке декодирования откройте «NODE01 · Проверка видео», если этот пункт доступен на ТВ. Это проверит тестовый ролик, но не данный файл. Транскодирование не включается автоматически.'),
              nodeNote('Проверка по нажатию, без декодирования кадров, фоновых запросов или отправки файла.'),
            ]),
          ],
          )),
        ]),
      ),
    );
  }
}
