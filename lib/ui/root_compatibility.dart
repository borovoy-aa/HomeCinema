import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'components.dart';

/// Hand-off for owners who already manage an external rooted network module.
/// Explicit compatibility preflight only. No network mutation or module install.
class RootCompatibilityCard extends StatefulWidget {
  const RootCompatibilityCard({
    super.key, required this.native, required this.canRun,
    required this.onNetworkTest, required this.networkResult,
  });
  final MethodChannel native;
  final bool canRun;
  final VoidCallback onNetworkTest;
  final Widget networkResult;
  @override
  State<RootCompatibilityCard> createState()=>_RootCompatibilityCardState();
}
class _RootCompatibilityCardState extends State<RootCompatibilityCard> {
  Map<String,dynamic>? _report,_preflight;
  DateTime? _checked;
  bool _busy=false,_showGuide=false,_failed=false;

  Future<void> _inspect() async {
    if(_busy||!widget.canRun)return;
    setState((){_busy=true;_failed=false;_report=null;_checked=null;});
    try{
      final value=await widget.native.invokeMapMethod<String,dynamic>('rootCompatibilityCheck')
        .timeout(const Duration(seconds:5));
      if(!mounted)return;
      setState((){_report=value;_checked=DateTime.now();_failed=value==null;});
    }catch(_){
      if(mounted)setState(()=>_failed=true);
    }finally{
      if(mounted)setState(()=>_busy=false);
    }
  }

