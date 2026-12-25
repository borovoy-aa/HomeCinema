import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

const githubIssue = 'https://github.com/borovoy-aa/HomeCinema/issues/1';
const githubTokenSettings = 'https://github.com/settings/personal-access-tokens';

/// Only this explicitly opened screen can set up or submit reports. No polling,
/// automatic sending, or credential-bearing logs.
class GithubReportScreen extends StatefulWidget {
  const GithubReportScreen({super.key, required this.native});
  final MethodChannel native;
  @override
  State<GithubReportScreen> createState() => _GithubReportScreenState();
}

class _GithubReportScreenState extends State<GithubReportScreen> {
  bool? configured;
  bool busy = false;
  String status = '', resultUrl = '', preview = '';
  @override
  void initState() {
    super.initState();
    load();
  }
  Future<void> load() => action(() async {
    final ready = await widget.native.invokeMethod<bool>('githubReportStatus') ?? false;
    if(mounted) setState(() => configured = ready);
  });
  Future<void> action(Future<void> Function() task) async {
    if(busy) return;
    setState(() => busy = true);
    try {
      await task();
    } on PlatformException catch (e) {
      if(mounted) setState(() => status = e.message ?? 'Операция не выполнена.');
    } catch (_) {
      if(mounted) setState(() => status = 'Операция не выполнена.');
    } finally {
      if(mounted) setState(() => busy = false);
    }
  }
  Future<void> setup() async {
    String tokenInput = '';
    bool consent = false;
    try {
      final approved = await showDialog<bool>(
        context: context,
        builder: (context) => StatefulBuilder(builder: (context, update) =>
          AlertDialog(
            title: const Text('Настройка отправки'),
            content: SingleChildScrollView(child: Column(mainAxisSize: MainAxisSize.min, children: [
              const Text('Создайте fine-grained personal access token в GitHub: только репозиторий borovoy-aa/HomeCinema, Issues: Read and write, короткий срок действия. Другие разрешения не нужны.'),
              TextButton(onPressed: () async {
                await Clipboard.setData(const ClipboardData(text: githubTokenSettings));
              }, child: const Text('Скопировать адрес настроек токена')),
              const SizedBox(height: 12),
              TextField(onChanged: (value) => tokenInput = value, obscureText: true, autocorrect: false,
                enableSuggestions: false, enableIMEPersonalizedLearning: false,
                maxLength: 260, decoration: const InputDecoration(labelText: 'Fine-grained PAT')),
              CheckboxListTile(contentPadding: EdgeInsets.zero, value: consent,
                onChanged: (value) => update(() => consent = value == true),
                title: const Text('Разрешаю вручную публиковать обезличенные события и числовые показатели в публичном issue #1.')),
              const Text('Токен хранится только в зашифрованном хранилище Android. Проверяется назначение; право записи подтверждается при первой реальной отправке.'),
            ])),
            actions: [
              TextButton(onPressed: () => Navigator.pop(context, false), child: const Text('Отмена')),
              FilledButton(onPressed: consent ? () => Navigator.pop(context, true) : null, child: const Text('Проверить и сохранить')),
            ],
          )),
      );
      if(approved != true || !mounted) return;
      final token = tokenInput.trim();
      tokenInput = '';
      await action(() async {
        await widget.native.invokeMethod('githubReportSetup', {'token': token, 'publicConsent': true});
        if(mounted) setState(() {configured = true; status = 'Токен сохранён. Отчёт ещё не отправлен.';});
      });
    } finally {
      tokenInput = '';
    }
  }
  Future<void> send() => action(() async {
    setState(() {status = 'Публикуем отчёт…'; resultUrl = '';});
    final report = await widget.native.invokeMapMethod<String,dynamic>('githubReportSend', {'publicConsent': true});
    if(!mounted || report == null) return;
    final complete = report['status'] == 'ok';
    final uncertain = report['status'] == 'uncertain';
    setState(() {
      resultUrl = report['url'] as String? ?? '';
      status = '${complete ? "Отчёт опубликован" : "Отчёт не подтверждён полностью"}: ${report['sent']}/${report['total']} частей.\n${report['summary']}'
        '${complete ? "" : uncertain ? "\nПроверьте issue: последняя часть могла быть опубликована. Автоповторов нет." : "\n${report['status']}. Проверьте issue и право Issues: Read and write."}';
    });
  });
  Future<void> showPreview() => action(() async {
    final result = await widget.native.invokeMapMethod<String,dynamic>('githubReportPreview');
    if(mounted && result != null) setState(() {
      preview = '${result['summary']}\nПервые строки: \n${result['first']}';
    });
  });
  Future<void> forget() => action(() async {
    await widget.native.invokeMethod('githubReportForget');
    if(mounted) setState(() {
      configured = false; status = 'Локальный токен удалён. Для отзыва на GitHub удалите его в настройках GitHub.'; resultUrl = '';
    });
  });
  @override
  Widget build(BuildContext context) => PopScope(canPop: !busy, child: Scaffold(
    appBar: AppBar(title: const Text('Отправка на GitHub')),
    body: ListView(padding: const EdgeInsets.all(20), children: [
      const Text('Публичный отчёт', style: TextStyle(fontSize: 24,fontWeight: FontWeight.bold)),
      const SizedBox(height: 8),
      const SelectableText('borovoy-aa/HomeCinema · issue #1'),
      const Text('Доступен всем. Отправляются только разрешённые коды событий, числовые показатели, относительное время и версия. Не отправляются адреса, запросы, ключи, названия фильмов, свободный текст, идентификаторы устройств или профиль.'),
      TextButton.icon(onPressed: () => Clipboard.setData(const ClipboardData(text: githubIssue)), icon: const Icon(Icons.copy), label: const Text('Скопировать ссылку на issue')),
      const SizedBox(height: 12),
      if(configured == true) ...[
        FilledButton.icon(onPressed: busy ? null : send, icon: const Icon(Icons.cloud_upload_outlined), label: const Text('Отправить диагностику в публичный issue #1')),
        TextButton.icon(onPressed: busy ? null : forget, icon: const Icon(Icons.lock_reset), label: const Text('Отключить и удалить токен')),
        TextButton(onPressed: busy ? null : setup, child: const Text('Заменить токен')),
      ] else if(configured == false)
        FilledButton.icon(onPressed: busy ? null : setup, icon: const Icon(Icons.key), label: const Text('Настроить GitHub')),
      if(configured == null && !busy) TextButton(onPressed: load, child: const Text('Проверить настройки')),
      TextButton.icon(onPressed: busy ? null : showPreview, icon: const Icon(Icons.preview), label: const Text('Предпросмотр обезличенных событий')),
      const Text('Отправка только по нажатию кнопки. Большой отчёт делится на нумерованные комментарии, число подтверждённых частей показано после отправки.'),
      if(busy) const LinearProgressIndicator(),
      if(status.isNotEmpty) Padding(padding:const EdgeInsets.only(top:16),child:SelectableText(status)),
      if(resultUrl.isNotEmpty) ...[
        SelectableText(resultUrl),
        TextButton(onPressed: () => Clipboard.setData(ClipboardData(text: resultUrl)),child: const Text('Скопировать ссылку на комментарий')),
      ],
      if(preview.isNotEmpty) Padding(padding: const EdgeInsets.only(top:16),child:SelectableText(preview)),
    ]),
  ));
}
