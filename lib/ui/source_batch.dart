import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'comparison_window.dart';
import 'components.dart';
import 'search_pause.dart';

/// Explicit, count-only search across a bounded set of exact connections.
/// It never assigns profiles or starts a search while the screen opens.
class SourceBatchScreen extends StatefulWidget {
  const SourceBatchScreen({
    super.key,
    required this.native,
    required this.targets,
  });
  final MethodChannel native;
  final List<Map<String, dynamic>> targets;

  @override
  State<SourceBatchScreen> createState() => _SourceBatchScreenState();
}

class _SourceBatchScreenState extends State<SourceBatchScreen>
    with WidgetsBindingObserver {
  final query = TextEditingController();
  final selected = <int>{};
  final results = <int, Map<String, dynamic>>{};
  final window = ComparisonWindow();
  bool running = false, confirming = false;
  String? notice;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    if (widget.targets.length <= 3) {
      selected.addAll(widget.targets.map((r) => r['id'] as int));
    }
  }

  @override
  void dispose() {
    window.background();
    WidgetsBinding.instance.removeObserver(this);
    query.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      window.resume();
      return;
    }
    window.background();
    if (mounted && (running || confirming || results.isNotEmpty)) {
      setState(() {
        results.clear();
        notice = ComparisonWindow.interrupted;
      });
    }
  }

  void resetResults() {
    window.clear();
    results.clear();
    notice = null;
  }

  List<Map<String, dynamic>> get chosen => widget.targets
      .where((r) => selected.contains(r['id']))
      .toList(growable: false);
  bool get canRun =>
      !running &&
      selected.length >= 2 &&
      selected.length <= 3 &&
      query.text.trim().isNotEmpty &&
      query.text.trim().length <= 120;
  Future<int> stamp() async {
    try {
      return await widget.native.invokeMethod<int>('networkRouteStamp') ?? 0;
    } catch (_) {
      return 0;
    }
  }

  Future<void> run() async {
    if (!canRun || confirming) return;
    final visit = window.visit;
    bool valid() =>
        mounted &&
        window.accepts(visit) &&
        ModalRoute.of(context)?.isCurrent == true;
    if (!valid()) return;
    confirming = true;
    try {
      final value = query.text.trim(), targets = chosen;
      final epoch = await stamp();
      if (!mounted ||
          !valid() ||
          !canRun ||
          query.text.trim() != value ||
          targets.length != selected.length ||
          targets.any((r) => !selected.contains(r['id']))) {
        return;
      }
      if (epoch <= 0) {
        setState(() {
          resetResults();
          notice = 'Сеть не подтверждена. Проверьте подключение.';
        });
        return;
      }
      FocusScope.of(context).unfocus();
      final approved = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
          insetPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 24),
          scrollable: true,
          title: const Text('Начать поиск?'),
          content: Text(ComparisonWindow.prompt(value, targets)),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('Отмена'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('Проверить'),
            ),
          ],
        ),
      );
      if (!valid() ||
          approved != true ||
          !canRun ||
          query.text.trim() != value ||
          targets.any((r) => !selected.contains(r['id']))) {
        return;
      }
      setState(() {
        running = true;
        resetResults();
      });
      for (final target in targets) {
        if (!valid()) return;
        final before = await stamp();
        if (!valid()) return;
        if (before != epoch) {
          setState(() {
            results.clear();
            notice = 'Сеть изменилась. Нужна новая проверка.';
          });
          return;
        }
        final id = target['id'] as int, scope = target['scope'] as String;
        Map<String, dynamic>? result;
        try {
          result = await widget.native.invokeMapMethod<String, dynamic>(
            'scopedProxySearchCheck',
            {
              'sourceId': id,
              'sourceSpecific': true,
              'scope': scope,
              'selection': target['selection'],
              'query': value,
              'confirmed': true,
              'networkEpoch': epoch,
            },
          );
        } catch (_) {
          result = null;
        }
        if (!valid()) return;
        final after = await stamp();
        if (!valid()) return;
        if (after != epoch || result?['status'] == 'network_changed') {
          setState(() {
            results.clear();
            notice = 'Сеть изменилась. Нужна новая проверка.';
          });
          return;
        }
        if (result == null ||
            result['sourceId'] != id ||
            result['mode'] != scope) {
          setState(
            () => notice =
                'Ответ не подтверждён. Остальные источники не проверялись.',
          );
          return;
        }
        final checked = result;
        setState(() => results[id] = checked);
        window.expireOnce(() {
          if (mounted && results.isNotEmpty) {
            setState(() {
              results.clear();
              notice = ComparisonWindow.expired;
            });
          }
        });
        if (checked['failureEvidence'] == 'local_api' ||
            !ComparisonWindow.canContinue(checked['status'])) {
          setState(
            () => notice = checked['failureEvidence'] == 'local_api'
                ? 'Проверка остановлена: ${label(checked)}. Остальные источники не проверялись.'
                : checked['status'] == 'unavailable'
                ? 'Сервис поиска недоступен. Проверьте Prowlarr.'
                : 'Проверка остановлена. Вернитесь к списку подключений и обновите его.',
          );
          return;
        }
      }
    } finally {
      confirming = false;
      if (mounted) setState(() => running = false);
    }
  }

  String label(Map<String, dynamic>? result) {
    if (result == null) return 'Не проверен';
    final count = result['count'], inline = result['inlineCount'];
    if(result['status']=='ok' && result['linkCount'] is int){
      return 'Строк: $count · со ссылкой: ${result['linkCount']} · можно выбрать: $inline · проверить ссылку: ${result['pendingLinkCount']}';
    }
    if (result['status'] == 'ok' && count is int && count > 0 && inline == 0) {
      return 'Найдено: $count · готовых ссылок нет. Попробуйте другой источник.';
    }
    if (result['status'] == 'ok' && count is int && count > 0) {
      return 'Найдено: $count${inline is int ? ' · готовых ссылок: $inline' : ''}';
    }
    return switch (result['status']) {
      'empty' => 'Совпадений нет. Уточните название или год.',
      'backoff' => pausedSourceLabel(result),
      'pause_unknown' => 'Статус паузы неизвестен · обновите состояние',
      'local_auth' || 'local_access_denied' => 'Локальный сервис отклонил доступ',
      'local_rate_limit' => 'Локальный сервис ограничил запросы · повторите позже',
      'local_service_unavailable' || 'local_http_rejected' => 'Локальный сервис не подтвердил запрос',

      'timeout' => result['failureEvidence'] == 'local_api'
          ? 'Истекло ожидание локального сервиса · причина неизвестна'
          : 'Нет ответа · причина неизвестна',
      'transport_error' => result['failureEvidence'] == 'local_api'
          ? 'Нет ответа от локального сервиса'
          : 'Нет ответа · проверьте подключение отдельно',
      'source_disabled' => 'Источник выключен',
      'source_missing' => 'Источник удалён',
      'no_sources' => 'Нет настроенных источников',
      'unavailable' => 'Сервис поиска недоступен',
      'stale' => 'Подключение изменилось',
      _ => 'Ответ не подтверждён',
    };
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('Сравнение')),
    body: ListView.builder(
      padding: const EdgeInsets.all(16),
      itemCount: widget.targets.length + 1,
      itemBuilder: (_, index) {
        if (index == 0) {
          return nodeCard([
            nodeTitle(
              'Выбрано: ${selected.length} из ${widget.targets.length > 3 ? 3 : widget.targets.length}',
            ),
            nodeNote(
              'Выберите 2–3 источника. Активные паузы пропустим, видео не запускается.',
            ),
            const SizedBox(height: 12),
            TextField(
              controller: query,
              enabled: !running,
              maxLength: 120,
              decoration: const InputDecoration(
                labelText: 'Что найти?',
                border: OutlineInputBorder(),
              ),
              onChanged: (_) => setState(resetResults),
            ),
            if (running) const LinearProgressIndicator(),
            nodeButton(
              'Проверить выбранные',
              Icons.fact_check_outlined,
              canRun ? run : null,
            ),
            if (batchPauseNotice(results.values, selected.length) case final String summary)
              nodeNote(summary),
            if (notice != null) nodeNote(notice!),
          ], focus: true);
        }
        final item = widget.targets[index - 1];
        return nodeCard([
          CheckboxListTile(
            contentPadding: EdgeInsets.zero,
            title: Text(item['name'] as String),
            subtitle: Text(results[item['id']] == null && item['retryAfterSeconds'] is num
                ? 'При последней проверке: пауза · ${pauseWait(item['retryAfterSeconds'])}'
                : label(results[item['id']])),
            value: selected.contains(item['id']),
            onChanged:
                running ||
                    (!selected.contains(item['id']) && selected.length >= 3)
                ? null
                : (v) => setState(() {
                    final id = item['id'] as int;
                    if (v == true) {
                      selected.add(id);
                    } else {
                      selected.remove(id);
                    }
                    resetResults();
                  }),
          ),
        ]);
      },
    ),
  );
}
