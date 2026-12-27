import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'components.dart';

/// An explicit local preview, not a general-purpose log export.
class DotCardScreen extends StatefulWidget {
  const DotCardScreen({super.key, required this.native});
  final MethodChannel native;

  @override
  State<DotCardScreen> createState() => _DotCardScreenState();
}

class _DotCardScreenState extends State<DotCardScreen> {
  bool busy = true;
  String report = '', preview = '', error = '';

  @override
  void initState() {
    super.initState();
    load();
  }

  Future<void> load() async {
    setState(() {
      busy = true;
      report = '';
      preview = '';
      error = '';
    });
    try {
      final data = await widget.native.invokeMapMethod<String, Object?>('dotCardPreview');
      if (!mounted) return;
      setState(() {
        report = data?['text'] is String ? data!['text'] as String : '';
        preview = data?['preview'] is String ? data!['preview'] as String : '';
        busy = false;
      });
    } catch (_) {
      if (!mounted) return;
      setState(() {
        busy = false;
        error = 'Не удалось подготовить карточку. Повторите проверку.';
      });
    }
  }

  Future<void> share() async {
    if (busy || report.isEmpty || preview.isEmpty) return;
    final token = preview;
    setState(() {
      busy = true;
      error = '';
      preview = ''; // The native preview can be consumed only once.
    });
    try {
      await widget.native.invokeMethod('dotCardShare', {
        'preview': token,
        'consent': true,
      });
      if (!mounted) return;
      setState(() => busy = false);
      ScaffoldMessenger.of(context).showSnackBar(const SnackBar(
        content: Text('Карточка подготовлена. Вы сами выбираете получателя.'),
      ));
    } catch (_) {
      if (!mounted) return;
      setState(() {
        busy = false;
        error = 'Не удалось открыть отправку. Обновите карточку.';
      });
    }
  }

  Future<void> clear() async {
    if (busy) return;
    final agreed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Очистить карточку?'),
        content: const Text('Последние ошибки будут скрыты из этой карточки до нового события. Основной журнал не удаляется. Уже отправленные копии останутся у получателей.'),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('Отмена')),
          FilledButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('Очистить')),
        ],
      ),
    );
    if (agreed != true || !mounted || busy) return;
    setState(() {
      busy = true;
      report = '';
      preview = '';
      error = '';
    });
    try {
      final cleared = await widget.native.invokeMethod<bool>('dotCardClear');
      if (cleared != true) throw StateError('clear');
      if (!mounted) return;
      setState(() => busy = false);
      ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content: Text('Карточка очищена.')));
    } catch (_) {
      if (!mounted) return;
      setState(() {
        busy = false;
        error = 'Очистка не подтверждена. Повторите действие.';
      });
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('Передать Dot')),
    body: SafeArea(
      child: ListView(
        padding: const EdgeInsets.fromLTRB(16, 12, 16, 24),
        children: [
          nodeCard([
            nodeSection(Icons.fact_check_outlined, 'Карточка последней ошибки'),
            nodeNote('Показываем только распознанный сбой за последние сутки из ограниченного местного журнала. Свежий журнал ТВ и внешние проверки автоматически не запрашиваются.'),
            if (busy) const LinearProgressIndicator(),
            if (error.isNotEmpty) nodeNote(error),
            if (report.isNotEmpty)
              Padding(
                padding: const EdgeInsets.only(top: 12),
                child: SelectableText(report),
              )
            else if (!busy && error.isEmpty)
              nodeNote('Подходящих ошибок не найдено. Это не означает, что всё работает.'),
            nodeNote('Без адресов, ключей, названий фильмов, поисковых фраз и данных устройств. Ничего не отправляется без вашего выбора.'),
            nodeButton('Поделиться TXT', Icons.share_outlined,
                busy || preview.isEmpty ? null : share),
            TextButton.icon(
              onPressed: busy ? null : load,
              icon: const Icon(Icons.refresh),
              label: const Text('Обновить карточку'),
            ),
            TextButton.icon(
              onPressed: busy ? null : clear,
              icon: const Icon(Icons.delete_outline),
              label: const Text('Очистить карточку'),
            ),
          ], focus: true),
        ],
      ),
    ),
  );
}
