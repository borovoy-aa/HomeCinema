import 'package:material_ui/material_ui.dart';

/// The native bound token is required. No substitute URL or search entitlement.
class SavedAlternateTls {
  final int sourceId;
  final String selection, primaryHost, alternateHost;
  const SavedAlternateTls(this.sourceId,this.selection,this.primaryHost,this.alternateHost);
  static SavedAlternateTls? fromRow(Map row) {
    final id=row['savedSourceId'], token=row['alternateTlsSelection'];
    final primary=row['alternatePrimaryHost'], alternate=row['alternateTlsHost'];
    bool host(Object? value)=>value is String && value.length<=253 &&
        RegExp(r'^[A-Za-z0-9.-]+
  final List<Map> rows;
  const SourcePicker({super.key, required this.rows});
  @override
  State<SourcePicker> createState() => _SourcePickerState();
}

class _SourcePickerState extends State<SourcePicker> {
  String filter = '';
  bool finished=false;
  void choose(String? id){
    if(finished||ModalRoute.of(context)?.isCurrent!=true)return;
    finished=true;
    Navigator.pop(context,id);
  }
  @override
  Widget build(BuildContext context) {
    final filtered = widget.rows
        .where(
          (r) => (r['name'] as String).toLowerCase().contains(
            filter.toLowerCase(),
          ),
        )
        .toList()
      ..sort((a,b) {
        int rank(Map row) => row['enabled'] == true ? 0 : row['installed'] == true ? 1 :
            row['id'] == 'Cardigann|internetarchive' ? 2 : 3;
        final priority = rank(a).compareTo(rank(b));
        return priority != 0 ? priority : (a['name'] as String).compareTo(b['name'] as String);
      });
    return AlertDialog(
      title: const Text('Источники поиска'),
      content: SizedBox(
        width: 400,
        height: 380,
        child: ListView.builder(
          itemCount: 1 + (filtered.isEmpty ? 1 : filtered.length),
          itemBuilder: (ctx, index) {
            if (index == 0) {
              return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                const Text('Выберите разрешённый источник. Подключённые показаны первыми.'),
                const SizedBox(height: 12),
                TextField(
                  onChanged: (value) => setState(() => filter = value),
                  decoration: const InputDecoration(hintText: 'Найти по названию', prefixIcon: Icon(Icons.search)),
                ),
              ]);
            }
            if (filtered.isEmpty) return const Text('Нет подходящих источников');
            final row = filtered[index - 1];
            final added = row['installed'] == true;
            final reserve = added && row['enabled'] == true && row['reserveSelection'] is String && row['reserveSourceId'] is int;
            final tls = !reserve && SavedAlternateTls.fromRow(row)!=null;
            return ListTile(
              title: Text(row['name'] as String),
              subtitle: Text(
                added
                    ? (row['enabled'] == true
                          ? (reserve ? 'Включён · проверить резерв' : tls ? 'Включён · проверить адрес резерва (TLS)' : 'Включён')
                          : 'Добавлен, выключен')
                    : row['id'] == 'Cardigann|internetarchive'
                        ? (row['connectionSelection'] is String ? 'Открытый архив · проверить или добавить' : 'Открытый архив · проверить и добавить')
                        : row['connectionSelection'] is String ? 'Проверить или добавить' : 'Проверить и добавить',
              ),
              trailing: Icon(
                reserve || tls ? Icons.search : added ? Icons.check : Icons.add_circle_outline,
              ),
              enabled: !added || reserve || tls,
              onTap: added && !reserve && !tls
                  ? null
                  : () => choose(row['id'] as String),
            );

          },
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => choose('__advanced__'),
          child: const Text('Полные настройки'),
        ),
        TextButton(
          onPressed: () => choose(null),
          child: const Text('Закрыть'),
        ),
      ],
    );
  }
}
).hasMatch(value);
    if(row['installed']!=true || row['enabled']!=true ||
        row['alternateSearchSupported']!=false || id is! int || id<=0 ||
        token is! String || token.isEmpty || !host(primary) || !host(alternate))return null;
    return SavedAlternateTls(id,token,primary as String,alternate as String);
  }
}

class SourcePicker extends StatefulWidget {
  final List<Map> rows;
  const SourcePicker({super.key, required this.rows});
  @override
  State<SourcePicker> createState() => _SourcePickerState();
}

class _SourcePickerState extends State<SourcePicker> {
  String filter = '';
  @override
  Widget build(BuildContext context) {
    final filtered = widget.rows
        .where(
          (r) => (r['name'] as String).toLowerCase().contains(
            filter.toLowerCase(),
          ),
        )
        .toList()
      ..sort((a,b) {
        int rank(Map row) => row['enabled'] == true ? 0 : row['installed'] == true ? 1 :
            row['id'] == 'Cardigann|internetarchive' ? 2 : 3;
        final priority = rank(a).compareTo(rank(b));
        return priority != 0 ? priority : (a['name'] as String).compareTo(b['name'] as String);
      });
    return AlertDialog(
      title: const Text('Источники поиска'),
      content: SizedBox(
        width: 400,
        height: 380,
        child: ListView.builder(
          itemCount: 1 + (filtered.isEmpty ? 1 : filtered.length),
          itemBuilder: (ctx, index) {
            if (index == 0) {
              return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                const Text('Выберите разрешённый источник. Подключённые показаны первыми.'),
                const SizedBox(height: 12),
                TextField(
                  onChanged: (value) => setState(() => filter = value),
                  decoration: const InputDecoration(hintText: 'Найти по названию', prefixIcon: Icon(Icons.search)),
                ),
              ]);
            }
            if (filtered.isEmpty) return const Text('Нет подходящих источников');
            final row = filtered[index - 1];
            final added = row['installed'] == true;
            final reserve = added && row['enabled'] == true && row['reserveSelection'] is String && row['reserveSourceId'] is int;
            return ListTile(
              title: Text(row['name'] as String),
              subtitle: Text(
                added
                    ? (row['enabled'] == true
                          ? (reserve ? 'Включён · проверить резерв' : 'Включён')
                          : 'Добавлен, выключен')
                    : row['id'] == 'Cardigann|internetarchive'
                        ? (row['connectionSelection'] is String ? 'Открытый архив · проверить или добавить' : 'Открытый архив · проверить и добавить')
                        : row['connectionSelection'] is String ? 'Проверить или добавить' : 'Проверить и добавить',
              ),
              trailing: Icon(
                reserve ? Icons.search : added ? Icons.check : Icons.add_circle_outline,
              ),
              enabled: !added || reserve,
              onTap: added && !reserve
                  ? null
                  : () =>
                        Navigator.pop(context, row['id'] as String),
            );

          },
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.pop(context, '__advanced__'),
          child: const Text('Полные настройки'),
        ),
        TextButton(
          onPressed: () => Navigator.pop(context),
          child: const Text('Закрыть'),
        ),
      ],
    );
  }
}
