import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'components.dart';

/// Hand-off for owners who already manage an external rooted network module.
/// No auto-detection, root grant, process execution, configuration or install.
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
  Map<String,dynamic>? _report;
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
    TextButton.icon(onPressed:()=>setState(()=>_showGuide=!_showGuide),
      icon:Icon(_showGuide?Icons.expand_less:Icons.expand_more),
      label:Text(_showGuide?'Скрыть подсказку':'Как проверить внешний модуль')),
    if(_showGuide)...[
      const Text('1. Только если модуль уже установлен, откройте его собственный интерфейс в вашем root-менеджере. NODE01 не устанавливает и не запускает его.'),
      const SizedBox(height:8),
      const Text('2. Убедитесь, что вы знаете текущий режим, его влияние на другие приложения и способ вернуть исходное состояние. Управляйте модулем только там, не меняйте настройки вслепую.'),
      const SizedBox(height:8),
      const Text('3. Вернитесь сюда после вашего ручного изменения. Сравните проверку обычной сети и ручные замеры P2P A/B на одинаковом разрешённом материале.'),
      nodeNote('Откат выполняется в вашем root-менеджере. NODE01 не выдаёт разрешения, не запускает су-команды, не меняет firewall и не управляет чужим модулем.'),
    ],
    nodeButton('Проверить текущую сеть после ручной настройки',Icons.network_check,
      widget.canRun&&!_busy?widget.onNetworkTest:null),
    nodeNote('Проверяется текущая сеть, не статус NFQWS2.'),
    widget.networkResult,
  ]);
}
