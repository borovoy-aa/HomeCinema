import 'package:material_ui/material_ui.dart';

/// Render bounded, categorical DNS observations from the native diagnostic.
/// No host, address, query text or raw log is shown. No repeat on open.
Future<void> showSourceDnsReport(BuildContext context,Map<String,dynamic> report) async {
  final rows=(report['rows'] is List?report['rows'] as List:const []).whereType<Map>().take(4);
  await showDialog<void>(context:context,builder:(ctx)=>AlertDialog(
    title:const Text('Сравнение DNS'),
    content:SingleChildScrollView(child:Column(mainAxisSize:MainAxisSize.min,crossAxisAlignment:CrossAxisAlignment.start,children:[
      Text(report['summary'] is String?report['summary'] as String:'Результат не подтверждён.'),
      if(report['valid']==true)...[
        for(final row in rows)Padding(padding:const EdgeInsets.only(top:12),child:Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
          Text(row['name'] is String?row['name'] as String:'Проверка',style:const TextStyle(fontWeight:FontWeight.w600)),
          Text(row['detail'] is String?row['detail'] as String:'Нет данных'),
        ])),
      ],
      const SizedBox(height:12),
      Text(report['note'] is String?report['note'] as String:'Проверка DNS не подтверждает доступ к каталогу или поиск Prowlarr.'),
    ])),
    actions:[TextButton(onPressed:()=>Navigator.pop(ctx),child:const Text('Закрыть'))],
  ));
}
