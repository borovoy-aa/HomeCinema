import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'media_doctor.dart';

/// Local-only experimental picker and metadata view. No periodic polling.
class PersonalMediaScreen extends StatefulWidget {
  const PersonalMediaScreen({super.key, required this.native});
  final MethodChannel native;

  @override
  State<PersonalMediaScreen> createState() => _PersonalMediaScreenState();
}

class _PersonalMediaScreenState extends State<PersonalMediaScreen> {
  bool busy = false, selected = false, permission = false, loaded = false;
  String revision = '', note = 'Проверяем разрешение…';
  List<Map<String, dynamic>> files = [];
  @override
  void initState() {
    super.initState();
    run(() async {
      final state = await widget.native.invokeMapMethod<String, dynamic>('personalMediaStatus');
      if (mounted && state != null) describe(state);
    });
  }

  Future<void> run(Future<void> Function() task) async {
    if (busy) return;
    setState(() => busy = true);
    try {
      await task();
    } on PlatformException catch (error) {
      if (mounted) setState(() {
        files = [];
        revision = '';
        note = error.message ?? 'Папка или выбранный файл недоступны.';
      });
    } catch (_) {
      if (mounted) setState(() {
        files = [];
        revision = '';
        note = 'Папка или выбранный файл недоступны.';
      });
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  void describe(Map<String, dynamic> state) {
    setState(() {
      loaded = true;
      selected = state['selected'] == true;
      permission = state['permission'] == true;
      files = [];
      revision = '';
      note = permission
          ? 'Папка подключена. Нажмите «Обновить список».'
          : selected
              ? 'Доступ к папке потерян. Выберите её заново или отключите.'
              : 'Выберите локальную папку с личными медиа.';
    });
  }

  Future<void> choose() => run(() async {
    final state = await widget.native.invokeMapMethod<String, dynamic>('personalMediaChoose');
    if (mounted && state != null) describe(state);
  });

  Future<void> scan() => run(() async {
    setState(() { note = 'Читаем метаданные…'; files = []; revision = ''; });
    final state = await widget.native.invokeMapMethod<String, dynamic>('personalMediaScan');
    if (!mounted || state == null) return;
    describe(state);
    if (state['permission'] != true) return;
    setState(() {
      revision = state['revision'] as String? ?? '';
      final raw = state['files'];
      files = raw is List
          ? raw.whereType<Map>().map((v) => Map<String, dynamic>.from(v)).toList()
          : [];
      final folders = state['folders'] as int? ?? 0;
      final scanned = state['scanned'] as int? ?? 0;
      note = 'Найдено медиа: ${files.length}. Просмотрено записей: $scanned.'
          '${state['truncated'] == true ? ' Показана ограниченная выборка.' : ''}'
          '${folders > 0 ? ' Подпапки ($folders) не сканировались.' : ''}';
    });
  });

  Future<void> forget() => run(() async {
    final state = await widget.native.invokeMapMethod<String, dynamic>('personalMediaForget');
    if (mounted && state != null) describe(state);
  });

  Future<void> inspect(Map<String, dynamic> row) async {
    Map<String, dynamic>? report;
    await run(() async {
      report = await widget.native.invokeMapMethod<String, dynamic>(
        'personalMediaInspect', {'revision': revision, 'id': row['id']});
    });
    if (!mounted || report == null) return;
    await showModalBottomSheet<void>(
      context: context, isScrollControlled: true, useSafeArea: true,
      builder: (context) => MediaDoctorSheet(
        name: row['name'] as String? ?? 'Без имени', report: report!),
    );
  }

  String size(dynamic value) {
    if (value is! num || value < 0) return 'Размер не указан';
    if (value < 1024) return '${value.toInt()} Б';
    if (value < 1048576) return '${(value / 1024).toStringAsFixed(1)} КБ';
    if (value < 1073741824) return '${(value / 1048576).toStringAsFixed(1)} МБ';
    return '${(value / 1073741824).toStringAsFixed(1)} ГБ';
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('Личные медиа')),
    body: CustomScrollView(slivers: [
      SliverToBoxAdapter(child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          const Text('Локальная медиапапка', style: TextStyle(fontSize: 22,fontWeight: FontWeight.bold)),
          const SizedBox(height: 8),
          const Text('Только файлы из выбранной папки на телефоне или карте памяти. Без загрузки в интернет, без фонового сканирования. Список включает до 250 записей одного уровня.'),
          const SizedBox(height: 12),
          Wrap(spacing: 8, runSpacing: 8, children: [
            FilledButton.icon(
              onPressed: busy ? null : choose,
              icon: const Icon(Icons.folder_open),
              label: Text(selected ? 'Выбрать другую' : 'Выбрать папку')),
            OutlinedButton.icon(
              onPressed: busy || !permission ? null : scan,
              icon: const Icon(Icons.refresh),
              label: const Text('Обновить список')),
            if (selected) TextButton.icon(
              onPressed: busy ? null : forget,
              icon: const Icon(Icons.link_off),
              label: const Text('Отключить папку')),
            if (!loaded && !busy) TextButton(
              onPressed: () => run(() async {
                final state = await widget.native.invokeMapMethod<String, dynamic>('personalMediaStatus');
                if (mounted && state != null) describe(state);
              }),
              child: const Text('Проверить разрешение')),
          ]),
          const SizedBox(height: 10),
          if (busy) const LinearProgressIndicator(),
          Text(note, key: const ValueKey('personalMediaStatus')),
          if (files.isNotEmpty) const Padding(
            padding: EdgeInsets.only(top: 12),
            child: Text('Нажмите файл, чтобы открыть его выбранным вами приложением Android. Оно получит доступ на чтение только этого файла. Для видео нажмите значок проверки справа, чтобы узнать кодек, размер и оценку битрейта. NODE01 пока не передаёт медиа на ТВ.')),
        ]),
      )),
      SliverList(delegate: SliverChildBuilderDelegate((context, index) {
        final row = files[index], mime = row['mime'] as String? ?? '';
        return ListTile(
          leading: Icon(mime.startsWith('video/') ? Icons.movie_outlined : mime.startsWith('audio/') ? Icons.audiotrack : Icons.image_outlined),
          title: Text(row['name'] as String? ?? 'Без имени', maxLines: 2, overflow: TextOverflow.ellipsis),
          subtitle: Text(size(row['bytes'])),
          trailing: mime.startsWith('video/')
              ? Row(mainAxisSize: MainAxisSize.min, children: [
                  IconButton(
                    tooltip: 'Проверить видео',
                    onPressed: busy || !permission || revision.isEmpty ? null : () => inspect(row),
                    icon: const Icon(Icons.info_outline)),
                  const Icon(Icons.open_in_new),
                ])
              : const Icon(Icons.open_in_new),
          enabled: !busy && permission && revision.isNotEmpty,
          onTap: () => run(() async {
            await widget.native.invokeMethod('personalMediaOpen', {'revision': revision, 'id': row['id']});
          }),
        );
      }, childCount: files.length)),
    ]),
  );
}
