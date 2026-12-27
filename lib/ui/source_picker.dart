import 'package:material_ui/material_ui.dart';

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
        child: Column(
          children: [
            const Text(
              'Подключённые источники сверху. Добавляйте разрешённые источники или проверьте доступный резервный адрес.',
            ),
            const SizedBox(height: 12),
            TextField(
              onChanged: (value) => setState(() => filter = value),
              decoration: const InputDecoration(
                hintText: 'Найти по названию',
                prefixIcon: Icon(Icons.search),
              ),
            ),
            Expanded(
              child: filtered.isEmpty
                  ? const Center(child: Text('Нет подходящих источников'))
                  : ListView.builder(
                      itemCount: filtered.length,
                      itemBuilder: (ctx, index) {
                        final row = filtered[index];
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
          ],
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
