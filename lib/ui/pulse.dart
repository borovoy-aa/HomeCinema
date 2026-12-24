import 'package:material_ui/material_ui.dart';

/// One-shot diagnostics from the shared Rust report; no timer or background I/O.
class NodePulseSheet extends StatefulWidget {
  const NodePulseSheet({super.key, required this.load});
  final Future<Object?> Function() load;

  @override
  State<NodePulseSheet> createState() => _NodePulseSheetState();
}

class _NodePulseSheetState extends State<NodePulseSheet> {
  Map? report;
  bool busy = false;
  String filter = 'all';
  String? error;
  static const filters = {
    'all': 'Все',
    'issues': 'Проблемы',
    'network': 'Сеть',
    'search': 'Поиск',
    'online': 'Онлайн',
    'playback': 'Плеер',
    'resources': 'Ресурсы',
    'tests': 'Тесты',
  };

  @override
  void initState() {
    super.initState();
    refresh();
  }

  Future<void> refresh() async {
    if (busy) return;
    setState(() { busy = true; error = null; });
    try {
      final result = await widget.load();
      if (!mounted) return;
      setState(() {
        if (result is Map) {
          report = result;
        } else {
          report = null;
          error = 'Нет отчёта диагностики';
        }
      });
    } catch (_) {
      if (mounted) setState(() { report = null; error = 'Не удалось получить диагностику'; });
    } finally {
      if (mounted) setState(() { busy = false; });
    }
  }

  String stamp(Object? value) {
    if (value is! num || value <= 0 || value >= 4000000000000) return '—';
    final time = DateTime.fromMillisecondsSinceEpoch(value.toInt());
    String two(int n) => n.toString().padLeft(2, '0');
    return '${two(time.hour)}:${two(time.minute)}:${two(time.second)}';
  }

  String count(String key) => report?[key] is num ? (report![key] as num).toInt().toString() : '—';

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final raw = report?['events'];
    final events = raw is List ? raw.whereType<Map>().where((e) {
      if (filter == 'all') return true;
      if (filter == 'issues') return (e['level'] as num? ?? 0) > 0;
      return e['category'] == filter;
    }).take(80).toList() : <Map>[];
    final available = report?['available'] == true;
    return SizedBox(
      height: MediaQuery.sizeOf(context).height * .90,
      child: Padding(
        padding: const EdgeInsets.fromLTRB(18, 14, 18, 18),
        child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          Row(children: [
            Expanded(child: Text('NODE Pulse', style: theme.textTheme.titleLarge)),
            IconButton(onPressed: busy ? null : refresh, icon: const Icon(Icons.refresh), tooltip: 'Обновить Pulse'),
            IconButton(onPressed: () => Navigator.pop(context), icon: const Icon(Icons.close), tooltip: 'Закрыть Pulse'),
          ]),
          const Text('Что происходит с поиском, сетью и воспроизведением. Только данные журнала, не предположения.'),
          const SizedBox(height: 8),
          if (busy) const LinearProgressIndicator(),
          if (!available) ...[
            Text(error ?? report?['reason']?.toString() ?? 'Читаем локальный журнал…'),
            const SizedBox(height: 6),
          ] else ...[
            Wrap(spacing: 8, runSpacing: 8, children: [
              _Count(label:'Событий', value:count('observations'), color:theme.colorScheme.primary),
              _Count(label:'Внимание', value:count('warnings'), color:Colors.amberAccent),
              _Count(label:'Ошибок', value:count('errors'), color:theme.colorScheme.error),
            ]),
            const SizedBox(height: 6),
            Text('Снимок ${stamp(report?['at'])} · до 60 минут · Rust', style: theme.textTheme.bodySmall),
            if (report?['sourceCut'] == true || report?['rowsCut'] == true)
              Text('Показан ограниченный хвост журнала; полный отчёт доступен отдельно.', style:theme.textTheme.bodySmall),
            Text('Время ТВ — получение события сервером. При внешнем плеере реальные кадры неизвестны.', style:theme.textTheme.bodySmall),
            SingleChildScrollView(scrollDirection: Axis.horizontal, child: Row(children: [
              for (final entry in filters.entries) Padding(
                padding: const EdgeInsets.only(right: 6),
                child: ChoiceChip(label:Text(entry.value), selected:filter==entry.key,
                  onSelected: (_) => setState(() {filter=entry.key;}))),
            ])),
          ],
          Expanded(child: !available ? const SizedBox.shrink() : events.isEmpty
            ? const Center(child: Text('Нет подходящих наблюдений. Это не подтверждает отсутствие проблем.'))
            : ListView.builder(itemCount:events.length, itemBuilder:(ctx,i){
                final event=events[i];
                final level=event['level'] as num? ?? 0;
                final color=level==2?theme.colorScheme.error:level==1?Colors.amberAccent:theme.colorScheme.primary;
                final slot=event['slot'] as num? ?? 0;
                final source=slot==0?'Телефон':'ТВ №${slot.toInt()} · получено';
                return Padding(
                  padding: const EdgeInsets.only(bottom: 7),
                  child: DecoratedBox(
                    decoration: BoxDecoration(color:theme.colorScheme.surface, borderRadius:BorderRadius.circular(14),
                      border:Border.all(color:color.withValues(alpha: .23))),
                    child: Padding(padding:const EdgeInsets.all(12), child:Row(crossAxisAlignment:CrossAxisAlignment.start, children:[
                      Icon(level==2?Icons.error_outline:level==1?Icons.warning_amber:Icons.info_outline, color:color, size:20),
                      const SizedBox(width:10),
                      Expanded(child:Column(crossAxisAlignment:CrossAxisAlignment.start, children:[
                        Text('${stamp(event['at'])} · $source', style:theme.textTheme.bodySmall),
                        Text(event['title']?.toString()??'Событие', style:const TextStyle(fontWeight:FontWeight.w700)),
                        Text(event['detail']?.toString()??'', style:theme.textTheme.bodySmall),
                      ])),
                    ])),
                  ),
                );
              })),
        ]),
      ),
    );
  }
}

class _Count extends StatelessWidget {
  const _Count({required this.label,required this.value,required this.color});
  final String label,value;
  final Color color;
  @override
  Widget build(BuildContext context) => DecoratedBox(
    decoration:BoxDecoration(borderRadius:BorderRadius.circular(12),border:Border.all(color:color.withValues(alpha: .28))),
    child:Padding(padding:const EdgeInsets.symmetric(vertical:7,horizontal:12),
      child:Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
        Text(value,style:TextStyle(fontSize:20,fontWeight:FontWeight.w700,color:color)),
        Text(label,style:Theme.of(context).textTheme.bodySmall),
      ])),
  );
}
