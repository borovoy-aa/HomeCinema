import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'components.dart';
import 'scoped_proxy.dart';
import 'source_batch.dart';
import 'search_pause.dart';

/// Source-specific inventory. No external request is made on opening.
class SourceConnectionsScreen extends StatefulWidget {
  const SourceConnectionsScreen({super.key, required this.native});
  final MethodChannel native;
  @override
  State<SourceConnectionsScreen> createState() => _SourceConnectionsScreenState();
}

class _SourceConnectionsScreenState extends State<SourceConnectionsScreen>
    with WidgetsBindingObserver {
  Map<String, dynamic> report = {};
  bool busy = false;
  String? notice;
  List<Map> get routes => (report['routes'] as List? ?? const [])
      .whereType<Map>().take(3).toList();
  List<Map> get available {
    final assignedIds=routes.map((r)=>r['sourceId']).toSet();
    return (report['sources'] as List? ?? const [])
        .whereType<Map>()
        .where((row) => row['id'] is int && !assignedIds.contains(row['id']))
        .take(512).toList();
  }
  bool get ready => report['status'] == 'ready';
  bool get pending => routes.any((r) => r['status'] != 'active');

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    refresh();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed && !busy) refresh();
  }

  Future<void> refresh() async {
    if (busy) return;
    setState(() => busy = true);
    try {
      final value = await widget.native.invokeMapMethod<String, dynamic>('scopedProxyInventory');
      if (mounted) setState(() => report = value ?? {});
    } catch (_) {
      if (mounted) setState(() => report = {});
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> open(Map row, bool assigned) async {
    final id = row[assigned ? 'sourceId' : 'id'];
    if (busy || id is! int || id <= 0) return;
    await Navigator.of(context).push<void>(MaterialPageRoute<void>(
      builder: (_) => ScopedProxyScreen(
        native: widget.native, networkEntry: true, cinemaEntry: true,
        exactSourceId: id,
      ),
    ));
    if (mounted) await refresh();
  }

  Future<void> recover(Map row) async {
    final id = row['sourceId'], token = row['revertSelection'];
    if (busy || id is! int || id != 0 || token is! String || row['canRevert'] != true) return;
    final yes = await showDialog<bool>(context: context, builder: (ctx) => AlertDialog(
      title: const Text('Убрать незавершённое подключение?'),
      content: const Text('Будут сняты только изменения NODE01 для этой незавершённой настройки.'),
      actions: [
        TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('Отмена')),
        FilledButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('Убрать')),
      ],
    ));
    if (!mounted || yes != true || busy) return;
    setState(() => busy = true);
    try {
      final result = await widget.native.invokeMapMethod<String, dynamic>('scopedProxyExactRevert', {
        'sourceId': id, 'selection': token, 'confirmed': true,
      });
      if (mounted) setState(() => notice = result?['notice']?.toString() ?? result?['message']?.toString());
    } catch (_) {
      if (mounted) setState(() => notice = 'Откат не подтверждён. Повторите проверку.');
    } finally {
      if (mounted) { setState(() => busy = false); await refresh(); }
    }
  }

  List<Map<String,dynamic>> get batchTargets=>[
    for(final r in routes)
      if(r['status']=='active'&&r['sourceId'] is int&&r['searchSelection'] is String&&
          (r['mode']=='embedded'||r['mode']=='external'))
        {'id':r['sourceId'],'name':r['sourceName']?.toString()??'Источник','scope':r['mode'],'selection':r['searchSelection'],
          if(r['retryAfterSeconds'] is num)'retryAfterSeconds':r['retryAfterSeconds']},
    for(final r in available)
      if(r['eligible']==true&&r['selection'] is String)
        {'id':r['id'],'name':r['name']?.toString()??'Источник','scope':'direct','selection':r['selection'],
          if(r['retryAfterSeconds'] is num)'retryAfterSeconds':r['retryAfterSeconds']},
  ];
  Future<void> openBatch()async {
    final targets=batchTargets;
    if(busy||pending||!ready||targets.length<2)return;
    await Navigator.of(context).push<void>(MaterialPageRoute<void>(
      builder:(_)=>SourceBatchScreen(native:widget.native,targets:targets)));
    if(mounted)await refresh();
  }

  @override
  Widget build(BuildContext context) {
    final assigned = routes, others = available;
    final entries = <Widget>[
      nodeCard([
        nodeTitle('Подключения источников'),
        nodeNote('Выберите источник, чтобы увидеть его подключение, паузу и проверку поиска. Открытие этого списка не запускает поиск.'),
        const SizedBox(height: 6),
        if(ready)Text('Источников: ${assigned.length+others.length}'),
        Text('Профили NODE01: ${assigned.length} (до 3 одновременно)'),
        if(ready)nodeNote(globalProxyLabel(report['globalProxyState'])),
        if (busy) const LinearProgressIndicator(),
        if (!busy && !ready) nodeNote('Нет подтверждённого списка. Проверьте, запущен ли сервис поиска, и обновите экран.'),
        if (pending) nodeNote('Сначала восстановите незавершённое подключение. Остальные настройки не будут изменены.'),
        if (notice != null) nodeNote(notice!),
        if(ready&&!pending&&batchTargets.length>=2)
          nodeButton('Проверить несколько источников',Icons.fact_check_outlined,busy?null:openBatch),
      ], focus: true),
      if (assigned.isNotEmpty) nodeLabel('Назначенные подключения'),
      for (final row in assigned) nodeCard([
        ListTile(
          contentPadding: EdgeInsets.zero,
          leading: Icon(row['status'] == 'active' ? Icons.link : Icons.info_outline),
          title: Text(row['sourceName']?.toString().isNotEmpty == true ? row['sourceName'].toString() : 'Незавершённая настройка'),
          subtitle: Text(row['status'] != 'active' ? 'Требуется проверка или возврат' :
            row['retryAfterSeconds'] is num?'Подключение назначено · пауза (${pauseWait(row['retryAfterSeconds'])})':
            row['pauseChecked']!=true?'Профиль назначен · пауза не проверена':
            'Профиль назначен · поиск не подтверждён'),
          trailing: const Icon(Icons.chevron_right),
          enabled: !busy && ((row['sourceId'] is int && (row['sourceId'] as int)>0) || row['canRevert']==true),
          onTap: busy ? null : () => row['sourceId']==0 ? recover(row) : open(row,true),
        ),
      ]),
      if (ready) nodeLabel('Другие источники'),
      if (ready && others.isEmpty) nodeNote('Других доступных источников нет.'),
    ];
    // Lazy source rows: no graphics or state workers per indexer.
    return Scaffold(
      appBar: AppBar(title: const Text('Подключения'), actions: [
        IconButton(tooltip: 'Обновить список', onPressed: busy ? null : refresh, icon: const Icon(Icons.refresh)),
      ]),
      body: ListView.builder(
        padding: const EdgeInsets.all(16),
        itemCount: entries.length + (ready ? others.length : 0),
        itemBuilder: (_, index) {
          if (index < entries.length) return entries[index];
          final row = others[index-entries.length];
          final selectable = !busy && !pending && row['eligible']==true;
          return nodeCard([
            ListTile(
              contentPadding: EdgeInsets.zero,
              leading: const Icon(Icons.language_outlined),
              title: Text(row['name']?.toString() ?? 'Источник'),
              subtitle: Text(row['eligible']!=true ? 'Подключение не подтверждено' :
                row['retryAfterSeconds'] is num ? 'Поиск на паузе · ${pauseWait(row['retryAfterSeconds'])}' :
                row['pauseChecked']!=true?'Без профиля NODE01 · пауза не проверена':
                'Без профиля NODE01 · поиск не проверен'),
              trailing: const Icon(Icons.chevron_right),
              enabled: selectable,
              onTap: selectable ? () => open(row,false) : null,
            ),
          ]);
        },
      ),
    );
  }
}