  Future<void> _checkRoot() async {
    if(_busy||!widget.canRun)return;
    final consent=await showDialog<bool>(context:context,builder:(context)=>AlertDialog(
      title:const Text('Проверка существующего root'),
      content:const Text('Root-менеджер может запросить разрешение на один диагностический запрос. По возможности выберите разовый доступ. Проверяются только UID, capabilities и признаки ядра. Сетевые правила, конфигурация и процессы модуля не изменяются.'),
      actions:[TextButton(onPressed:()=>Navigator.pop(context,false),child:const Text('Отмена')),
      TextButton(onPressed:()=>Navigator.pop(context,true),child:const Text('Проверить'))]));
    if(consent!=true||!mounted||_busy)return;
    setState((){_busy=true;_preflight=null;});
    try{
      final value=await widget.native.invokeMapMethod<String,dynamic>('rootPreflight',{'consent':true})
        .timeout(const Duration(seconds:20));
      if(mounted)setState(()=>_preflight=value??{'status':'unavailable'});
    }catch(_){if(mounted)setState(()=>_preflight={'status':'unavailable'});}
    finally{if(mounted)setState(()=>_busy=false);}
  }
  Widget _preflightEvidence(){
    final r=_preflight;
    if(r==null)return const SizedBox.shrink();
    String hint(Object? v)=>switch(v){'yes'=>'Подтверждено','no'=>'Нет',_=>'Не подтверждено'};
    final status=switch(r['status']){
      'checked'=>'Ответ root получен',
      'denied'=>'Root не предоставлен',
      'not_visible'=>'su не виден приложению',
      'timeout'=>'Нет ответа за 15 секунд',
      _=>'Проверка не завершилась',
    };
    return Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
      Text(status),
      for(final entry in const {'root':'Действительный UID 0','netAdmin':'CAP_NET_ADMIN','queue':'Интерфейс очередей','iptables':'iptables','ip6tables':'ip6tables','nfqueue':'NFQUEUE в конфигурации ядра','owner':'Фильтр владельца в конфигурации ядра'}.entries)
        ListTile(dense:true,contentPadding:EdgeInsets.zero,title:Text(entry.value),subtitle:Text(hint(r[entry.key]))),
      nodeNote('Это предварительная проверка. Не доказывает работу очереди, изоляцию трафика, безопасность отката или доступ к источникам. Встроенный запуск Zapret2 пока недоступен; остальные маршруты не меняются.'),
    ]);
  }
  String _hint(Object? value)=>switch(value){
    'visible'=>'Признак виден',
    'not_visible'=>'Не виден приложению',
    _=>'Не удалось проверить',
  };
  String _abi(Object? value)=>switch(value){
    'arm64-v8a'=>'ARM64',
    'armeabi-v7a'=>'ARM',
    'x86_64'=>'x86-64',
    'x86'=>'x86',
    _=>'Не подтверждена',
  };
  Widget _marker(String title,Object? value)=>ListTile(
    dense:true,contentPadding:EdgeInsets.zero,
    leading:const Icon(Icons.info_outline),
    title:Text(title),subtitle:Text(_hint(value)),
  );
  Widget _evidence(){
    final r=_report,at=_checked;
    if(r==null||at==null)return const SizedBox.shrink();
    final time=[at.hour,at.minute,at.second].map((v)=>v.toString().padLeft(2,'0')).join(':');
    final sdk=r['sdk'] is int&&r['sdk']>0?r['sdk'] as int:null;
    return Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
      nodeNote('Признаки устройства · проверено $time'),
      Text('Архитектура: ${_abi(r['abi'])}${sdk!=null?' · Android API $sdk':''}'),
      _marker('Контроллер nfqws2-ctl',r['controller']),
      _marker('Признак su',r['su']),
      _marker('Признак NFQUEUE',r['queue']),
      nodeNote('Это только видимость в области приложения, не подтверждение root, запуска модуля, поддержки ядром или доступа к источникам. Root-менеджер может скрывать эти признаки.'),
    ]);
  }
  @override Widget build(BuildContext context)=>nodeCard([
    nodeSection(Icons.admin_panel_settings_outlined,'Устройства с root / NFQWS2'),
    nodeNote('Необязательный внешний модуль · не встроен в NODE01'),
    const Text('Если у вас уже есть root и собственный nfqws2/zapret2, его можно использовать как внешний сетевой вариант. NODE01 остаётся без root.'),
    nodeButton('Проверить признаки совместимости',Icons.fact_check_outlined,
      widget.canRun&&!_busy?_inspect:null),
    if(_busy)const LinearProgressIndicator(),
    if(_failed)nodeNote('Проверка недоступна или не завершилась. Root и состояние модуля не подтверждены.'),
    _evidence(),
    nodeButton('Проверить root и ядро (разрешение)',Icons.admin_panel_settings_outlined,
      widget.canRun&&!_busy?_checkRoot:null),
    _preflightEvidence(),
    TextButton.icon(onPressed:()=>setState(()=>_showGuide=!_showGuide),
      icon:Icon(_showGuide?Icons.expand_less:Icons.expand_more),
      label:Text(_showGuide?'Скрыть подсказку':'Как проверить внешний модуль')),
    if(_showGuide)...[
      const Text('1. Только если модуль уже установлен, откройте его собственный интерфейс в вашем root-менеджере. NODE01 не устанавливает и не запускает его.'),
      const SizedBox(height:8),
      const Text('2. Убедитесь, что вы знаете текущий режим, его влияние на другие приложения и способ вернуть исходное состояние. Управляйте модулем только там, не меняйте настройки вслепую.'),
      const SizedBox(height:8),
      const Text('3. Вернитесь сюда после вашего ручного изменения. Сравните проверку обычной сети и ручные замеры P2P A/B на одинаковом разрешённом материале.'),
      nodeNote('Откат выполняется в вашем root-менеджере. NODE01 не меняет firewall и не управляет чужим модулем. Проверка root выше выполняет только фиксированный диагностический запрос после подтверждения.'),
    ],
    nodeButton('Проверить текущую сеть после ручной настройки',Icons.network_check,
      widget.canRun&&!_busy?widget.onNetworkTest:null),
    nodeNote('Проверяется текущая сеть, не статус NFQWS2.'),
    widget.networkResult,
  ]);
}
