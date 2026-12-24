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
        .toList();
    return AlertDialog(
      title: const Text('Источники Prowlarr'),
      content: SizedBox(
        width: 400,
        height: 380,
        child: Column(
          children: [
            const Text(
              'Выберите источник, к которому у вас есть доступ. NODE01 проверит его перед сохранением.',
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
                        return ListTile(
                          title: Text(row['name'] as String),
                          subtitle: Text(
                            added
                                ? (row['enabled'] == true
                                      ? 'Включён'
                                      : 'Добавлен, выключен')
                                : 'Проверить и добавить',
                          ),
                          trailing: Icon(
                            added ? Icons.check : Icons.add_circle_outline,
                          ),
                          enabled: !added,
                          onTap: added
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
