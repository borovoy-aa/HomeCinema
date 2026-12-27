import 'dart:async';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'components.dart';
import 'scoped_proxy.dart';
import 'byedpi_profiles.dart';

/// Explicit bounded process, not an Android-wide network switch.
/// The native status is authoritative; a healthy process is not proof of ISP access.
class EmbeddedByeDpiCard extends StatefulWidget {
  const EmbeddedByeDpiCard({super.key,required this.native,required this.canRun,this.showSourceEntry=true});
  final MethodChannel native;
  final bool canRun,showSourceEntry;
  @override State<EmbeddedByeDpiCard> createState()=>_EmbeddedByeDpiCardState();
}
class _EmbeddedByeDpiCardState extends State<EmbeddedByeDpiCard> with WidgetsBindingObserver {
  bool available=false,running=false,scoped=false,busy=false,cleanupPending=false;
  int profile=1,remaining=0;
  String message='';
  Map<String,dynamic>? report;
  final comparisons=<int,Map<String,dynamic>>{};
  int? comparisonEpoch;
  Timer? expiry;
  @override void initState(){super.initState();WidgetsBinding.instance.addObserver(this);refresh();}
  @override void dispose(){expiry?.cancel();WidgetsBinding.instance.removeObserver(this);super.dispose();}
  @override void didChangeAppLifecycleState(AppLifecycleState state){
    if(state==AppLifecycleState.resumed&&!busy)refresh();
  }
  void readStatus(Map<String,dynamic> value){
    available=value['available']==true;
    running=value['running']==true;
    scoped=value['scoped']==true;
    cleanupPending=value['cleanupPending']==true;
    if(running){
      final p=(value['profile'] as num?)?.toInt();
      if(p!=null&&byeDpiProfiles.containsKey(p)){profile=p;}
    }
    remaining=(value['remainingSeconds'] as num?)?.toInt()??0;
    expiry?.cancel();
    if(running&&remaining>0){
      expiry=Timer(Duration(seconds:remaining+1),(){if(mounted&&!busy)refresh();});
    }
  }
  Future<void> refresh()async{
    if(busy)return;
    try{
      final state=await widget.native.invokeMapMethod<String,dynamic>('byeDpiStatus')??{};
      if(mounted)setState(()=>readStatus(state));
    }catch(_){if(mounted)setState(()=>message='Не удалось обновить состояние движка.');}
  }
  Future<void> toggle(bool value)async{
    if(busy||!widget.canRun)return;
    setState((){busy=true;message='';report=null;});
    try{
      final result=await widget.native.invokeMapMethod<String,dynamic>(value?'byeDpiStart':'byeDpiStop',value?{'profile':profile}:null);
      if(!mounted)return;
      setState((){
        readStatus(result??{});
        message=result?['notice']?.toString()??(running?'Движок запущен. Проверьте HTTPS отдельно.':'Локальная сессия остановлена.');
      });
    }catch(_){if(mounted)setState(()=>message='Действие не подтверждено. Обновите состояние.');}
    finally{if(mounted){setState(()=>busy=false);await refresh();}}
  }
  Future<void> test()async{
    if(busy||!running||!widget.canRun)return;
    setState((){busy=true;report=null;message='';});
    try{
      final result=await widget.native.invokeMapMethod<String,dynamic>('byeDpiTest');
      if(mounted)setState((){
        report=result??{'summary':'Проверка не завершилась.'};
        final epoch=result?['networkEpoch'];
        final checked=result?['profile'];
        if(result?['comparisonValid']==true&&epoch is int&&checked is int&&byeDpiProfiles.containsKey(checked)){
          if(comparisonEpoch!=epoch){comparisons.clear();comparisonEpoch=epoch;}
          comparisons[checked]=result!;
        }else if(result?['comparisonValid']==false){comparisons.clear();comparisonEpoch=null;}
      });
    }catch(_){if(mounted)setState(()=>message='Проверка не завершилась.');}
    finally{if(mounted){setState(()=>busy=false);await refresh();}}
  }
  String comparisonLine(Map<String,dynamic> value){
    final rows=(value['rows'] as List? ?? const []).whereType<Map>().toList();
    String one(int i,String title){
      if(rows.length<=i)return '$title: нет данных';
      final row=rows[i];return "$title: ${row['detail']??'нет данных'} · ${row['elapsedMs']??0} мс";
    }
    return '${one(0,'Напрямую')}\n${one(1,'ByeDPI')}';
  }
  @override Widget build(BuildContext context){
    final enabled=available&&!busy&&widget.canRun;
    final result=report;
    return nodeCard([
      nodeSection(Icons.shield_outlined,'Встроенный ByeDPI'),
      nodeNote('Это контрольный тест, не включение ByeDPI для поиска.'),
      const Text('Включение создаёт временную сессию на срок до 10 минут. Она проверяет контрольный узел, не меняет сеть телефона, источники поиска или передачу видео.'),
      if(!available)nodeNote('Движок недоступен в этой сборке или состояние не подтверждено.'),
      DropdownButton<int>(value:profile,isExpanded:true,onChanged:enabled&&!running&&!cleanupPending?(v){if(v!=null)setState(()=>profile=v);}:null,
        items:[for(final entry in byeDpiProfiles.entries)
          DropdownMenuItem(value:entry.key,child:Text(entry.value,overflow:TextOverflow.ellipsis)),
        ]),
      nodeNote(byeDpiProfileDetail(profile)),
      SwitchListTile(key:const Key('byedpi-switch'),value:running,onChanged:enabled&&!cleanupPending?toggle:null,contentPadding:EdgeInsets.zero,
        title:Text(running?(scoped?'Подключение источника активно':'Контрольный тест включён'):'Контрольный тест выключен'),subtitle:Text(running?(scoped?'Проверяйте результаты поиска отдельно':'Поиск не использует эту сессию'):'Запуск только для диагностики')),
      if(cleanupPending)...[
        nodeNote('Предыдущий запуск не завершён. Сначала закройте процесс.'),
        nodeButton('Завершить незакрытую сессию',Icons.stop,enabled?()=>toggle(false):null),
      ],
      if(busy)const LinearProgressIndicator(),
      if(message.isNotEmpty)Text(message),
      nodeButton('Проверить ByeDPI',Icons.network_check,enabled&&running&&!scoped&&!cleanupPending?test:null),
      if(widget.showSourceEntry)nodeButton('Назначить ByeDPI источнику',Icons.link,enabled&&!cleanupPending&&(!running||scoped)?() async{
        await Navigator.of(context).push(MaterialPageRoute<void>(builder:(_)=>ScopedProxyScreen(native:widget.native,embeddedMode:true)));
        if(mounted)await refresh();
      }:null),
      if(running&&!scoped)nodeNote('Перед проверкой поиска завершите контрольную сессию.'),
      if(running&&scoped)nodeNote('Проверяйте результат через поиск выбранного источника.'),
      TextButton.icon(onPressed:!busy?refresh:null,icon:const Icon(Icons.refresh),label:const Text('Обновить состояние ByeDPI')),
      if(result!=null)...[
        Text(result['summary']?.toString()??'Результат не получен.'),
        for(final row in (result['rows'] as List? ?? const []).whereType<Map>())
          ListTile(dense:true,contentPadding:EdgeInsets.zero,
            leading:Icon(row['level']=='ok'?Icons.check_circle_outline:Icons.error_outline),
            title:Text(row['name']?.toString()??''),subtitle:Text("${row['detail']??''} · ${row['elapsedMs']??0} мс")),
        nodeNote(result['note']?.toString()??''),
        TextButton.icon(onPressed:()async{
          await Clipboard.setData(ClipboardData(text:result.toString()));
        },icon:const Icon(Icons.copy_outlined),label:const Text('Копировать проверку ByeDPI')),
      ],
      if(comparisons.isNotEmpty)...[
        nodeSection(Icons.compare_arrows,'Сравнение проверенных профилей'),
        nodeNote('Последние ручные проверки в одной сети. Чтобы сравнить следующий профиль, завершите текущую сессию. Доступность источника не проверялась.'),
        for(final entry in comparisons.entries)
          ListTile(dense:true,contentPadding:EdgeInsets.zero,
            title:Text(byeDpiProfileName(entry.key)),
            subtitle:Text(comparisonLine(entry.value)),
          ),
      ],
      nodeNote('Успешный контрольный тест не подтверждает доступность конкретного источника. Состояние поиска и видео проверяется на экране поиска.'),
    ]);
  }
}
