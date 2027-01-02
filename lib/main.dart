import 'dart:async';
import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'domain.dart';
import 'starter_pack.dart';
import 'telemetry_view.dart';
import 'palette.dart';
import 'ui/components.dart';
import 'ui/station.dart';
import 'ui/cinema_status.dart';
import 'viewing_check.dart';
import 'ui/viewing_check.dart';
import 'ui/after_update.dart';
import 'ui/node_mark.dart';
import 'ui/source_picker.dart';
import 'ui/source_dns.dart';
import 'ui/pulse.dart';
import 'ui/dot_card.dart';
import 'ui/oled_monitor.dart';
import 'ui/github_report.dart';
import 'ui/personal_media.dart';
import 'ui/drop_queue.dart';
import 'ui/torrent_cinema.dart';
import 'ui/online_cinema.dart';
import 'ui/cinema_embedding.dart';
import 'ui/panel_qr.dart';
import 'setup_journey.dart';
import 'ui/setup_journey.dart';
import 'ui/network_routes.dart';
import 'ui/remote_pad.dart';
import 'omni_navigation.dart';
import 'ui/tv_toolkit_card.dart';
import 'dashboard_refresh.dart';

typedef DashboardAction = ({String label, IconData icon, VoidCallback press});

// Parent correlation lives only in the asynchronous user action.
const _traceZone = #node01ActionTrace;
class TracedMethodChannel extends MethodChannel {
  const TracedMethodChannel(super.name);
  @override
  Future<T?> invokeMethod<T>(String method, [dynamic arguments]) {
    final parent = Zone.current[_traceZone];
    if (parent is int && parent > 0 && !method.startsWith('trace') &&
        (arguments == null || arguments is Map)) {
      arguments = <Object?, Object?>{if (arguments is Map) ...arguments, '_traceParent': parent};
    }
    return super.invokeMethod<T>(method, arguments);
  }
}
const native = TracedMethodChannel('homecinema/android');
void main() => runApp(const HomeCinema());

// Changes even when a temporary route has already popped by the time an
// outstanding preference write completes. No listeners, timers or rebuilds.
class _RouteHistory extends NavigatorObserver {
  int epoch = 0;
  @override
  void didChangeTop(Route<dynamic> topRoute, Route<dynamic>? previousTopRoute) {
    epoch++;
  }
}

class HomeCinema extends StatelessWidget {
  const HomeCinema({super.key});
  @override
  Widget build(BuildContext context) {
    final routes = _RouteHistory();
    return MaterialApp(
    title: 'NODE01',
    debugShowCheckedModeBanner: false,
    theme: ThemeData(
      useMaterial3: true,
      fontFamily: 'Onest',
      brightness: Brightness.dark,
      colorScheme: const ColorScheme.dark(
        primary: accent,
        onPrimary: bg,
        surface: surface,
        onSurface: ink,
        secondary: cyan,
        onSecondary: bg,
      ),
      scaffoldBackgroundColor: bg,
      dividerTheme: const DividerThemeData(color: edge, space: 24),
      textTheme: const TextTheme(
        titleLarge: TextStyle(fontWeight: FontWeight.w700, letterSpacing: -.4),
        bodyMedium: TextStyle(height: 1.3),
      ),
      cardTheme: CardThemeData(
        elevation: 0,
        color: surface,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(22)),
      ),
      splashFactory: InkRipple.splashFactory,
      inputDecorationTheme: InputDecorationTheme(
        filled: true,
        fillColor: bg,
        border: OutlineInputBorder(
          borderRadius: BorderRadius.circular(14),
          borderSide: BorderSide.none,
        ),
      ),
      filledButtonTheme: FilledButtonThemeData(
        style: FilledButton.styleFrom(
          minimumSize: const Size(0, 51),
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(15),
          ),
          textStyle: const TextStyle(fontWeight: FontWeight.w700, fontSize: 15, fontFamily:'Onest'),
        ),
      ),
      navigationBarTheme: NavigationBarThemeData(
        backgroundColor: navigationSurface,
        indicatorColor: accent.withValues(alpha: .16),
        labelTextStyle: WidgetStateProperty.resolveWith(
          (s) => TextStyle(fontSize: 11.5, fontWeight: s.contains(WidgetState.selected) ? FontWeight.w700 : FontWeight.w500,
              color: s.contains(WidgetState.selected) ? accent : dim),
        ),
        elevation: 0,
        iconTheme: WidgetStateProperty.resolveWith(
          (s) => IconThemeData(
            color: s.contains(WidgetState.selected) ? accent : dim,
          ),
        ),
      ),
    ),
    navigatorObservers: [routes],
    home: Dashboard._observed(routes),
    );
  }
}

class Dashboard extends StatefulWidget {
  const Dashboard({super.key}) : _routes = null;
  const Dashboard._observed(this._routes);
  final _RouteHistory? _routes;
  // Include observer identity: rebuilding the app shell cannot accidentally
  // match an epoch recorded on a previous Navigator configuration.
  (_RouteHistory?, int) get _routeStamp => (_routes, _routes?.epoch ?? 0);
  @override
  State<Dashboard> createState() => _DashboardState();
}

enum _MediaDestination { library, playback }

class _DashboardState extends State<Dashboard> with WidgetsBindingObserver {
  final OmniNavigation navigation = OmniNavigation();
  static const _rootTabs=[OmniTab.cinema,OmniTab.television,OmniTab.streams,OmniTab.settings];
  final _cinemaQuery=TextEditingController(),_cinemaYear=TextEditingController();
  final _cinemaFocus=FocusNode();
  CinemaMode _preferredCinemaMode=CinemaMode.online,_cinemaMode=CinemaMode.online;
  int _cinemaVisit=0;
  String _cinemaYearTitle='';
  void _cinemaTitleEdited(){final title=_cinemaQuery.text.trim();if(title!=_cinemaYearTitle){_cinemaYearTitle=title;_cinemaYear.clear();}}
  final PageStorageBucket navigationStorage=PageStorageBucket();
  // ExpansionTile stores a bool in its closest PageStorage; the ListView
  // stores a double under its PageStorageKey. Separate descendant storage so
  // an unkeyed tile cannot read the scroll offset as its expanded state.
  final Map<OmniPage,PageStorageBucket> navigationContentStorage={};
  final Map<OmniPage,ScrollController> navigationScroll={};
  ScrollController scrollForPage(OmniPage page)=>navigationScroll.putIfAbsent(page,
    ()=>ScrollController(initialScrollOffset:navigation.scrollFor(page)));
  void saveNavigation(){native.invokeMethod('saveNavigation',navigation.snapshot()).catchError((_)=>null);}
  OmniPage get currentPage => navigation.current;
  bool get catalogOpen => currentPage == OmniPage.catalog;
  String? pendingNoticeRoute;
  bool loading = true, mask = true, stateFresh = false, metricsFresh = false;
  String operation = '';
  bool adbInstalling = false, cancelBatch = false;
  Json config = defaults();
  Map state = {};
  Map metrics = {};
  final LoadHistory loadHistory = LoadHistory();
  final Stopwatch sampleClock = Stopwatch()..start();
  final ValueNotifier<int> monitorRevision = ValueNotifier(0);
  bool reduceMotion = false, lockMetrics = false, oledAwake = false;
  bool oledMonitorOpen = false, oledDimmed = false;
  int oledRequest = 0;
  bool get motion => !reduceMotion && !MediaQuery.disableAnimationsOf(context);

  int toolkitVisit = 0;
  bool toolkitCovered = false;
  String? toolkitConnectionId, toolkitFileTarget;
  String? sameNameNote(Json tv) {
    final names=tvs.where((x)=>x['name']==tv['name']).toList(growable:false);
    if(names.length<2)return null;
    final n=names.indexWhere((x)=>x['id']==tv['id']);
    return n<0?null:'Запись ${n+1} из ${names.length} с таким именем';
  }
  void closeToolkit() {
    if (!tvToolkitEnabled) return;
    toolkitVisit++;
    state.remove('toolkit');
    state.remove('toolkitSourceCount');
    unawaited(native.invokeMethod<void>('toolkitClose').catchError((_) {}));
  }
  Future<void> toolkitRoute(Future<void> Function() open) async {
    if (operation.isNotEmpty || !foreground || toolkitCovered) return;
    toolkitCovered = true;
    closeToolkit();
    try { await open(); } finally {
      toolkitCovered = false;
      if (mounted && foreground && currentPage == OmniPage.televisions) {
        render();
        unawaited(refresh());
      }
    }
  }
  final List<Json> tvs = [];
  String? _selectedTvId;
  int _selectionEpoch = 0;
  String? get selectedTvId => _selectedTvId;
  set selectedTvId(String? value) {
    if (_selectedTvId == value) return;
    _selectedTvId = value;
    _selectionEpoch++;
  }

  _MediaDestination? _pendingMedia;
  int _pendingScope = 0;
  (_RouteHistory?, int)? _pendingRouteEpoch;
  int _mediaEpoch = 0;
  void _cancelMediaNavigation() {
    _mediaEpoch++;
    _pendingMedia = null;
  }
  bool allTvDefaults = true;
  Json? get selectedTv {
    for (final tv in tvs) {
      if (tv['id'] == selectedTvId) return tv;
    }
    return tvs.length==1 ? tvs.single : null;
  }
  String? get extensionTvId => allTvDefaults ? null : selectedTv?['id'] as String?;
  Future<void> persistDeviceScope() async {
    // Selection is UI state, deliberately separate from the TV profile.
    try {
      await save('deviceScope', {
        'id': selectedTv?['id'], 'global': allTvDefaults,
      });
    } catch (_) {
      // Keep the current on-screen choice even if local storage is unavailable.
    }
  }

  Future<void> chooseTelevision({bool forExtensions = false, VoidCallback? onPicked,bool rememberCinemaOrigin=false}) async {
    if (operation.isNotEmpty) return;
    final selected = selectedTv?['id'];
    final pick = await showModalBottomSheet<String>(
      context: context,
      useSafeArea: true,
      isScrollControlled: true,
      builder: (ctx) => FractionallySizedBox(
        heightFactor: .78,
        child: Padding(
          padding: const EdgeInsets.fromLTRB(20, 12, 20, 16),
          child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
            Center(child: Container(width: 32, height: 4,
              decoration: BoxDecoration(color: edge, borderRadius: BorderRadius.circular(2)))),
            const SizedBox(height: 14),
            Row(children: [
              Expanded(child: nodeTitle('Выбрать телевизор')),
              IconButton(tooltip: 'Закрыть', icon: const Icon(Icons.close),
                onPressed: () => Navigator.pop(ctx)),
            ]),
            nodeNote(forExtensions ? 'Изменения только для выбранного ТВ.' : 'Управление одним телевизором.'),
            const SizedBox(height: 8),
            Expanded(child: ListView.separated(
              itemCount: tvs.length,
              separatorBuilder: (context, index) => const SizedBox(height: 6),
              itemBuilder: (_, i) {
                final item = tvs[i];
                final id = item['id'] as String;
                final chosen = id == selected;
                return Material(
                  color: chosen ? cardHighlight : surface,
                  borderRadius: BorderRadius.circular(16),
                  child: ListTile(
                    leading: Icon(Icons.tv, color: tvRecentlyConnected(id) ? successColor : dim),
                    title: Text(item['name'].toString()),
                    subtitle: Text(tvToolkitEnabled&&sameNameNote(item)!=null?
                      '${sameNameNote(item)} · ${tvReplyTitle(item)}':tvReplyTitle(item)),
                    trailing: chosen ? const Icon(Icons.check_circle, color: accent) : null,
                    selected: chosen,
                    onTap: () => Navigator.pop(ctx, id),
                  ),
                );
              },
            )),
            const SizedBox(height: 8),
            FilledButton.icon(
              onPressed: () => Navigator.pop(ctx, '__add__'),
              icon: const Icon(Icons.add), label: const Text('Добавить телевизор')),
          ]),
        ),
      ),
    );
    if (!mounted || pick == null) return;
    if (pick == '__add__') {
      openPage(OmniPage.televisions,rememberOrigin:rememberCinemaOrigin&&currentPage==OmniPage.cinema);
      await run('Ищем ТВ…', discover);
      return;
    }
    setState(() {
      if (tvToolkitEnabled && selectedTvId != pick && currentPage == OmniPage.televisions) {toolkitConnectionId=null;closeToolkit();}
      selectedTvId = pick;
      if (forExtensions) allTvDefaults = false;
    });
    onPicked?.call();
    await persistDeviceScope();
    if (tvToolkitEnabled && mounted && foreground && currentPage == OmniPage.televisions) unawaited(refresh());
  }

  Widget extensionScopePicker() {
    final tv = selectedTv;
    if (tv == null) return const SizedBox.shrink();
    return nodeCard([
      nodeLabel('Область настроек'),
      Wrap(spacing: 8, runSpacing: 6, children: [
        ChoiceChip(
          key: const ValueKey('extensions-global'),
          label: const Text('Все ТВ'), selected: allTvDefaults,
          onSelected: operation.isEmpty ? (_) {
            setState(() => allTvDefaults = true);
            unawaited(persistDeviceScope());
          } : null,
        ),
        ChoiceChip(
          key: const ValueKey('extensions-device'),
          label: Text(tv['name'].toString()), selected: !allTvDefaults,
          onSelected: operation.isEmpty ? (_) {
            setState(() => allTvDefaults = false);
            unawaited(persistDeviceScope());
          } : null,
        ),
      ]),
      if (tvs.length > 1)
        TextButton.icon(
          key: const ValueKey('extension-scope'),
          onPressed: operation.isEmpty ? () => chooseTelevision(forExtensions: true) : null,
          icon: const Icon(Icons.swap_horiz), label: const Text('Выбрать другой ТВ')),
    ]);
  }

  bool tvRecentlyConnected(String id) {
    final age=state['seen.$id'];
    if(tvClientChecks[id]?['status']=='absent')return false;
    return stateFresh && running && state['linked.$id']==true && age is int && age>=0 && age<=150;
  }
  final Map<String, String> adbChecks = {};
  // A manual, authenticated ADB observation. Do not infer installation state
  // from the linked profile, a previous deployment, or the availability of a port.
  final Map<String, Map> tvClientChecks = {};
  int get recentTvs => tvs.where((tv) => tvRecentlyConnected(tv['id'])).length;
  bool managedParser = false;
  Timer? timer, metricsTimer;
  bool metricsCollecting=false;
  int metricsViewEpoch=0;
  DateTime? lastMonitorSample;
  bool foreground = true, refreshing = false, refreshPending = false;
  int visibilityEpoch=0;
  List get plugins => config['plugins'];
  bool get running => state['ready'] == true;
  bool get serverActive => running || state['active'] == true;
  bool get parserChanged => managedParser != (config['managedParser'] == true);
  bool get downloadingUpdate => operation.startsWith('Скачиваем и проверяем APK');
  String get headline => stateFresh ? serverHeadline(state) : 'Нет свежих данных';
  Future<String> load(String k) async =>
      await native.invokeMethod<String>('load', {'key': k}) ?? '';
  Future<void> save(String k, dynamic value) =>
      native.invokeMethod('save', {'key': k, 'value': jsonEncode(value)});
  @override
  void initState() {
    super.initState();
    _cinemaQuery.addListener(_cinemaTitleEdited);
    WidgetsBinding.instance.addObserver(this);
    native.setMethodCallHandler((call) async {
      if(call.method!='notificationRoute'||call.arguments is! String||!mounted)return false;
      if(loading){pendingNoticeRoute=call.arguments as String;return true;}
      return openNoticeRoute(call.arguments);
    });
    init();
  }

  void render() {
    if (mounted) setState(() {});
  }

  Future<void> init() async {
    try {
      final json = await load('config');
      if (json.isNotEmpty) {
        config = ownedProfile(jsonDecode(json));
        if (jsonEncode(config) != json) await save('config', config);
      } else {
        await save('config', config);
      }
      fields();
      reduceMotion = await load('reduceMotion') == 'true';
      lockMetrics = await load('lockMetrics') == 'true';
      final saved = await load('tvs');
      if (saved.isNotEmpty) {
        tvs.addAll((jsonDecode(saved) as List).cast<Json>());
      }
      try {
        final scope = await load('deviceScope');
        if (scope.isNotEmpty) {
          final value = jsonDecode(scope);
          if (value is Map) {
            final id = value['id'];
            if (id is String && tvs.any((tv) => tv['id'] == id)) selectedTvId = id;
            allTvDefaults = value['global'] != false;
            if (selectedTvId == null) allTvDefaults = true;
          }
        }
      } catch (_) {
        // A malformed old UI preference must not prevent application startup.
      }
      try{
        final route=await load('navigationRoute');
        if(route.isNotEmpty)navigation.restore(jsonDecode(route));
      }catch(_){navigation.restore(null);}
      try{
        final raw=await load('cinemaMode');Object? saved=raw;
        try{saved=jsonDecode(raw);}catch(_){}
        _preferredCinemaMode=saved=='torrent'?CinemaMode.torrent:CinemaMode.online;
      }catch(_){}
      await readNoticeRoute();
      await refresh();
      _cinemaMode=_initialCinemaMode();
      scheduleRefresh();
    } catch (_) {
      message('Не удалось прочитать данные приложения');
    }
    loading = false;
    if(pendingNoticeRoute!=null){openNoticeRoute(pendingNoticeRoute);pendingNoticeRoute=null;}
    render();
  }

  bool openNoticeRoute(Object? raw){
    final page=omniPageForKey(raw);
    if(page==null||![OmniPage.cinema,OmniPage.station,OmniPage.sources,OmniPage.televisions,OmniPage.browser].contains(page))return false;
    // A notification navigates only; it never starts a module or issues a TV command.
    openPage(page);return true;
  }

  Future<void> readNoticeRoute()async{
    try{
      final route=await native.invokeMethod<String>('consumeNotificationRoute');
      if(!mounted||route==null)return;
      if(loading){pendingNoticeRoute=route;}else{openNoticeRoute(route);}
    }catch(_){}
  }

  void afterNavigation(OmniPage previous) {
    if (previous == currentPage) return;
    _cancelMediaNavigation();
    if(previous==OmniPage.cinema||currentPage==OmniPage.cinema){
      _cinemaVisit++;
      if(previous==OmniPage.cinema){_cinemaFocus.unfocus();}
      if(currentPage==OmniPage.cinema){setState(()=>_cinemaMode=_initialCinemaMode());}
    }
    if(tvToolkitEnabled && previous==OmniPage.files)toolkitFileTarget=null;
    if (tvToolkitEnabled && previous == OmniPage.televisions) {toolkitConnectionId=null;closeToolkit();}
    native.invokeMethod('tracePage', {'page': currentPage.traceCode, 'detail': currentPage.index + 1})
        .catchError((_) => null);
    saveNavigation();
    metricsViewEpoch++;
    scheduleMetrics();
    // One trailing sample when a monitor entry races an in-flight state call.
    // No additional recurring timer; old values are never presented as fresh.
    if(currentPage.needsMetrics&&!previous.needsMetrics){
      setState(()=>metricsFresh=false);
      if(refreshing){refreshPending=true;return;}
    }
    unawaited(refresh());
  }

  void selectPage(int index) {
    final previous = currentPage;
    setState(() => navigation.select(_rootTabs[index]));
    afterNavigation(previous);
    if(previous!=OmniPage.cinema&&currentPage==OmniPage.cinema){_focusCinema();}
  }

  void openPage(OmniPage next, {bool rememberOrigin = false}) {
    final previous = currentPage;
    setState(() => navigation.open(next, rememberOrigin: rememberOrigin));
    afterNavigation(previous);
  }

  void backPage() {
    if(tvToolkitEnabled&&currentPage==OmniPage.televisions&&toolkitConnectionId!=null){
      setState(()=>toolkitConnectionId=null);unawaited(refresh());return;
    }
    if (navigation.backTarget == null) return;
    final previous = currentPage;
    setState(() { navigation.back(); });
    afterNavigation(previous);
  }

  void fields() {
    managedParser = config['managedParser'] == true;
  }

  void scheduleRefresh() {
    timer?.cancel();
    scheduleMetrics();
    if (!mounted || !foreground) return;
    timer = Timer.periodic(
      Duration(seconds: adbInstalling ? 1 : 15),
      (_) => refresh(queueIfBusy:false),
    );
  }

  void scheduleMetrics() {
    metricsTimer?.cancel();
    if (!mounted || !foreground || !currentPage.needsMetrics) return;
    final interval=oledMonitorOpen?15:3;
    metricsTimer=Timer.periodic(Duration(seconds:interval),
      (_) => unawaited(collectMonitorMetrics()));
  }

  Future<void> collectMonitorMetrics() async {
    if(!mounted||!foreground||!currentPage.needsMetrics||metricsCollecting)return;
    metricsCollecting=true;
    final epoch=visibilityEpoch,viewEpoch=metricsViewEpoch;
    bool current()=>mounted&&foreground&&currentPage.needsMetrics
      &&epoch==visibilityEpoch&&viewEpoch==metricsViewEpoch;
    try {
      final raw=await native.invokeMethod('metrics');
      if(!current())return;
      if(raw is! Map||raw.isEmpty)throw const FormatException('Показатели недоступны');
      final sample=Map.of(raw);
      final ts=sample['sampleMs'];
      final appended=loadHistory.add(ts is int?ts:sampleClock.elapsedMilliseconds,sample);
      if(!metricsFresh||!dashboardDataEqual(metrics,sample)||appended){
        metrics=sample;metricsFresh=true;lastMonitorSample=DateTime.now();
        monitorRevision.value++;render();
      }
    }catch(_){
      if(current()&&metricsFresh){metricsFresh=false;monitorRevision.value++;render();}
    }finally{metricsCollecting=false;}
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState lifecycle) {
    final visible=lifecycle==AppLifecycleState.resumed;
    if(foreground==visible)return; // inactive → paused is one visibility loss
    foreground=visible;
    visibilityEpoch++;
    if(!foreground){
      _cancelMediaNavigation();
      refreshPending=false;
      stateFresh=false;
      metricsFresh=false;
      if(oledMonitorOpen){
        oledAwake=false;
        oledDimmed=false;
        monitorRevision.value++;
        unawaited(setOledAwake(false));
      }
    }
    scheduleRefresh();
    if(foreground) {
      render(); // do not briefly present the old snapshot as current
      if(oledMonitorOpen)unawaited(setOledAwake(false));
      unawaited(refresh());
      unawaited(readNoticeRoute());
      // Native gate consumes a real successful external Prowlarr launch.
      // Normal resume performs no Prowlarr API call and no second state read.
      unawaited(refreshSources(onlyIfReturned:true));
    }
  }

  Future<void> refreshSources({bool onlyIfReturned=false}) async {
    try {
      final checked=await native.invokeMethod<bool>('checkSources',{'onlyIfReturned':onlyIfReturned});
      if(!onlyIfReturned||checked==true) await refresh();
    } catch (_) {
      // The server can be stopped while the app is in the background.
    }
  }

  Future<void> starterSource() async {
    final status = await native.invokeMethod<String>('starterSource');
    await refresh();
    message(status ?? 'Проверка завершена. Состояние источников в каталоге.');
  }

  Future<void> chooseSource({bool Function()? stillCurrent}) async {
    bool scopeValid()=>stillCurrent?.call()??true;
    final tlsVisit=visibilityEpoch,tlsSelectionEpoch=_selectionEpoch,tlsPageEpoch=metricsViewEpoch;
    bool tlsCurrent()=>mounted&&foreground&&scopeValid()&&visibilityEpoch==tlsVisit&&
        _selectionEpoch==tlsSelectionEpoch&&metricsViewEpoch==tlsPageEpoch;
    if(!mounted || !scopeValid())return;
    String? raw;
    try {
      raw = await native.invokeMethod<String>('sourceCatalog');
    } on PlatformException catch (e) {
      if (!mounted || !scopeValid()) return;
      message(e.message ?? 'Не удалось загрузить каталог источников. Повторите проверку.');
      return;
    }
    if (!mounted || !scopeValid()) return;
    final rows = (jsonDecode(raw ?? '[]') as List).cast<Map>();
    final selected = await showDialog<String>(
      context: context,
      builder: (ctx) => SourcePicker(rows: rows),
    );
    if (!mounted || !scopeValid() || selected == null) return;
    if (selected == '__advanced__') {
      await openSources(stillCurrent:stillCurrent);
      return;
    }
    final selectedRow = rows.firstWhere((row) => row['id'] == selected, orElse: () => {});
    final reserveSelection = selectedRow['reserveSelection'];
    final reserveId = selectedRow['reserveSourceId'];
    if (selectedRow['installed'] == true && reserveSelection is String && reserveId is int) {
      final approved = await confirm('Проверить резервный адрес?',
        'Проверим обычное соединение выбранного источника. Только при подтверждённом сетевом сбое проверим один резервный адрес из каталога и тест Prowlarr с настройками по умолчанию. Источник не будет изменён. Подтвердите, что вам разрешён доступ.',
        'Проверить');
      if (!mounted || !scopeValid() || !approved) return;
      try {
        final result = await native.invokeMapMethod<String,dynamic>('diagnoseSavedAlternate', {
          'sourceId':reserveId,'selection':reserveSelection,'confirmed':true})??const <String,dynamic>{};
        if (!mounted || !scopeValid()) return;
        if (result['tested'] == true && result['address'] is String) {
          final address=result['address'] as String;
          final proceed=await showDialog<bool>(context:context,builder:(ctx)=>AlertDialog(
            title:const Text('Резервный адрес проверен'),
            content:SingleChildScrollView(child:Column(mainAxisSize:MainAxisSize.min,crossAxisAlignment:CrossAxisAlignment.start,children:[
              Text(result['message']?.toString()??'Проверка выполнена.'),
              const SizedBox(height:12),SelectableText(address),
              TextButton.icon(onPressed:()async{
                await Clipboard.setData(ClipboardData(text:address));
                if(ctx.mounted)ScaffoldMessenger.maybeOf(ctx)?.showSnackBar(const SnackBar(content:Text('Адрес скопирован')));
              },icon:const Icon(Icons.copy_outlined),label:const Text('Скопировать адрес')),
              const SizedBox(height:8),
              Text('В Prowlarr откройте «${selectedRow['name']}», выберите этот адрес и нажмите Test, затем Save. Остальные настройки останутся под вашим контролем.'),
            ])),
            actions:[
              TextButton(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
              FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:const Text('Открыть Prowlarr')),
            ],
          ));
          if(proceed==true && mounted && scopeValid())await openSources(stillCurrent:stillCurrent);
        } else {
          message(result['message']?.toString()??'Проверка не подтверждена.');
        }
      } on PlatformException catch(e) {
        if(mounted && scopeValid())message(e.message??'Резервный адрес не подтверждён.');
      }
      return;
    }
    final tls=SavedAlternateTls.fromRow(selectedRow);
    if(tls!=null){
      if(!tlsCurrent())return;
      bool consentClosed=false;
      final approved=await showDialog<bool>(context:context,builder:(ctx){
        void close(bool value){
          if(consentClosed||ModalRoute.of(ctx)?.isCurrent!=true)return;
          consentClosed=true;
          Navigator.pop(ctx,value);
        }
        return AlertDialog(
          title:const Text('Проверить адрес резерва?'),
          content:SingleChildScrollView(child:Text(
            'Основной адрес: ${tls.primaryHost}\nРезервный адрес: ${tls.alternateHost}\n\n'
            'Проверим только TLS-соединение без названия фильма, без HTTP-запросов и без поиска. Настройки источника не изменятся. Подтвердите, что вам разрешён доступ к этим адресам.',
          )),
          actions:[
            TextButton(onPressed:()=>close(false),child:const Text('Отмена')),
            FilledButton(onPressed:()=>close(true),child:const Text('Проверить TLS')),
          ],
        );
      });
      if(approved!=true||!tlsCurrent())return;
      Map<String,dynamic>? result;
      try{
        result=await native.invokeMapMethod<String,dynamic>('diagnoseSavedAlternate',{
          'sourceId':tls.sourceId,'selection':tls.selection,'confirmed':true});
      } on PlatformException {
        // A failed call does not confirm the reserve address.
        result=null;
      }
      if(!mounted||!tlsCurrent())return;
      final responded=result?['addressResponded']==true&&result?['tested']==false&&
          result?['searchVerified']==false&&result?['alternateSearchSupported']==false;
      bool resultClosed=false;
      final other=await showDialog<bool>(context:context,builder:(ctx){
        void close(bool value){
          if(resultClosed||ModalRoute.of(ctx)?.isCurrent!=true)return;
          resultClosed=true;
          Navigator.pop(ctx,value);
        }
        return AlertDialog(
          title:Text(responded?'Адрес отвечает. Поиск через него недоступен':'Ответ адреса не подтверждён'),
          content:const Text('Проверка TLS не подтверждает доступ к поиску. Настройки не изменены. Можно выбрать другой разрешённый источник.'),
          actions:[
            TextButton(onPressed:()=>close(false),child:const Text('Закрыть')),
            FilledButton(onPressed:()=>close(true),child:const Text('Выбрать другой источник')),
          ],
        );
      });
      if(other==true&&tlsCurrent())await chooseSource(stillCurrent:tlsCurrent);
      return;
    }
    final selection = selectedRow['connectionSelection'];
    if (selection is String) {
      final action=await showDialog<String>(
        context:context,builder:(ctx)=>AlertDialog(
          title:const Text('Проверить или добавить источник?'),
          content:SingleChildScrollView(child:Text(
            '«${selectedRow['name']}». Только для источника, к которому у вас разрешён доступ. Ничего скачивать не будем.\n\n'
            'Только проверить: одна обычная проверка через Prowlarr. Источник не сохраняется, сеть не меняется.\n\n'
            'Проверить и добавить: начнём с обычного подключения, при DNS-сбое проверим адрес через Cloudflare и при необходимости Google, при обрыве TLS сравним встроенные варианты. При необходимости проверим один резервный HTTPS-адрес из каталога. Сохраним только после успешной проверки Prowlarr.',
          )),
          actions:[
            TextButton(onPressed:()=>Navigator.pop(ctx),child:const Text('Отмена')),
            OutlinedButton(onPressed:()=>Navigator.pop(ctx,'test'),child:const Text('Только проверить')),
            FilledButton(onPressed:()=>Navigator.pop(ctx,'add'),child:const Text('Проверить и добавить')),
          ],
        ),
      );
      if (!mounted || !scopeValid() || !foreground || action==null) return;
      if(action=='test'){
        final visit=visibilityEpoch;
        operation='Проверяем источник…';
        render();
        try{
          final result=await native.invokeMapMethod<String,dynamic>('testSourceDraft',{'id':selected,'selection':selection,'confirmed':true});
          if(!mounted || !scopeValid()||!foreground||visit!=visibilityEpoch)return;
          final tested=result?['tested']==true;
          final detail=result?['message']?.toString()??'Результат не подтверждён. Источник не сохранён.';
          if(tested){
            final advanced=await confirm('Источник прошёл проверку',detail,'Открыть Prowlarr');
            if(advanced&&mounted && scopeValid()&&foreground)await openSources(stillCurrent:stillCurrent);
          }else{
            final action=await showDialog<String>(context:context,builder:(ctx)=>AlertDialog(
              title:const Text('Источник не прошёл проверку'),
              content:SingleChildScrollView(child:Text('$detail\n\nСравнение DNS проверит только адресные ответы Android и Linux. Поиска и изменения настроек не будет.')),
              actions:[
                TextButton(onPressed:()=>Navigator.pop(ctx),child:const Text('Закрыть')),
                TextButton(onPressed:()=>Navigator.pop(ctx,'prowlarr'),child:const Text('Открыть Prowlarr')),
                if(result?['testDispatched']==true&&result?['draftFailureCategory']!='stale')FilledButton(onPressed:()=>Navigator.pop(ctx,'dns'),child:const Text('Сравнить DNS')),
              ],
            ));
            if(!mounted || !scopeValid()||!foreground||visibilityEpoch!=visit)return;
            if(action=='prowlarr')await openSources(stillCurrent:stillCurrent);
            if(action=='dns'){
              final epoch=await native.invokeMethod<int>('networkRouteStamp')??0;
              if(!mounted || !scopeValid()||!foreground||visibilityEpoch!=visit||epoch==0)return;
              operation='Сравниваем DNS…';render();
              final report=await native.invokeMapMethod<String,dynamic>('compareSourceDns',{
                'id':selected,'selection':selection,'networkEpoch':epoch,'confirmed':true});
              final after=await native.invokeMethod<int>('networkRouteStamp')??0;
              if(mounted && scopeValid()&&foreground&&visibilityEpoch==visit&&epoch==after){
                await showSourceDnsReport(context,report??{'valid':false,'summary':'Результат не подтверждён.'});
              }
            }
          }
        }on PlatformException catch(e){
          if(mounted && scopeValid())message(e.message??'Не удалось проверить черновик. Источник не сохранён.');
        }
        return;
      }
      if(action!='add')return;
      try {
        final result = await native.invokeMapMethod<String,dynamic>('autoAddSource', {'id':selected,'selection':selection,'confirmed':true});
        await refresh();
        if (!mounted || !scopeValid()) return;
        final detail = result?['message']?.toString() ?? 'Результат проверки не получен.';
        if (result?['added'] == true) {
          message(detail);
        } else {
          final advanced = await confirm('Источник не подключён',detail,'Открыть настройки');
          if (mounted && scopeValid()&&advanced) await openSources(stillCurrent:stillCurrent);
        }
      } on PlatformException catch (e) {
        if (mounted && scopeValid()) message(e.message ?? 'Не удалось завершить проверку источника.');
      }
      return;
    }
    try {
      await native.invokeMethod('addSource', {'id': selected});
      await refresh();
      if(!mounted || !scopeValid())return;
      message('Источник проверен и добавлен. Можно проверить поиск.');
    } on PlatformException catch (e) {
      if (!mounted || !scopeValid()) return;
      final advanced = await confirm(
        'Источник не подключён',
        e.message ?? 'Нужна дополнительная настройка.',
        'Открыть настройки',
      );
      if (mounted && scopeValid()&&advanced) await openSources(stillCurrent:stillCurrent);
    }
  }

  Future<void> runDoctor() async {
    await native.invokeMethod('checkSources');
    await refresh();
    if (stateFresh && state['parserReady'] == true &&
        (state['indexersEnabled'] as int? ?? -1) > 0) {
      await native.invokeMethod<String>('testSearch', {
        'query': 'Big Buck Bunny',
      });
      await refresh();
    }
    if (!mounted) return;
    final checks = stateFresh
        ? diagnosisRows(state, config, tvs.length, recentTvs)
        : [healthRow('Состояние NODE01', 'warn', 'Не удалось прочитать свежие данные. Повторите проверку.')];
    final report = await native.invokeMethod<String>('diagnostics') ?? '';
    if (!mounted) return;
    final action = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Проверка NODE01'),
        content: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              for (final row in checks)
                ListTile(
                  dense: true,
                  contentPadding: EdgeInsets.zero,
                  leading: Icon(
                    statusIcon(row['level']),
                    color: statusColor(row['level']),
                  ),
                  title: Text(row['name'] as String),
                  subtitle: Text(row['detail'] as String),
                ),
            ],
          ),
        ),
        actions: [
          if (stateFresh && running && config['managedParser'] == true &&
              state['parserReady'] == true && (state['indexersEnabled'] as int? ?? -1) <= 0)
            TextButton(onPressed: () => Navigator.pop(ctx, 'sources'),
              child: const Text('Выбрать источники')),
          if (stateFresh && running && state['onlineReady'] != true && state['onlineProbeBusy'] != true)
            TextButton(onPressed: () => Navigator.pop(ctx, 'online'),
              child: const Text('Включить онлайн')),
          TextButton(
            onPressed: () async {
              await Clipboard.setData(ClipboardData(text: report));
              if (ctx.mounted) Navigator.pop(ctx);
              message('Отчёт скопирован без адресов и ключей.');
            },
            child: const Text('Копировать отчёт'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text('Закрыть'),
          ),
        ],
      ),
    );
    if (!mounted) return;
    if (action == 'sources') await chooseSource();
    if (action == 'online') await startOnline();
  }

  Future<void> openSources({bool proxy = false,bool enableDisabled = false,bool Function()? stillCurrent}) async {
    bool scopeValid()=>stillCurrent?.call()??true;
    if(!mounted || !scopeValid())return;
    final method = proxy ? 'openParserProxy' : 'openParser';
    final pass = await native.invokeMethod<String>('parserLogin') ?? '';
    if(!mounted || !scopeValid())return;
    if (pass.isNotEmpty || enableDisabled) {
      final agreed = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
          title: Text(enableDisabled?'Включить источник в Prowlarr':'Вход в Prowlarr'),
          content: SingleChildScrollView(child:Text(enableDisabled
            ? 'В разделе Indexers откройте нужный отключённый источник. Включите Enable и нажмите Save. Вернитесь к фильму и нажмите «Найти».${pass.isEmpty?"":" Для входа: homecinema. Пароль скопируем после подтверждения."}'
            : proxy
            ? 'Имя: homecinema. Откроется Settings → Indexers. Если у вас есть собственный доверенный HTTP/SOCKS5 прокси, настройте его в Indexer Proxies. Пароль для входа в Prowlarr копируется отдельно.'
            : 'Имя: homecinema. Скопируйте локальный пароль и откройте Indexers для разрешённых источников.')),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx),
              child: const Text('Отмена'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: Text(pass.isEmpty?'Открыть настройки':'Открыть и скопировать пароль'),
            ),
          ],
        ),
      );
      if (!mounted || !scopeValid() || agreed != true) return;
      if(pass.isNotEmpty)await Clipboard.setData(ClipboardData(text: pass));
      if(!mounted || !scopeValid())return;
      await native.invokeMethod(method);
    } else {
      await native.invokeMethod(method);
    }
  }

  Future<void> refresh({bool queueIfBusy=true}) async {
    if(!mounted||!foreground)return;
    if(refreshing){
      if(queueIfBusy)refreshPending=true;
      return;
    }
    refreshing=true;
    final epoch=visibilityEpoch;
    bool current()=>mounted&&foreground&&epoch==visibilityEpoch;
    try {
      final visit=toolkitVisit;
      final tv=tvToolkitEnabled && !toolkitCovered && toolkitConnectionId==null && currentPage==OmniPage.televisions ? selectedTv : null;
      final targetId=tv?['id'], host=tv?['host'], port=tv?['port'];
      final raw=await native.invokeMethod('state',tv==null ? null : {
        'toolkitTv':targetId,'toolkitHost':host,'toolkitPort':port,
      });
      if(!current())return;
      if(raw is! Map||raw['ready'] is! bool)throw const FormatException('Состояние недоступно');
      final next=normalizeDashboardState(raw);
      if(tvToolkitEnabled&&(tv==null||visit!=toolkitVisit||toolkitCovered||toolkitConnectionId!=null||currentPage!=OmniPage.televisions||
          selectedTv?['id']!=targetId||selectedTv?['host']!=host||selectedTv?['port']!=port)){
        next.remove('toolkit');next.remove('toolkitSourceCount');
      }
      final recovered=!stateFresh;
      bool changed=recovered;
      if(currentPage.needsMetrics&&!metricsFresh)await collectMonitorMetrics();
      if(!current())return;
      stateFresh=true;
      if(recovered||!dashboardVisibleEqual(state,next,
          showHealth:currentPage==OmniPage.phoneResources||currentPage==OmniPage.advanced,
          showWifi:currentPage==OmniPage.phoneResources))changed=true;
      // Hidden telemetry stays current without causing unrelated tab rebuilds.
      state=next;
      if(changed){
        monitorRevision.value++;
        render();
      }
    }catch(_){
      if(!current())return;
      if(stateFresh||metricsFresh){
        stateFresh=false;
        metricsFresh=false;
        monitorRevision.value++;
        render();
      }
    }finally{
      refreshing=false;
      // Coalesce genuine navigation/action/resume changes, not periodic ticks.
      if(refreshPending){
        refreshPending=false;
        if(mounted&&foreground)unawaited(refresh());
      }
    }
  }

  @override
  void dispose() {
    if(tvToolkitEnabled&&currentPage==OmniPage.televisions)closeToolkit();
    timer?.cancel();
    metricsTimer?.cancel();
    native.setMethodCallHandler(null);
    for(final scroll in navigationScroll.values){scroll.dispose();}
    _cinemaQuery.removeListener(_cinemaTitleEdited);_cinemaQuery.dispose();_cinemaYear.dispose();_cinemaFocus.dispose();
    monitorRevision.dispose();
    sampleClock.stop();
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  void message(String s) {
    if (mounted) {
      ScaffoldMessenger.of(context)
        ..hideCurrentSnackBar()
        ..showSnackBar(SnackBar(content: Text(s)));
    }
  }

  Future<void> run(String text, Future<void> Function() task) async {
    if (operation.isNotEmpty) return;
    const actions = [
      'Ищем ТВ', 'Подготовка', 'Проверяем порт', 'Загружаем каталог',
      'Проверяем источники', 'Проверяем поиск', 'Останавливаем сервисы',
      'Останавливаем онлайн', 'Запускаем онлайн', 'Запускаем сервер',
      'Открываем источники', 'Проверяем систему', 'Сохраняем',
      'Восстанавливаем', 'Загружаем расширение', 'Экспорт', 'Импорт',
      'Применяем профиль', 'Готовим журнал', 'Проверяем обновление', 'Запрашиваем журнал ТВ',
    ];
    final action = actions.indexWhere((prefix) => text.startsWith(prefix)) + 1;
    operation = text;
    scheduleRefresh();
    cancelBatch = false;
    render();
    int trace = 0, outcome = 1;
    try { trace = await native.invokeMethod<int>('traceActionBegin', {'action': action, 'id': selectedTvId}) ?? 0; } catch (_) {}
    try {
      await runZoned(task, zoneValues: {_traceZone: trace});
      if (cancelBatch) outcome = 3;
    } on PlatformException catch (e) {
      outcome = e.code == 'cancelled' || e.code == 'canceled' ? 3 : 2;
      message(e.message ?? 'Проверьте подключение');
    } on FormatException catch (e) {
      outcome = 2;
      message(e.message);
    } catch (_) {
      outcome = 2;
      message('Действие не выполнено. Проверьте адрес и сеть.');
    } finally {
      if (trace > 0) {
        try { await native.invokeMethod('traceActionEnd', {'id': trace, 'outcome': outcome}); } catch (_) {}
      }
      operation = '';
      scheduleRefresh();
      await refresh();
      render();
    }
  }

  Future<void> updateApp() async {
    final release = await native.invokeMapMethod<String, dynamic>('checkUpdate');
    if (!mounted || release == null) return;
    if (release['available'] != true) {
      message('Нет более новых подходящих выпусков в GitHub.');
      return;
    }
    final mb = ((release['size'] as num) / 1048576).ceil();
    if (!await confirm(
      'Доступна версия ${release['tag']}',
      'Размер загрузки: $mb МБ. Установка через Android сохранит данные, но временно остановит сервер. Лучше завершить просмотр на ТВ.',
      'Скачать и обновить',
    )) return;
    if (!mounted) return;
    operation = 'Скачиваем и проверяем APK…';
    render();
    final outcome = await native.invokeMethod<String>('installUpdate', {
      'code': release['code'],
    });
    if (outcome == 'permission') {
      message('Разрешите установку из NODE01, вернитесь и повторите проверку.');
    } else if (outcome == 'installer') {
      message('Подтвердите обновление в Android.');
    }
  }

  Future<void> start() async {
    await native.invokeMethod('start');
    for (int i = 0; i < 45; i++) {
      await Future<void>.delayed(const Duration(milliseconds: 300));
      await refresh();
      if (stateFresh && running) return;
    }
    if (stateFresh && state['active'] == true) {
      message('Служба запущена и ожидает домашнюю сеть.');
      return;
    }
    throw const FormatException('Нет связи со службой. Проверьте разрешения.');
  }

  Future<void> applyServerSettings() async {
    if (parserChanged) {
      await publish({'embedded': true, 'managedParser': managedParser}, startServer: true);
    } else {
      await start();
      if (stateFresh && running) message('Сервер доступен. Состояние модулей проверяется отдельно.');
    }
  }

  Future<void> stopServer() async {
    if (!await confirm(
      'Остановить сервер?',
      'Поиск и воспроизведение через NODE01 на ТВ могут прерваться. Настройки сохранятся.',
      'Остановить',
    )) return;
    await native.invokeMethod('stop');
    await Future<void>.delayed(const Duration(milliseconds: 500));
    await refresh();
  }

  Future<void> startOnline() async {
    if (!await confirm(
      'Запустить онлайн-сервер?',
      'При первом запуске NODE01 подготовит Alpine и ASP.NET 10. Это может занять несколько минут. Prowlarr не обязателен.',
      'Запустить',
    )) return;
    await native.invokeMethod('startOnlineProbe');
    message('Онлайн-сервер запускается в фоне.');
  }

  Future<void> publish(Json patch, {bool startServer = false}) async {
    final next = amended(config, patch);
    await save('config', next);
    config = next;
    if (startServer) {
      fields();
      await start();
    }
    message(
      stateFresh && running
          ? 'Профиль № ${config['rev']} сохранён. ТВ получат изменения автоматически.'
          : 'Сохранено. Включите синхронизацию в разделе «Кино → Источники».',
    );
  }

  Future<bool> confirm(String heading, String body, String action,{String cancelLabel='Отмена'}) async {
    int trace = 0, outcome = 2;
    try { trace = await native.invokeMethod<int>('traceActionBegin', {'action': 22, 'id': selectedTvId}) ?? 0; } catch (_) {}
    try {
      if (!mounted) { outcome=3; return false; }
      final accepted = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
          title: Text(heading),
          content: SingleChildScrollView(child:Text(body)),
          actions: [
            TextButton(onPressed: () => Navigator.pop(ctx, false), child: Text(cancelLabel)),
            FilledButton(onPressed: () => Navigator.pop(ctx, true), child: Text(action)),
          ],
        ),
      ) ?? false;
      outcome = accepted ? 8 : 3;
      return accepted;
    } finally {
      if (trace > 0) {
        try { await native.invokeMethod('traceActionEnd', {'id': trace, 'outcome': outcome}); } catch (_) {}
      }
    }
  }
  Future<String?> backupPassword(bool exporting) async {
    String pass = '', repeated = '', error = '';
    final result = await showDialog<String>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, update) => AlertDialog(
          title: Text(exporting ? 'Пароль резервной копии' : 'Открыть резервную копию'),
          content: SingleChildScrollView(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                nodeNote(exporting
                    ? 'Используйте длинный пароль из нескольких случайных слов (от 12 символов). Без него восстановление невозможно. NODE01 не сохраняет пароль.'
                    : 'Введите пароль от своей копии. После проверки можно будет подтвердить восстановление.'),
                TextField(
                  obscureText: true,
                  autocorrect: false,
                  enableSuggestions: false,
                  onChanged: (v) => pass = v,
                  decoration: const InputDecoration(labelText: 'Пароль копии'),
                ),
                if (exporting) ...[
                  const SizedBox(height: 10),
                  TextField(
                    obscureText: true,
                    autocorrect: false,
                    enableSuggestions: false,
                    onChanged: (v) => repeated = v,
                    decoration: const InputDecoration(labelText: 'Повторите пароль'),
                  ),
                ],
                if (error.isNotEmpty) Text(error, style: const TextStyle(color: Colors.amber)),
              ],
            ),
          ),
          actions: [
            TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Отмена')),
            FilledButton(
              onPressed: () {
                if (pass.length < 12 || pass.length > 256) {
                  update(() => error = 'Нужно от 12 до 256 символов.');
                } else if (exporting && pass != repeated) {
                  update(() => error = 'Пароли не совпадают.');
                } else {
                  Navigator.pop(ctx, pass);
                }
              },
              child: Text(exporting ? 'Выбрать место' : 'Выбрать файл'),
            ),
          ],
        ),
      ),
    );
    pass = ''; repeated = '';
    return result;
  }

  Future<void> exportEncrypted() async {
    final password = await backupPassword(true);
    if (password == null || !mounted) return;
    final saved = await native.invokeMethod<bool>('profileBackupExport', {'password': password});
    if (saved == true) message('Зашифрованная копия сохранена. Храните пароль отдельно.');
  }

  Future<void> importEncrypted() async {
    final password = await backupPassword(false);
    if (password == null || !mounted) return;
    final raw = await native.invokeMethod<String>('profileBackupImport', {'password': password});
    if (raw == null || !mounted) return;
    final patch = parseEncryptedProfile(raw);
    // Validate whole next profile (including existing TV exceptions) before prompting.
    amended(config, patch);
    final parserChanged = patch['managedParser'] != config['managedParser'];
    if (parserChanged && !stateFresh) {
      throw const FormatException('Обновите состояние сервера перед восстановлением настроек поиска.');
    }
    if (!await confirm(
      'Восстановить свою резервную копию?',
      'Расширений: ${(patch['plugins'] as List).length}. Текущий профиль сохранится в истории. Ключи, привязки и исключения для сохранившихся расширений не изменятся. ${parserChanged ? "Настройки поиска изменятся." : ""} Используйте только свою копию: в ней есть исполняемый код расширений.',
      'Восстановить',
    )) return;
    await publish(patch, startServer: serverActive && parserChanged);
    fields();
    render();
  }

  Future<void> restore() async {
    final raw = await native.invokeMethod<String>('profileHistory') ?? '[]';
    final rows = (jsonDecode(raw) as List).cast<Map>();
    if (!mounted) return;
    if (rows.isEmpty) {
      message('История пока пуста. Сохраните контрольную точку.');
      return;
    }
    final snapshot = await showDialog<Map>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('История настроек'),
        content: SizedBox(
          width: double.maxFinite,
          child: ListView(
            shrinkWrap: true,
            children: [
              for (final row in rows)
                ListTile(
                  title: Text('Редакция № ${row['rev']} · ${row['plugins']} расширений'),
                  subtitle: Text(DateTime.fromMillisecondsSinceEpoch(
                    row['time'] as int,
                  ).toLocal().toString().substring(0, 16)),
                  onTap: () => Navigator.pop(ctx, row),
                ),
            ],
          ),
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Отмена')),
        ],
      ),
    );
    if (snapshot == null || !mounted) return;
    final data = await native.invokeMethod<String>('profileSnapshot', {
      'id': snapshot['id'],
    });
    if (data == null || !mounted) return;
    final previous = ownedProfile(jsonDecode(data));
    if (!await confirm(
      'Вернуть расширения из № ${snapshot['rev']}?',
      'Текущий набор автоматически сохранится в истории. Серверы, ключи и сопряжения с ТВ не изменятся. Исключения для сохранившихся расширений останутся. Изменения применятся при следующем открытии Lampa.',
      'Вернуть',
    )) return;
    await publish({'plugins': previous['plugins']}, startServer: false);
    fields();
  }

  Map checkedClient(dynamic result) {
    if (result is! Map ||
        !['absent', 'outdated', 'current', 'newer'].contains(result['status']) ||
        result['current'] is! int || result['target'] is! int ||
        (result['current'] as int) < 0 || (result['target'] as int) <= 0) {
      throw const FormatException('Не удалось определить версию клиента ТВ.');
    }
    final current = result['current'] as int;
    final target = result['target'] as int;
    final expected = current == 0 ? 'absent' : current < target ? 'outdated' :
      current == target ? 'current' : 'newer';
    if (result['status'] != expected) {
      throw const FormatException('Некорректное состояние клиента ТВ.');
    }
    return result;
  }

  String tvClientSummary(Json tv) {
    final check = tvClientChecks[tv['id']];
    if (check == null) return tv['installed'] == true
        ? 'Клиент: ранее установлен через NODE01 · текущая версия не проверена'
        : 'Клиент: наличие и версия не проверены';
    final version = check['current'];
    final target = check['target'];
    switch (check['status']) {
      case 'absent': return 'Клиент NODE01 не установлен · доступна сборка $target';
      case 'outdated': return 'Клиент: сборка $version · доступна $target';
      case 'current': return 'Клиент уже актуален · сборка $version';
      case 'newer': return 'Клиент: сборка $version новее доступной $target';
      default: return 'Клиент: состояние неизвестно';
    }
  }

  Future<void> checkTvClient(Json tv) async {
    operation = 'Проверка клиента · ${tv['name']}';
    adbInstalling = true;
    scheduleRefresh();
    render();
    try {
      tvClientChecks[tv['id']] = checkedClient(await native.invokeMethod('checkTvClient', tv));
      adbChecks[tv['id']] = 'Версия клиента проверена через ADB';
      message('${tv['name']}: ${tvClientSummary(tv)}');
    } on PlatformException catch (e) {
      tvClientChecks.remove(tv['id']);
      adbChecks[tv['id']] = e.message ?? 'Не удалось проверить клиент ТВ';
      rethrow;
    } catch (_) {
      tvClientChecks.remove(tv['id']);
      adbChecks[tv['id']] = 'Не удалось проверить клиент ТВ';
      rethrow;
    } finally {
      adbInstalling = false;
      scheduleRefresh();
      render();
    }
  }

  Future<({bool local, bool community})?> chooseInstallPack(Json tv, String mode) async {
    bool local = true, community = true;
    final verb = mode == 'update' ? 'Обновить' : mode == 'profile' ? 'Применить' : 'Установить';
    return showDialog<({bool local, bool community})>(
      context: context,
      builder: (ctx)=>StatefulBuilder(builder: (context, update)=>AlertDialog(
        title: Text('$verb · ${tv['name']}'),
        content: SingleChildScrollView(child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children:[
          nodeNote(mode == 'profile' ? 'Только профиль этого ТВ, без переустановки Lampa.' : 'Данные и уже подключённые расширения сохраняются.'),
          CheckboxListTile(
            contentPadding: EdgeInsets.zero,
            value: local,
            onChanged: (v)=>update(()=>local=v==true),
            title: const Text('Стартовый набор NODE01'),
            subtitle: const Text('Умный поиск, метки качества, сиды и время окончания.'),
          ),
          CheckboxListTile(
            contentPadding: EdgeInsets.zero,
            value: local && community,
            onChanged: local ? (v)=>update(()=>community=v==true) : null,
            title: const Text('Расширенный интерфейс Lampa'),
            subtitle: const Text('Красивые карточки, статусы сериалов и подборки. Для загрузки нужен интернет.'),
          ),
          nodeNote('Снимите галочки, чтобы оставить текущие расширения без изменений.'),
        ])),
        actions: [
          TextButton(onPressed: ()=>Navigator.pop(ctx),child: const Text('Отмена')),
          FilledButton(onPressed: ()=>Navigator.pop(ctx,(local:local,community:local&&community)),child: Text(verb)),
        ],
      )),
    );
  }

  Future<String> applyStarter(Json tv, bool community) async {
    final selected = localStarter();
    final failed = <String>[];
    if (community) {
      // Tiny, independent on-demand downloads; no third-party code is bundled or
      // executed on the phone, and no automatic upgrade of a user's own scripts.
      final additions = await Future.wait(communityStarter.map<Future<({Json? plugin, String? failed})>>((addon) async {
        final existing = plugins.whereType<Map>().where((p)=>sameStarterAddon(p['url'].toString(),addon));
        if (existing.isNotEmpty) return (plugin:Json.from(existing.first), failed: null);
        try {
          final code=await fetchText(addon.url,limit:300000);
          final hash=await native.invokeMethod<String>('starterDigest',{'text':code});
          if (hash!=addon.sha256 || code.trimLeft().startsWith('<')) throw const FormatException('Не совпала контрольная сумма');
          return (plugin:<String,dynamic>{'name':addon.name,'url':addon.url,'source':prepareCommunity(code,addon)},failed:null);
        } catch (_) {
          return (plugin:null,failed:addon.name);
        }
      }));
      for(final row in additions) {
        if(row.plugin!=null)selected.add(row.plugin!);
        if(row.failed!=null)failed.add(row.failed!);
      }
    }
    final patch=starterPatch(config,tv['id'] as String,selected);
    if(patch!=null)await publish(patch);
    return failed.isEmpty ? 'Стартовый набор: ${selected.length} расширений настроено'
        : 'Стартовый набор: ${selected.length} настроено; не загружены: ${failed.join(', ')}. Повторите на карточке ТВ.';
  }

  Future<void> installWithChoice(Json tv, String mode) async {
    final choice=await chooseInstallPack(tv,mode);
    if(choice==null||!mounted)return;
    await run('Подготовка…', () async {
      String? packStatus;
      if(choice.local) {
        operation='Готовим стартовый набор…';
        render();
        packStatus=await applyStarter(tv,choice.community);
      }
      if(mode!='profile')await deploy(tv,mode);
      if(packStatus!=null) {
        if (mode == 'profile') {
          message('$packStatus. Применение подтвердит клиент ТВ.');
        } else {
          final last = adbChecks[tv['id']];
          if (last != null) {
            adbChecks[tv['id']] = '$last $packStatus';
            message(adbChecks[tv['id']]!);
          } else {
            message(packStatus);
          }
        }
      }
    });
  }

  Future<void> deploy(Json tv, String mode) async {
    await refresh();
    if (!stateFresh) {
      throw const FormatException('Нет свежих данных о сервере. Откройте вкладку «Кино» и обновите состояние.');
    }
    if (!running) await start();
    if (cancelBatch) return;
    if (!stateFresh || !running) {
      throw const FormatException('Сервер пока недоступен. Проверьте домашнюю сеть и повторите установку.');
    }
    if(mode=='install'&&config['managedParser']==true&&state['parserReady']!=true&&state['parserBusy']==true){
      final onlyTv=await confirm('Поиск ещё готовится',
        'Можно установить клиент ТВ сейчас. Функции, которым нужен поиск, будут недоступны до готовности Prowlarr. Или дождитесь окончания установки поиска.',
        'Установить только ТВ',cancelLabel:'Дождаться поиска');
      if(!mounted||!onlyTv){if(mounted)message('Дождитесь готовности поиска и повторите установку ТВ.');return;}
    }
    operation = '${mode == 'update' ? 'Обновление' : mode == 'link' ? 'Привязка' : 'Установка'} · ${tv['name']}';
    adbInstalling = true;
    scheduleRefresh();
    render();
    try {
      final result = checkedClient(await native.invokeMethod('deploy', {
        ...tv, 'pairPort': 0, 'code': '', 'mode': mode,
      }));
      tvClientChecks[tv['id']] = result;
      if (result['result'] == 'changed') {
        adbChecks[tv['id']] = 'Состояние изменилось. APK не отправлен.';
        message('${tv['name']}: состояние изменилось. Выберите действие заново.');
        return;
      }
      final success = mode == 'install' ? 'installed' : mode == 'update' ? 'updated' : 'linked';
      final linkPending = mode == 'link' && result['result'] == 'link_pending';
      if ((result['result'] != success && !linkPending) || result['status'] != 'current') {
         throw const FormatException('Не удалось подтвердить операцию на ТВ.');
      }
      final detail = mode == 'install' ? 'Клиент установлен'
           : mode == 'update' ? 'Клиент обновлён'
           : linkPending ? 'Команда привязки отправлена' : 'Привязка подтверждена';
      final connection = linkProbeDescription(result['linkState']);
      final searchPending=config['managedParser']==true&&state['parserReady']!=true;
      adbChecks[tv['id']] = '$detail · сборка ${result['current']}. $connection${searchPending?' Поиск ещё не подтверждён.':''}';
      tv['installed'] = true;
      await save('tvs', tvs);
      await refresh();
      message('${tv['name']}: $detail. $connection${searchPending?' Поиск ещё не подтверждён.':''}');
    } on PlatformException catch (e) {
      tvClientChecks.remove(tv['id']);
      adbChecks[tv['id']] = e.message ?? 'Ошибка операции с клиентом';
      rethrow;
    } catch (_) {
      tvClientChecks.remove(tv['id']);
      adbChecks[tv['id']] = 'Не удалось подтвердить результат. Проверьте клиент ещё раз.';
      rethrow;
    } finally {
      adbInstalling = false;
      scheduleRefresh();
      render();
    }
  }

  Future<void> tvToolbox(Json tv, {int initialSection = 0}) async {
    if (!mounted) return;
    final id = tv['id'];
    String filter = '';
    int section = initialSection, appLimit = 20, sampleNumber = 0, baselineNumber = 0;
    DateTime? measuredAt;
    Map? report;
    Map? baseline;
    Map changeHistory = {};
    bool historyUnavailable = false, snapshotFresh = false;
    try {
      final value = await native.invokeMethod('tvChangeHistory', {'id':id});
      if (value is Map) { changeHistory = value; } else { historyUnavailable = true; }
    } catch (_) { historyUnavailable = true; }
    if (!mounted) return;
    String statusText = '';
    bool busy = false;
    // Only exact, known aliases. Android has not returned localized labels;
    // do not infer an app name by splitting an unfamiliar package ID.
    const knownApps = {
      'dev.hck.tv': 'NODE01 TV',
      'com.google.android.youtube.tv': 'YouTube',
      'com.google.android.youtube.tvmusic': 'YouTube Music',
      'com.google.android.play.games': 'Google Play Игры',
      'com.google.android.videos': 'Google TV / Play Фильмы',
      'com.netflix.ninja': 'Netflix',
      'com.apple.atve.androidtv.appletv': 'Apple TV',
      'com.amazon.amazonvideo.livingroom': 'Prime Video',
      'org.xbmc.kodi': 'Kodi',
      'org.videolan.vlc': 'VLC',
    };
    String appName(Object? pkg) => knownApps[pkg] ?? (pkg is String && pkg.isNotEmpty ? pkg : 'Неизвестный пакет');
    await Navigator.of(context).push<void>(MaterialPageRoute<void>(
      builder: (_) => StatefulBuilder(builder: (ctx, update) {
        Future<void> perform(String method, [String? key, String? pkg]) async {
          if (busy) return;
          update(() {
            busy = true;
            if (method == 'tvInspect') snapshotFresh = false;
            statusText = method == 'tvInspect' ? 'Читаем данные ТВ…' : 'Отправляем команду…';
          });
          try {
            final response = await native.invokeMethod(method, {'id': id, if (method == 'tvKey' && key != null) 'key': key, if (method == 'tvSettings' && key != null) 'setting': key, if (pkg != null) 'pkg': pkg});
            if (!ctx.mounted) return;
            update(() {
              if (method == 'tvInspect' && response is Map &&
                  ['rust', 'java'].contains(response['backend'])) {
                sampleNumber++;
                final sameDevice = baseline != null &&
                    ['brand', 'device', 'firmwareId'].every((key) =>
                        response[key] is String &&
                        (response[key] as String).trim().isNotEmpty &&
                        baseline?[key] == response[key]);
                if (!sameDevice) {
                  baseline = response;
                  baselineNumber = sampleNumber;
                }
                report = response;
                snapshotFresh = true;
                measuredAt = DateTime.now();
                statusText = 'Замер получен';
              } else if (method == 'tvInspect') {
                statusText = 'Не удалось получить данные ТВ';
              } else {
                statusText = response == true ? 'Команда передана телевизору' : 'ТВ не подтвердил операцию';
              }
            });
          } on PlatformException catch (e) {
            if (ctx.mounted) update(() { statusText = e.message ?? 'ADB недоступен'; });
          } catch (_) {
            if (ctx.mounted) update(() { statusText = 'Не удалось связаться с ТВ'; });
          } finally {
            if (ctx.mounted) update(() { busy = false; });
          }
        }
        Future<void> showAppInfo(String pkg) async {
          if (busy) return;
          // The first tap fetches mobile diagnostics only, never opens a TV screen.
          Future<dynamic> read() async {
            try {return await native.invokeMethod('tvAppInfo', {'id':id,'pkg':pkg});}
            catch(e){return e;}
          }
          final future = read();
          bool actionBusy = false;
          String actionStatus = '';
          String bytes(Object? v) {
            if (v is! num || !v.isFinite || v < 0) return 'Нет данных';
            if (v >= 1024 * 1024 * 1024) return '${(v / (1024 * 1024 * 1024)).toStringAsFixed(1)} ГБ';
            if (v >= 1024 * 1024) return '${(v / (1024 * 1024)).toStringAsFixed(1)} МБ';
            if (v >= 1024) return '${(v / 1024).toStringAsFixed(1)} КБ';
            return '${v.toInt()} Б';
          }
          await showModalBottomSheet<void>(
            context:ctx, isScrollControlled:true, useSafeArea:true,
            builder:(sheet)=>StatefulBuilder(builder:(sheet, redraw) {
              Future<void> openOnTv(String method) async {
                if (actionBusy) return;
                final yes = await showDialog<bool>(context:sheet,builder:(dialog)=>AlertDialog(
                  title: Text(method == 'tvAppOpen' ? 'Открыть приложение на ТВ?' : 'Открыть настройки на ТВ?'),
                  content: Text('${appName(pkg)} · ${tv['name']}\nТекущий экран телевизора может измениться.'),
                  actions:[TextButton(onPressed:()=>Navigator.pop(dialog,false),child:const Text('Отмена')),
                    FilledButton(onPressed:()=>Navigator.pop(dialog,true),child:const Text('Открыть'))]));
                if (yes != true || !sheet.mounted) return;
                redraw(() {actionBusy=true;actionStatus='Отправляем команду выбранному ТВ…';});
                try {
                  final ok=await native.invokeMethod(method, {'id':id,'pkg':pkg,if(method=='tvSettings')'setting':'APP'});
                  if(sheet.mounted)redraw(() {actionStatus=ok==true?'Команда подтверждена ТВ':'ТВ не подтвердил команду';});
                } on PlatformException catch(e) {
                  if(sheet.mounted)redraw(() {actionStatus=e.message??'Не удалось связаться с ТВ';});
                } catch(_) {
                  if(sheet.mounted)redraw(() {actionStatus='Команда не подтверждена';});
                } finally {
                  if(sheet.mounted)redraw(() {actionBusy=false;});
                }
              }
              Widget row(String title,String value)=>Padding(
                padding:const EdgeInsets.symmetric(vertical:5),
                child:Row(children:[Expanded(child:Text(title,style:const TextStyle(color:dim))),
                  Expanded(child:Text(value,textAlign:TextAlign.end))]));
              return Padding(
                padding: const EdgeInsets.fromLTRB(20,12,20,24),
                child:SingleChildScrollView(child:FutureBuilder<dynamic>(future:future,builder:(sheet,snap){
                  final value=snap.data;
                  final info=value is Map && value['package']==pkg?value:null;
                  final error=value is PlatformException?value:snap.error;
                  final loading=snap.connectionState!=ConnectionState.done;
                  final failed=info==null&&!loading;
                  return Column(mainAxisSize:MainAxisSize.min,crossAxisAlignment:CrossAxisAlignment.stretch,children:[
                    Row(children:[Expanded(child:Text(appName(pkg),style:const TextStyle(fontSize:21,fontWeight:FontWeight.w700))),
                      IconButton(onPressed:()=>Navigator.pop(sheet),icon:const Icon(Icons.close),tooltip:'Закрыть карточку')]),
                    nodeNote(knownApps.containsKey(pkg)?pkg:'Название не получено · идентификатор пакета'),
                    nodeNote('На телефоне · данные приложения выбранного ТВ'),
                    if(loading)...[const SizedBox(height:12),const LinearProgressIndicator(),nodeNote('Читаем сведения через ADB…')],
                    if(failed)nodeNote(error is PlatformException ? error.message??'Данные приложения недоступны' : 'Не удалось получить данные приложения'),
                    if(info!=null)...[
                      const Divider(),
                      row('Версия',info['versionName'] is String?info['versionName'] as String:'Нет данных'),
                      row('Код версии',info['versionCode'] is num?'${info['versionCode']}':'Нет данных'),
                      row('Состояние',info['enabledState']=='enabled'?'Включено':info['enabledState']=='disabled'?'Отключено':'Не подтверждено'),
                      row('Размер APK',bytes(info['apkBytes'])),
                      nodeNote('Размер установочных файлов, без пользовательских данных.'),
                      row('Данные',bytes(info['dataBytes'])),
                      row('Кэш',bytes(info['cacheBytes'])),
                      nodeNote(info['storageSource']=='cached_diskstats'
                        ?'Последний системный отчёт Android: время обновления неизвестно, размеры не складываются.'
                        :'Android не предоставил размеры данных и кэша без дополнительных прав.'),
                      if(info['canOpen']==true)...[
                        const SizedBox(height:12),
                        FilledButton.icon(onPressed:actionBusy?null:()=>openOnTv('tvAppOpen'),
                          icon:const Icon(Icons.play_arrow),label:const Text('Открыть приложение на ТВ')),
                      ],
                    ],
                    if(!loading)TextButton.icon(onPressed:actionBusy?null:()=>openOnTv('tvSettings'),
                      icon:const Icon(Icons.open_in_new),label:const Text('Открыть штатные настройки на ТВ')),
                    if(actionStatus.isNotEmpty)nodeNote(actionStatus),
                    nodeNote('NODE01 не останавливает, не удаляет приложения и не очищает их данные из этой карточки.'),
                  ]);
                })),
              );
            }),
          );
        }
        const pilotPackages = {
          'com.google.android.youtube.tvmusic','com.google.android.play.games',
          'com.google.android.videos','com.xiaomi.mimusic2',
        };
        Future<void> changePackage(String? pkg, {bool restore = false}) async {
          if (busy || historyUnavailable || (!restore && !snapshotFresh)) return;
          update(() { busy = true; statusText = restore ? 'Проверяем журнал…' : 'Проверка безопасности пакета…'; });
          try {
            if (restore) {
              final name = changeHistory['package'];
              final yes = await showDialog<bool>(context: ctx, builder: (dialog) => AlertDialog(
                title: const Text('Восстановить приложение?'),
                content: Text('${appName(name)} · $name\n\nВернуть точное исходное состояние. Только на том же ТВ и той же прошивке.'),
                actions: [TextButton(onPressed: () => Navigator.pop(dialog, false), child: const Text('Отмена')),
                  FilledButton(onPressed: () => Navigator.pop(dialog, true), child: const Text('Восстановить'))]));
              if (yes != true || !ctx.mounted) { if(ctx.mounted) update(() {statusText = 'Операция отменена';}); return; }
              await native.invokeMethod('tvChangeRestore', {'id': id});
              if (ctx.mounted) update(() { snapshotFresh = false; statusText = 'Исходное состояние подтверждено. Обновите диагностику.'; });
            } else {
              final checked = await native.invokeMethod('tvChangePrepare', {'id': id,'pkg': pkg});
              if (!ctx.mounted) return;
              if (checked is! Map || checked['package'] != pkg || checked['permit'] is! String) {
                update(() {statusText = 'Предварительная проверка не подтверждена';}); return;
              }
              final yes = await showDialog<bool>(context: ctx, builder: (dialog) => AlertDialog(
                title: const Text('Отключить одно приложение?'),
                content: Text('${appName(pkg)} · $pkg\n\nРучной эксперимент: приложение перестанет работать, данные не удаляются. NODE01 сохранит исходное состояние перед командой. Пройдите проверку пульта, HOME, HDMI, звука и сети. Без ADB автоматический возврат невозможен.'),
                actions: [TextButton(onPressed: () => Navigator.pop(dialog, false), child: const Text('Отмена')),
                  FilledButton(onPressed: () => Navigator.pop(dialog, true), child: const Text('Отключить'))]));
              if (yes != true || !ctx.mounted) { if(ctx.mounted) update(() {statusText = 'Операция отменена';}); return; }
              update(() { statusText = 'Отключаем и проверяем результат…'; });
              await native.invokeMethod('tvChangeApply', {'id': id,'pkg':pkg,'permit':checked['permit']});
              if (ctx.mounted) update(() { snapshotFresh = false; statusText = 'Отключение подтверждено. Обновите диагностику.'; });
            }
          } on PlatformException catch(e) {
            if (ctx.mounted) update(() { statusText = e.message ?? 'Операция не подтверждена. Проверьте журнал.'; });
          } catch (_) {
            if (ctx.mounted) update(() { statusText = 'Операция не подтверждена. Проверьте журнал.'; });
          } finally {
            try {
              final value=await native.invokeMethod('tvChangeHistory', {'id':id});
              if(ctx.mounted) update(() {
                if (value is Map) changeHistory = value;
                historyUnavailable = value is! Map;
              });
            } catch (_) {
              if(ctx.mounted) update(() { historyUnavailable=true; });
            }
            if(ctx.mounted) update(() {busy=false;});
          }
        }
        num? value(String key) {
          final v = report?[key];
          return v is num && v.isFinite && v >= 0 ? v : null;
        }
        String? delta(String key) {
          if (baselineNumber == sampleNumber || report?['firmwareId'] is! String ||
              (report?['firmwareId'] as String).isEmpty || baseline?['firmwareId'] != report?['firmwareId']) return null;
          final first = baseline?[key], last = value(key);
          if (first is! num || !first.isFinite || first < 0 || last == null) return null;
          final mb = ((last - first) / 1024).round();
          return '${mb > 0 ? '+' : ''}$mb МБ';
        }
        String field(String key) {
          final v = report?[key];
          return v is String && v.trim().isNotEmpty ? v : 'Нет данных';
        }
        String count(String key) {
          final v = value(key);
          return v == null ? 'Нет данных' :
              '${v.toInt()}${report?['truncated'] == true && v >= 256 ? '+' : ''}';
        }
        String sampledAt() {
          final t = measuredAt;
          if (t == null) return 'Ещё не проверяли';
          String two(int n) => n.toString().padLeft(2, '0');
          return '${two(t.day)}.${two(t.month)} · ${two(t.hour)}:${two(t.minute)}:${two(t.second)}';
        }
        Widget resource(String title, IconData icon, String available, String total, {bool storage = false}) {
          final a = value(available), t = value(total);
          String formatted(num? v) => v==null?'Нет данных':storage&&v>=1024*1024
            ?'${(v/(1024*1024)).toStringAsFixed(1)} ГБ':'${(v/1024).toStringAsFixed(0)} МБ';
          return Container(
            padding: const EdgeInsets.all(14),
            decoration: BoxDecoration(
              color: metricBackground, borderRadius: BorderRadius.circular(16),
              border: Border.all(color: edge),
            ),
            child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Row(children: [
                Icon(icon, color: accent, size: 20), const SizedBox(width: 8),
                Expanded(child: Text(title, style: const TextStyle(color: dim, fontWeight: FontWeight.w600))),
              ]),
              const SizedBox(height: 10),
              Text(formatted(a), style: const TextStyle(fontSize: 24, fontWeight: FontWeight.w700)),
              if (a != null) Padding(padding: const EdgeInsets.only(top: 3),
                child: Text(t == null ? 'Доступно · общий объём неизвестен' : '${storage?'Свободно':'Доступно'} из ${formatted(t)}',
                  style: const TextStyle(color: dim))),
              if(storage&&a!=null&&t!=null&&a<=t)
                Padding(padding:const EdgeInsets.only(top:3),child:Text('Занято и резерв: ${formatted(t-a)}',style:const TextStyle(color:dim))),
              if(storage)const Padding(padding:EdgeInsets.only(top:3),child:Text('Раздел данных /data, без разбивки по категориям',style:TextStyle(color:dim))),
              if (a == null) const Padding(padding: EdgeInsets.only(top: 3),
                child: Text('ТВ не вернул показатель', style: TextStyle(color: dim))),
              if (a != null && t != null && t > 0 && a <= t) ...[
                const SizedBox(height: 10),
                LinearProgressIndicator(value: (a / t).toDouble(), minHeight: 5,
                  backgroundColor: edge, color: accent, borderRadius: BorderRadius.circular(4)),
              ],
            ]),
          );
        }
        final rawApps = report?['apps'];
        final query = filter.trim().toLowerCase();
        final apps = rawApps is List ? rawApps.whereType<String>().where((p) =>
            p.toLowerCase().contains(query) || appName(p).toLowerCase().contains(query)).toList() : <String>[];
        final rawOptimization = report?['optimization'];
        final optimization = rawOptimization is List ? rawOptimization.whereType<Map>().toList() : <Map>[];
        final candidates = optimization.where((e) => e['action'] == 'REVIEW').toList();
        final protected = optimization.where((e) => e['action'] == 'KEEP').toList();
        final profile = field('optimizationProfile');
        final evidence = field('optimizationEvidence');
        final pilotAllowed = report?['optimizationPilot'] == true;
        const evidenceNotes={
          'inventory':'ТВ не вернул полный согласованный список системных приложений и домашних экранов.',
          'owner':'Сейчас активен другой пользователь телевизора. Изменения недоступны.',
          'firmware':'Не удалось сопоставить отпечаток сборки с платой и версией Android. Рекомендации скрыты.',
          'google':'Сервисы Google или Play Store не подтверждены во включённом состоянии.',
          'home':'Не подтверждён штатный домашний экран Google; чтобы не нарушить его работу, рекомендации скрыты.',
          'screensaver':'Не удалось проверить текущую и штатную заставку. Рекомендации скрыты.',
          'native_unavailable':'Нативная проверка недоступна. Показываем только обычную диагностику.',
          'generic':'Плата не входит в проверяемые семейства. Только сведения об известных необязательных приложениях; отключение через NODE01 недоступно.',
          'board':'Плата, заявленный отпечаток сборки и штатный HOME согласованы. Это не подтверждение безопасности отключения на конкретной прошивке.',
        };
        const profileNames = {
          'generic': 'Общий профиль Google TV / Android TV',
          'protected_firmware': 'Осторожный режим: прошивка не подтверждена',
          'unavailable': 'Не удалось подтвердить список активных пакетов и HOME',
          'tcl_beyondtv4_30': 'TCL BeyondTV4 · Android 11',
          'xiaomi_machuca_30': 'Xiaomi machuca · Android 11',
          'xiaomi_nino_28': 'Xiaomi nino · Android 9',
          'sony_vh22_31': 'Sony BRAVIA VH22 · Android 12',
          'philips_ta_34': 'Philips TA · Android 14',
          'hisense_u8h_30': 'Hisense wuyishan · Android 11',
        };
        const reasons = {
          'feedback': 'Сбор отчётов и журналов; лишается диагностики производителя',
          'telemetry': 'Фоновая аналитика; возможны зависимости сервисов',
          'acr': 'Распознавание просматриваемого контента; функции рекомендаций могут измениться',
          'promo': 'Промо и предложения производителя; полки рекомендаций могут измениться',
          'unused_app': 'Только если не пользуетесь приложением',
          'inputs': 'Риск потери переключения ТВ-входов',
          'home': 'Связь со штатным домашним экраном',
          'updates': 'Связь с обновлением или сервисами ТВ',
          'standby': 'Риск проблем после выхода из сна',
          'system': 'Системная зависимость или первичная настройка',
          'screensaver': 'Риск нарушения заставки или режима сна',
          'cast': 'Трансляция с телефона',
          'voice': 'Голосовой поиск и микрофон пульта',
        };
        const reasonTitles = {
          'feedback': 'Отчёты и диагностика', 'telemetry': 'Фоновая аналитика',
          'acr': 'Распознавание контента', 'promo': 'Промо-материалы',
          'unused_app': 'Необязательное приложение', 'inputs': 'ТВ-входы',
          'home': 'Домашний экран', 'updates': 'Сервисы обновления',
          'standby': 'Режим сна', 'system': 'Системная зависимость',
          'screensaver': 'Заставка', 'cast': 'Трансляция', 'voice': 'Голосовой ввод',
        };
        final advisoryAvailable = profileNames.containsKey(profile) &&
            profile != 'unavailable' && profile != 'protected_firmware' && ['board','generic'].contains(evidence);
        Widget recommendation(Map entry, bool review) {
          final pkg = entry['package'];
          return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            ListTile(dense: true, contentPadding: EdgeInsets.zero,
              title: Text(knownApps[pkg] ?? 'Роль: ${reasonTitles[entry['reason']] ?? 'не определена'}',
                style: const TextStyle(fontWeight: FontWeight.w600)),
              subtitle: Text('${pkg ?? 'Нет данных'}\n${reasons[entry['reason']] ?? 'Недостаточно данных'}'),
              leading: Icon(review ? Icons.info_outline : Icons.lock_outline, size: 20),
              trailing: review && pkg is String ? IconButton(
                onPressed: busy ? null : () => showAppInfo(pkg),
                icon: const Icon(Icons.settings_outlined), tooltip: 'Сведения в телефоне') : null),
            if (review && pilotAllowed && pkg is String && pilotPackages.contains(pkg))
              TextButton.icon(onPressed: busy || historyUnavailable || !snapshotFresh || changeHistory['active'] == true
                ? null : () => changePackage(pkg), icon: const Icon(Icons.verified_user_outlined),
                label: const Text('Проверить отключение')),
          ]);
        }
        Widget inspectButton() => FilledButton.icon(
          onPressed: busy ? null : () => perform('tvInspect'),
          icon: const Icon(Icons.refresh), label: const Text('Обновить диагностику'),
        );
        Widget missingSnapshot() => nodeCard([
          const Text('Сначала выполните диагностику', style: TextStyle(fontWeight: FontWeight.w600)),
          nodeNote('Покажем сведения, которые вернёт выбранный ТВ. Ничего не меняем.'),
          const SizedBox(height: 10), inspectButton(),
        ]);
        Widget historyCard() {
          final pkg = changeHistory['package'];
          return nodeCard([
            nodeSection(Icons.history, 'Журнал изменений'),
            if (historyUnavailable)
              nodeNote('Журнал недоступен. Изменение приложений заблокировано.')
            else if (changeHistory['active'] == true) ...[
              Text(appName(pkg), style: const TextStyle(fontWeight: FontWeight.w600)),
              nodeNote('$pkg · ${changeHistory['phase'] == 'disabled' ? 'отключено по журналу' : 'результат требует проверки'}'),
              OutlinedButton.icon(onPressed: busy ? null : () => changePackage(null, restore: true),
                icon: const Icon(Icons.restore), label: const Text('Вернуть исходное состояние')),
            ] else if (changeHistory['phase'] == 'restored')
              nodeNote('Исходное состояние возвращено: ${appName(pkg)} · $pkg')
            else nodeNote('Нет записанных изменений.'),
          ]);
        }
        List<Widget> overview() => [
          nodeCard([
            nodeSection(Icons.tv, report == null ? 'Состояние телевизора' : field('model')),
            const SizedBox(height: 8),
            inspectButton(),
            nodeNote(report == null
              ? 'Разовый замер по ADB. Не требует работающей Lampa.'
              : '${field('brand')} · Android ${field('android')}'),
            if (report != null)
              Text('Последний успешный замер: ${sampledAt()}', style: const TextStyle(color: dim)),
            if (report != null && !snapshotFresh) nodeNote('Данные сохранены от предыдущего замера. Обновите диагностику.'),
            if (report != null) ...[
              const SizedBox(height: 16),
              resource('Оперативная память', Icons.memory, 'ramAvailableKb', 'ramTotalKb'),
              const SizedBox(height: 10),
              resource('Внутреннее хранилище', Icons.storage, 'diskAvailableKb', 'diskTotalKb', storage:true),
              const SizedBox(height: 12),
              Wrap(spacing: 12, runSpacing: 8, children: [
                Text('Сторонних: ${count('userCount')}'),
                Text('Системных: ${count('systemCount')}'),
              ]),
            ],
          ], focus: true),
          if (changeHistory['active'] == true || historyUnavailable) historyCard(),
          nodeCard([
            ExpansionTile(
              tilePadding: EdgeInsets.zero, childrenPadding: EdgeInsets.zero,
              leading: const Icon(Icons.info_outline), title: const Text('Технические сведения'),
              children: [
                nodeNote('Адрес: ${tv['host']}:${tv['port']} · сохранённый ТВ'),
                nodeNote('Для команд требуется сетевая отладка ADB. Замер не подтверждает сопряжение или работу Lampa.'),
                if (report != null) ...[
                  nodeNote('SDK: ${field('sdk')} · ABI: ${field('abi')}'),
                  nodeNote('Экран: ${field('size')} · ${field('density')}'),
                  nodeNote('Плата: ${field('device')} · сборка: ${field('build')}'),
                  nodeNote(report?['firmwareId'] is String ? 'Отпечаток сборки получен для сравнения замеров.' : 'Отпечаток сборки не подтверждён; сравнение замеров недоступно.'),
                  nodeNote('Разбор: ${field('backend') == 'rust' ? 'Rust' : field('backend') == 'java' ? 'Java' : 'нет данных'}'),
                  if (value('diskAvailableKb') == null)
                    nodeNote('Команды df/stat не вернули распознаваемые данные раздела /data. Повторите мобильную диагностику; штатные настройки ТВ доступны в разделе «Пульт».'),
                  if (report?['truncated'] == true) nodeNote('Инвентаризация ограничена 256 записями в категории.'),
                ],
              ],
            ),
          ]),
        ];
        List<Widget> optimizationView() => [
          if (report == null) missingSnapshot() else ...[
            nodeCard([
              nodeSection(Icons.speed_outlined, 'Проверка оптимизации'),
              if (!snapshotFresh) nodeNote('Предыдущий замер. Обновите сведения перед отключением.'),
              if (!advisoryAvailable) ...[
                const Text('Оценка недоступна', style: TextStyle(fontSize: 21, fontWeight: FontWeight.w700)),
                nodeNote(evidenceNotes[evidence] ?? profileNames[profile] ?? 'Недостаточно подтверждённых данных о ТВ.'),
              ] else if (candidates.isEmpty) ...[
                const Text('Нет кандидатов', style: TextStyle(fontSize: 21, fontWeight: FontWeight.w700)),
                nodeNote('По текущим подтверждённым данным нет приложений из проверяемого списка, которые предлагается отключить.'),
              ] else ...[
                Text('На проверку: ${candidates.length}', style: const TextStyle(fontSize: 21, fontWeight: FontWeight.w700)),
                nodeNote('Проверьте каждое приложение отдельно. Размеры и прирост RAM не измерены.'),
                if (!pilotAllowed) nodeNote('Доступны только сведения о приложениях. Отключение через NODE01 для этого ТВ не предлагается.'),
                for (final entry in candidates) recommendation(entry, true),
              ],
              if (protected.isNotEmpty) ExpansionTile(
                tilePadding: EdgeInsets.zero, leading: const Icon(Icons.lock_outline),
                title: Text('Защищённые · ${protected.length}'),
                subtitle: const Text('Не отключать'),
                children: [for (final entry in protected) recommendation(entry, false)],
              ),
              if (!advisoryAvailable || candidates.isEmpty) const SizedBox(height: 10),
              ExpansionTile(
                tilePadding: EdgeInsets.zero, title: const Text('О проверке'),
                children: [
                  nodeNote(profileNames[profile] ?? 'Профиль не подтверждён'),
                  nodeNote(evidenceNotes[evidence] ?? 'Совпадение семейства не гарантирует совместимости прошивки.'),
                  nodeNote('NODE01 не меняет HOME, входы, обновления или сетевые службы. Ручной пилот только после проверки безопасного состояния отдельного разрешённого пакета.'),
                ],
              ),
            ], focus: true),
            nodeCard([
              nodeSection(Icons.compare_arrows, 'Изменение показателей'),
              if (delta('ramAvailableKb') != null)
                Text('Доступная RAM: ${delta('ramAvailableKb')}'),
              if (delta('diskAvailableKb') != null)
                Text('Свободно на диске: ${delta('diskAvailableKb')}'),
              nodeNote(delta('ramAvailableKb') == null && delta('diskAvailableKb') == null
                ? 'Нужно два валидных замера с одним отпечатком прошивки. Обновите диагностику для сравнения.'
                : 'Разница с начальным замером, не доказательство эффекта оптимизации.'),
              const SizedBox(height: 8),
              inspectButton(),
              TextButton(onPressed: busy ? null : () => update(() {
                baseline = report; baselineNumber = sampleNumber;
              }), child: const Text('Сделать текущий замер исходным')),
            ]),
          ],
          historyCard(),
        ];
        List<Widget> appView() => [
          nodeCard([
            nodeSection(Icons.apps, 'Приложения телевизора'),
            if (report == null) ...[
              nodeNote('Выполните диагностику, чтобы получить список сторонних приложений.'),
              const SizedBox(height: 8), inspectButton(),
            ] else ...[
              nodeNote('Сторонних: ${count('userCount')} · системных: ${count('systemCount')}'),
              nodeNote('Только сторонние пакеты. Для известных показано название; состояние включения не проверялось.'),
              TextFormField(initialValue: filter,
                decoration: const InputDecoration(prefixIcon: Icon(Icons.search), labelText: 'Имя или пакет'),
                onChanged: (value) => update(() { filter = value; appLimit = 20; })),
              const SizedBox(height: 8),
              if (apps.isEmpty)
                Text(value('userCount') == null ? 'Список недоступен' :
                  query.isEmpty ? 'Сторонних приложений не найдено' : 'Нет совпадений'),
              for (final app in apps.take(appLimit))
                ListTile(dense: true, contentPadding: EdgeInsets.zero,
                  leading: const Icon(Icons.apps_outlined),
                  title: Text(appName(app), style: const TextStyle(fontWeight: FontWeight.w600)),
                  subtitle: Text(knownApps.containsKey(app)?app:'Названия нет · идентификатор пакета', style: const TextStyle(color: dim, fontSize: 12)),
                  onTap: busy ? null : () => showAppInfo(app),
                  trailing: IconButton(onPressed: busy ? null : () => showAppInfo(app),
                    icon: const Icon(Icons.chevron_right), tooltip: 'Сведения в телефоне')),
              if (apps.length > appLimit) TextButton(
                onPressed: () => update(() { appLimit += 20; }),
                child: Text('Показать ещё · ${apps.length - appLimit}')),
              if (report?['truncated'] == true) nodeNote('Список ограничен первыми 256 записями категории.'),
            ],
          ]),
        ];
        List<Widget> remoteView() => [
          RemotePad(key:ValueKey('remote-$id'),native:native,id:id,enabled:!busy,
            openStorage:busy?null:()=>perform('tvSettings','STORAGE'),
            openApps:busy?null:()=>perform('tvSettings','APPS')),
        ];
        const tabs = ['Обзор', 'Оптимизация', 'Приложения', 'Пульт'];
        final pages = [overview, optimizationView, appView, remoteView];
        return Scaffold(
          appBar: AppBar(
            leading: IconButton(onPressed: () => Navigator.pop(ctx),
              icon: const Icon(Icons.arrow_back), tooltip: 'Закрыть'),
            title: Text('${section==3?'Пульт':'Управление ТВ'} · ${tv['name'] ?? 'Телевизор'}', overflow: TextOverflow.ellipsis),
          ),
          body: SafeArea(
            top: false,
            child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 4, 16, 6),
                child: Wrap(spacing: 7, runSpacing: 3, children: [
                  for (int i = 0; i < tabs.length; i++) ChoiceChip(
                    label: Text(tabs[i]), selected: i == section,
                    onSelected: busy ? null : (selected) { if (selected) update(() { section = i; }); },
                  ),
                ]),
              ),
              if (busy) const LinearProgressIndicator(),
              if(section==3) Expanded(child:remoteView().single)
              else Expanded(child: ListView(key: ValueKey(section),
                padding: const EdgeInsets.fromLTRB(16, 10, 16, 20), children: [
                  if (statusText.isNotEmpty || busy) Padding(
                    padding: const EdgeInsets.only(bottom: 8),
                    child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                      if (statusText.isNotEmpty) Text(statusText, style: const TextStyle(color: dim)),
                      if (busy) TextButton(onPressed: () async {
                        try { await native.invokeMethod('cancelAdb'); } catch (_) {}
                      }, child: const Text('Отменить операцию')),
                    ]),
                  ),
                  ...pages[section](),
                ])),
            ]),
          ),
        );
      }),
    ));
    if (busy) {
      try { await native.invokeMethod('cancelAdb'); } catch (_) {}
    }
    await refresh();
  }

  Future<void> addTv({String host = '', int port = 5555, Json? edit}) async {
    final name = TextEditingController(
      text: edit?['name'] ?? 'Телевизор ${tvs.length + 1}',
    );
    final ip = TextEditingController(text: edit?['host'] ?? host);
    final tcp = TextEditingController(text: (edit?['port'] ?? port).toString());
    final pairPort = TextEditingController(), code = TextEditingController();
    String hint = '';
    bool pairing = false;
    final id = edit?['id'] ?? newId();
    Json values() => {
      'name': name.text.trim(),
      'host': ip.text.trim(),
      'port': int.tryParse(tcp.text) ?? 0,
      'id': id,
    };
    final tv = await showModalBottomSheet<Json>(
      context: context,
      isScrollControlled: true,
      useSafeArea: true,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, update) => SingleChildScrollView(
          padding: EdgeInsets.fromLTRB(
            20,
            18,
            20,
            24 + MediaQuery.viewInsetsOf(ctx).bottom,
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              nodeTitle('Подключение ТВ'),
              nodeNote(
                'На ТВ включите отладку по сети. Для обычной отладки оставьте 5555. Для режима с кодом укажите порт подключения с главного экрана отладки.',
              ),
              field(name, 'Название'),
              field(ip, 'IP телевизора', num: true),
              field(tcp, 'Порт подключения', num: true),
              ExpansionTile(
                title: const Text('Сопряжение по коду'),
                tilePadding: EdgeInsets.zero,
                children: [
                  field(pairPort, 'Порт из окна с кодом', num: true),
                  field(code, 'Одноразовый код', num: true),
                  TextButton(
                    onPressed: pairing
                        ? null
                        : () async {
                            update(() {
                              hint = 'Выполняется сопряжение…';
                              pairing = true;
                            });
                            try {
                              await native.invokeMethod('pair', {
                                ...values(),
                                'pairPort': int.tryParse(pairPort.text) ?? 0,
                                'code': code.text.trim(),
                              });
                              hint = 'Сопряжение готово. Нажмите «Сохранить».';
                            } on PlatformException catch (e) {
                              hint = e.message ?? 'Ошибка подключения';
                            }
                            if (ctx.mounted) {
                              update(() {
                                pairing = false;
                              });
                            }
                          },
                    child: const Text('Связать устройства'),
                  ),
                ],
              ),
              if (hint.isNotEmpty) nodeNote(hint),
              button('Сохранить', Icons.done, () {
                final v = values();
                if (!privateV4(v['host']) ||
                    v['name'] == '' ||
                    v['port'] < 1 ||
                    v['port'] > 65535) {
                  update(() {
                    hint = 'Проверьте имя, локальный IPv4 и порт';
                  });
                  return;
                }
                Navigator.pop(ctx, v);
              }),
            ],
          ),
        ),
      ),
    );
    if (tv == null) return;
    if (tvs.any((v) => v['host'] == tv['host'] && v['id'] != id)) {
      message('Этот ТВ уже добавлен');
      return;
    }
    if (edit == null) {
      tvs.add(tv);
      selectedTvId=tv['id'] as String;
      allTvDefaults=false;
    } else {
      adbChecks.remove(id);
      tvClientChecks.remove(id);
      edit.addAll(tv);
    }
    await save('tvs', tvs);
    await persistDeviceScope();
    render();
  }

  Future<void> discover() async {
    final found = await native.invokeMapMethod<String, int>('discover') ?? {};
    operation = '';
    render();
    if (!mounted) return;
    if (found.isEmpty) {
      final manual = await confirm(
        'Телевизоры не обнаружены',
        'Проверьте, что ТВ и телефон в одной доступной локальной сети, а сетевая отладка ТВ включена. Гостевая сеть может блокировать связь. Можно проверить точный IP вручную.',
        'Ввести IP',
      );
      if (manual) await addTv();
      return;
    }
    final pick = await showDialog<String>(
      context: context,
      builder: (ctx) => SimpleDialog(
        title: const Text('Найденные адреса ТВ'),
        children: [
          for (final e in found.entries)
            SimpleDialogOption(
              onPressed: () => Navigator.pop(ctx, e.key),
              child: Text('${e.key}  ·  порт ${e.value}'),
            ),
          SimpleDialogOption(
            onPressed: () => Navigator.pop(ctx, ''),
            child: const Text('Указать адрес вручную'),
          ),
        ],
      ),
    );
    if (pick != null) await addTv(host: pick, port: found[pick] ?? 5555);
  }

  Future<void> addUrl([String init = '', int? replace]) async {
    final input = TextEditingController(text: init);
    if (replace == null) {
      final yes = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
          title: const Text('Своя ссылка'),
          content: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              nodeNote(
                'Укажите адрес доверенного расширения .js. Скрипт получит доступ к данным Lampa. Будет добавлен в выбранный профиль.',
              ),
              field(input, 'Адрес .js'),
            ],
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx),
              child: const Text('Отмена'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('Загрузить'),
            ),
          ],
        ),
      );
      if (yes != true) return;
    }
    final url = checkedUrl(input.text, plugin: true);
    final js = await fetchText(url);
    if (js.trim().isEmpty || js.trimLeft().startsWith('<')) {
      throw const FormatException('По адресу нет JavaScript');
    }
    final p = {
      'name': Uri.parse(url).pathSegments.last,
      'url': url,
      'source': js,
    };
    final data = List.of(plugins);
    if (replace == null) {
      await addScopedPlugin(p,extensionTvId);
      return;
    } else {
      if (js == plugins[replace]['source']) {
        message('Уже актуальная версия');
        return;
      }
      if (!await confirm('Обновить расширение?', url, 'Обновить')) return;
      data[replace] = {...p, 'enabled': plugins[replace]['enabled'] != false};
    }
    await publish({'plugins': data});
  }

  Widget field(
    TextEditingController c,
    String label, {
    bool num = false,
    bool secret = false,
  }) => Padding(
    padding: const EdgeInsets.only(top: 10),
    child: TextField(
      controller: c,
      keyboardType: num
          ? const TextInputType.numberWithOptions(decimal: true)
          : TextInputType.text,
      autocorrect: false,
      enableSuggestions: false,
      obscureText: secret && mask,
      decoration: InputDecoration(
        labelText: label,
        suffixIcon: secret
            ? IconButton(
                onPressed: () => setState(() => mask = !mask),
                icon: Icon(
                  mask
                      ? Icons.visibility_outlined
                      : Icons.visibility_off_outlined,
                ),
              )
            : null,
      ),
    ),
  );
  Widget button(String text, IconData icon, VoidCallback press) =>
      nodeButton(text, icon, operation.isEmpty ? press : null);

  void openTvExtensions(Json tv) {
    selectedTvId=tv['id'] as String;
    allTvDefaults=false;
    openPage(OmniPage.extensions, rememberOrigin: true);
    unawaited(persistDeviceScope());
  }

  Future<void> setScopedPlugin(Map plugin,bool enabled,String? id) async {
    if(id==null){await togglePlugin(plugin,enabled);return;}
    final all=cleanTvOverrides(config['tvOverrides'],plugins);
    final row=tvOverrides(config,id);
    row[plugin['url'] as String]=enabled;
    all[id]=row;
    await publish({'tvOverrides':all});
  }

  Future<void> clearScopedPlugin(Map plugin,String id) async {
    final all=cleanTvOverrides(config['tvOverrides'],plugins);
    final row=tvOverrides(config,id);
    if(row.remove(plugin['url'])==null)return;
    if(row.isEmpty){all.remove(id);}else{all[id]=row;}
    await publish({'tvOverrides':all});
  }

  Future<void> addScopedPlugin(Json plugin,String? id) async {
    if(id==null){await publish({'plugins':[...plugins,plugin]});return;}
    final patch=starterPatch(config,id,[plugin]);
    if(patch!=null)await publish(patch);
  }

  String tvReplyTitle(Json tv) {
    final id = tv['id'] as String;
    if (!stateFresh) return 'Нет свежих данных';
    if (!running) return 'Сервер недоступен';
    if (tvClientChecks[id]?['status']=='absent') return 'Lampa не установлена';
    if (tvRecentlyConnected(id)) return 'Lampa на связи';
    if (state['linked.$id'] != true) return 'ТВ не привязан';
    return 'Lampa не ответила';
  }

  Map? currentTvProbe(Json tv) {
    if (!stateFresh) return null;
    final report = state['link.${tv['id']}'];
    if (report is! Map) return null;
    final target = report['tvIp'];
    // A saved change of address invalidates the historical reverse probe.
    if (target is String && target.isNotEmpty && target != tv['host']) return null;
    return report;
  }

  String linkProbeDescription(dynamic value) {
    switch (value) {
      case 'confirmed': return 'Профиль подтверждён на ТВ.';
      case 'profile_pending': return 'ТВ ответил, профиль ожидает применения.';
      case 'profile_error': return 'ТВ сообщил об ошибке профиля.';
      case 'tls_ready': return 'Сеть доступна, ожидаем ответ Lampa.';
      case 'tcp_failed': return 'ТВ не смог подключиться к серверу.';
      case 'tls_failed': return 'Не подтверждено защищённое соединение.';
      case 'ticket_failed': return 'ТВ не подтвердил привязку.';
      case 'network_changed': return 'Сеть изменилась во время проверки.';
      default: return 'Ответ Lampa пока не подтверждён.';
    }
  }

  String tvProfileNote(Json tv) {
    final id = tv['id'] as String;
    if (!tvRecentlyConnected(id)) return 'Профиль: нет свежего подтверждения';
    final ack = state['ack.$id'];
    return syncStatus(ack is String ? ack : null, config['rev']);
  }

  Future<void> repairTv(Json tv) async {
    if (await confirm('Восстановить связь с ${tv['name']}?',
      'Проверим установленный клиент и привязку. APK не переустанавливается. Результат покажем после проверки.',
      'Восстановить')) {
      await run('Подготовка…', () => deploy(tv, 'link'));
    }
  }

  Future<void> promptOpenLampa(Json tv) async {
    if (await confirm('Откройте Lampa на ${tv['name']}',
      'На телевизоре откройте клиент NODE01 / Lampa. Затем нажмите «Проверить», чтобы обновить состояние. Если ответа нет, откройте диагностику ниже.',
      'Проверить')) await refresh();
  }

  DashboardAction tvAction(Json tv) {
    final id = tv['id'] as String;
    final package = tvClientChecks[id]?['status'];
    if (!stateFresh) return actionSpec('Обновить состояние', Icons.refresh, refresh);
    if (!running) {
      if (serverActive) return actionSpec('Проверить сервер', Icons.dns_outlined, openServerOverview);
      return actionSpec('Запустить сервер', Icons.play_arrow_rounded,
        () => run('Запускаем сервер…', applyServerSettings));
    }
    if (package == 'absent') return actionSpec('Установить Lampa', Icons.install_desktop,
      () => installWithChoice(tv, 'install'));
    if (package == 'outdated') return actionSpec('Обновить Lampa', Icons.system_update_alt,
      () => installWithChoice(tv, 'update'));
    if (tvRecentlyConnected(id)) {
      if (state['ack.$id'] == '${config['rev']}:ok') {
        if (!journeyFor(tv).sourcesReady) {
          return actionSpec('Настроить источники', Icons.movie_filter_outlined,
            openSourceSettings);
        }
        return actionSpec('Открыть пульт', Icons.gamepad_outlined,
          () => tvToolbox(tv, initialSection: 3));
      }
      if (state['ack.$id'] == '${config['rev']}:error') {
        return actionSpec('Проверить расширения', Icons.extension_outlined,
          () => openTvExtensions(tv));
      }
      return actionSpec('Проверить профиль на ТВ', Icons.open_in_new, () => promptOpenLampa(tv));
    }
    final linkState = currentTvProbe(tv)?['linkState'];
    if (package == 'current' && (state['linked.$id'] != true ||
      ['ticket_failed', 'tls_failed'].contains(linkState))) {
      return actionSpec('Восстановить связь', Icons.link, () => repairTv(tv));
    }
    if (package != null || tv['installed'] == true || state['linked.$id'] == true) {
      return actionSpec('Открыть Lampa на ТВ', Icons.open_in_new, () => promptOpenLampa(tv));
    }
    return actionSpec('Проверить состояние клиента', Icons.search,
      () => run('Проверяем порт…', () => checkTvClient(tv)));
  }


  DashboardAction actionSpec(String label, IconData icon, VoidCallback press) =>
      (label:label, icon:icon, press:press);

  Widget tvPrimaryAction(Json tv) {
    final action=tvAction(tv);
    return button(action.label,action.icon,action.press);
  }

  SetupJourney journeyFor(Json? tv) {
    final id=tv?['id'] as String?;
    final checked=id==null?null:tvClientChecks[id]?['status'];
    return viewingJourney(state:state, config:config, fresh:stateFresh,
      tvId:id, clientStatus:checked is String ? checked : null);
  }

  void openServerOverview() => openPage(OmniPage.station,rememberOrigin:true);
  void openStationControls() => openPage(OmniPage.station, rememberOrigin: true);

  void openSourceSettings() => openPage(OmniPage.sources, rememberOrigin: currentPage.tab != OmniTab.cinema);

  DashboardAction nextSetupAction(SetupJourney journey, Json? tv) {
    switch(journey.next) {
      case SetupNext.refresh:
        return actionSpec('Обновить состояние', Icons.refresh, refresh);
      case SetupNext.server:
        return actionSpec('Настроить сервер', Icons.dns_outlined, openStationControls);
      case SetupNext.television:
      case SetupNext.profile:
        if(tv!=null)return tvAction(tv);
        return actionSpec('Найти телевизор', Icons.radar,
          () => run('Ищем ТВ в домашней сети…',discover));
      case SetupNext.sources:
        return actionSpec('Настроить источники', Icons.movie_filter_outlined,openSourceSettings);
      case SetupNext.playback:
        return actionSpec('Открыть диагностику', Icons.fact_check_outlined, () {
          openPage(OmniPage.diagnostics, rememberOrigin: true);
        });
    }
  }

  Future<void> openSetupJourney() async {
    if(operation.isNotEmpty)return;
    final tv=selectedTv, journey=journeyFor(selectedTv);
    final recommended=nextSetupAction(journey,tv);
    final follow=await showModalBottomSheet<bool>(
      context:context,isScrollControlled:true,useSafeArea:true,
      builder:(_)=>SetupJourneySheet(journey:journey,action:recommended.label,
        tvName:tv?['name']?.toString()));
    if(!mounted||follow!=true||operation.isNotEmpty)return;
    // A background state refresh or selection must not silently change the
    // action the user chose while the guide was visible.
    final updated=journeyFor(selectedTv), next=nextSetupAction(updated,selectedTv);
    if(tv?['id']!=selectedTv?['id']||updated.next!=journey.next||next.label!=recommended.label){
      message('Состояние изменилось. Проверьте следующий шаг ещё раз.');
      return;
    }
    next.press();
  }

  Widget setupGuideButton() => TextButton.icon(
    key:const ValueKey('viewing-journey'),
    onPressed:operation.isEmpty?openSetupJourney:null,
    icon:const Icon(Icons.route_outlined),label:const Text('Проверить готовность просмотра'));

  Widget firstSetupCard() {
    final journey=journeyFor(null), action=nextSetupAction(journey,null);
    return StationCard(children:[
      const StationHeading('Подключите телевизор','Первый запуск'),
      nodeNote(journey.steps.first.detail),
      nodeNote('Подключите телефон и Android TV к одной домашней сети. На своём ТВ включите сетевую отладку.'),
      button(action.label,action.icon,action.press),
      setupGuideButton(),
      Wrap(alignment:WrapAlignment.center,spacing:6,children:[
        if(action.label!='Найти телевизор')
          TextButton(onPressed:operation.isEmpty ? () => run('Ищем ТВ в домашней сети…',discover) : null,
            child:const Text('Найти телевизор')),
        TextButton(onPressed:operation.isEmpty?addTv:null,child:const Text('Добавить по IP')),
      ]),
    ]);
  }

  Future<void> editOrForgetTv(Json tv, String action) async {
    if (action == 'edit') {
      await addTv(edit: tv);
      return;
    }
    try {
      final change = await native.invokeMethod('tvChangeHistory', {'id':tv['id']});
      if (change is Map && change['active'] == true) {
        await confirm('Есть изменение ТВ', 'Сначала верните исходное состояние в TV Toolbox.', 'Понятно');
        return;
      }
    } catch (_) {
      await confirm('Журнал недоступен', 'Не удалось проверить состояние изменений. Отвязка отменена.', 'Понятно');
      return;
    }
    if (!await confirm('Отвязать ТВ?',
      'Клиент останется на ТВ, но доступ к серверу будет отозван. Для восстановления потребуется повторная привязка.',
      'Отвязать')) return;
    await run('Сохраняем…', () async {
      final all = cleanTvOverrides(config['tvOverrides'], plugins);
      if (all.remove(tv['id']) != null) await publish({'tvOverrides': all});
      await native.invokeMethod('forget', {'id': tv['id']});
      adbChecks.remove(tv['id']);
      tvClientChecks.remove(tv['id']);
      tvs.remove(tv);
      if (selectedTvId == tv['id']) {
        selectedTvId = selectedTv?['id'] as String?;
        allTvDefaults = true;
      }
      await save('tvs', tvs);
      await persistDeviceScope();
      render();
    });
  }

  Widget televisionCard(Json tv) {
    final id = tv['id'] as String;
    final recent = tvRecentlyConnected(id);
    final package = tvClientChecks[id]?['status'];
    final ack = recent ? state['ack.$id'] : null;
    final probe = currentTvProbe(tv);
    final primaryCheck = stateFresh && running && package == null &&
      tv['installed'] != true && state['linked.$id'] != true;
    final profileObserved=recent && package!='absent' && package!='outdated' &&
      ['${config['rev']}:ok','${config['rev']}:error'].contains(ack);
    final primaryExtensions=profileObserved && ack=='${config['rev']}:error';
    final remoteFirst=profileObserved && !primaryExtensions && journeyFor(tv).sourcesReady;
    final cardTitle=tv['name'].toString();
    return Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
      StationCard(children:[
      Row(crossAxisAlignment:CrossAxisAlignment.start,children:[
        Expanded(child: tvs.length>1 ? InkWell(
          key:const ValueKey('television-scope'),
          borderRadius:BorderRadius.circular(12),
          onTap: operation.isEmpty ? () => chooseTelevision() : null,
          child:StationHeading('$cardTitle ▾',tvReplyTitle(tv),color:recent?cyan:dim),
        ) : StationHeading(cardTitle,tvReplyTitle(tv),color:recent?cyan:dim)),
        PopupMenuButton<String>(
          enabled: operation.isEmpty,
          tooltip: 'Действия ТВ',
          icon: const DecoratedBox(
            decoration: BoxDecoration(color: Color(0x99080b13), shape: BoxShape.circle),
            child: Padding(padding: EdgeInsets.all(5), child: Icon(Icons.more_horiz, size: 21)),
          ),
          onSelected: (value) => editOrForgetTv(tv, value),
          itemBuilder: (_) => const [
            PopupMenuItem(value: 'edit', child: Text('Изменить')),
            PopupMenuItem(value: 'remove', child: Text('Отвязать')),
          ],
        ),
      ]),
      const Divider(height:24),
      nodeLabel('Приложение на ТВ'),
      nodeNote(tvClientSummary(tv)),
      if (!primaryCheck)
        TextButton.icon(
          key: const ValueKey('tv-version-check'),
          onPressed: operation.isEmpty ? () => run('Проверяем версию клиента…', () => checkTvClient(tv)) : null,
          icon: const Icon(Icons.system_update_alt),
          label: Text(package == null ? 'Проверить состояние клиента' : 'Проверить версию ещё раз'),
        ),
      if (package == null)
        nodeNote('Проверка версии покажет, нужно ли обновить приложение. Сервер и настройки не изменятся.'),
      const Divider(height:24),
      if(!recent && package!='absent')nodeNote(!stateFresh ? 'Обновите данные перед действиями.' :
        !running ? 'Сначала запустите сервер на телефоне.' :
        state['linked.$id'] != true ? 'Привяжите клиент к серверу.' : 'Откройте приложение на ТВ.'),
      if (recent || !stateFresh) Text(tvProfileNote(tv),style:TextStyle(
        color:primaryExtensions ? Colors.amber : ink,fontSize:14,fontWeight:FontWeight.w500)),
      if (remoteFirst)
        KeyedSubtree(key:const ValueKey('tv-remote-entry'),child:tvPrimaryAction(tv))
      else tvPrimaryAction(tv),
      setupGuideButton(),
      ]),
      nodeCard([
      if (stateFresh && state['linked.$id'] == true) ...[
        if(!remoteFirst) ListTile(
          key: const ValueKey('tv-remote-entry'),
          dense: true, contentPadding: EdgeInsets.zero,
          leading: const Icon(Icons.gamepad_outlined, color: accent),
          title: const Text('Пульт'),
          subtitle: const Text('Клавиши и громкость'),
          trailing: const Icon(Icons.chevron_right),
          onTap: operation.isEmpty ? () => tvToolbox(tv, initialSection: 3) : null,
        ),
        ListTile(
          key: const ValueKey('tv-optimization-entry'),
          dense: true, contentPadding: EdgeInsets.zero,
          leading: const Icon(Icons.speed_outlined, color: accent),
          title: const Text('Оптимизация ТВ'),
          subtitle: const Text('Проверка и безопасные изменения'),
          trailing: const Icon(Icons.chevron_right),
          onTap: operation.isEmpty ? () => tvToolbox(tv, initialSection: 1) : null,
        ),
      ],
      if (!primaryExtensions)
        ListTile(
          contentPadding: EdgeInsets.zero, dense: true,
          leading: const Icon(Icons.extension_outlined, color: accent),
          title: const Text('Расширения для этого ТВ'),
          trailing: const Icon(Icons.chevron_right),
          onTap: operation.isEmpty ? () => openTvExtensions(tv) : null,
        ),
      ListTile(
        dense: true, contentPadding: EdgeInsets.zero,
        leading: const Icon(Icons.info_outline, color: accent),
        title: const Text('Управление телевизором'),
        subtitle: const Text('Сведения о ТВ и приложения'),
        trailing: const Icon(Icons.chevron_right),
        onTap: operation.isEmpty && stateFresh && state['linked.$id'] == true
          ? () => tvToolbox(tv) : null,
      ),
      ExpansionTile(
        key: const ValueKey('tv-details'),
        tilePadding: EdgeInsets.zero,
        childrenPadding: EdgeInsets.zero,
        title: const Text('Связь и диагностика'),
        children: [
          if (profileObserved)
            nodeNote(managedExtensionSummary(config, id, ack is String ? ack : null)),
          if (probe != null) nodeNote(linkProbeDescription(probe['linkState'])),
          if (probe != null && probe['routeHint'] == 'different_prefix')
            nodeNote('Телефон и ТВ в разных подсетях. Проверьте доступ между ними.'),
          if (probe != null && probe['routeHint'] == 'different_interface')
            nodeNote('Для ТВ выбран другой сетевой интерфейс. Проверьте Wi‑Fi и VPN.'),
          if (adbChecks[id] != null) nodeNote('Последняя операция: ${adbChecks[id]}'),
          if (package == 'current')
            TextButton.icon(
              onPressed: operation.isEmpty ? () => installWithChoice(tv, 'profile') : null,
              icon: const Icon(Icons.auto_awesome_outlined),
              label: const Text('Настроить стартовый набор'),
            ),
          if (package == 'current' && !recent &&
            !(state['linked.$id'] != true || ['ticket_failed', 'tls_failed'].contains(probe?['linkState'])))
            TextButton.icon(
              onPressed: operation.isEmpty ? () => repairTv(tv) : null,
              icon: const Icon(Icons.link), label: const Text('Восстановить связь')),
          TextButton.icon(
            onPressed: operation.isEmpty ? () => run('Проверяем порт ТВ…', () async {
              final error = await native.invokeMethod<String>('checkTv', tv);
              adbChecks[id] = error == '' ? 'Порт ADB доступен · авторизация не проверялась'
                : error ?? 'Не удалось проверить порт ТВ';
            }) : null,
            icon: const Icon(Icons.network_check), label: const Text('Проверить связь ADB'),
          ),
          if (recent && state['peer.$id'] is String && state['peer.$id'] != tv['host'])
            nodeNote('Адрес последнего ответа: ${state['peer.$id']}'),
          if (stateFresh && state['lan.mbps.$id'] is num)
            nodeNote('Последний LAN-тест телефон → ТВ: ${(state['lan.mbps.$id'] as num).toStringAsFixed(1)} Мбит/с · подключение ${state['lan.setupMs.$id']} мс')
          else nodeNote('Локальный LAN-тест: «NODE01 · Скорость сети (локальная)» на ТВ'),
          TextButton.icon(
            onPressed: operation.isEmpty ? () => run('Готовим диагностику…', () async {
              final report = await native.invokeMethod<String>('diagnostics') ?? '';
              await Clipboard.setData(ClipboardData(text: report));
              message('Диагностика скопирована');
            }) : null,
            icon: const Icon(Icons.content_copy), label: const Text('Копировать диагностику')),
        ],
      ),
      ]),
    ]);
  }

  Widget myTelevision(Json tv) {
    final id=tv['id'] as String;
    final available=foreground&&operation.isEmpty&&!toolkitCovered;
    final linked=available&&stateFresh&&state['linked.$id']==true;
    void connection(){
      if(!mounted||!foreground||selectedTv?['id']!=id)return;
      closeToolkit();setState(()=>toolkitConnectionId=id);
    }
    if(toolkitConnectionId==id)return Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
      Align(alignment:Alignment.centerLeft,child:TextButton.icon(
        onPressed:(){setState(()=>toolkitConnectionId=null);unawaited(refresh());},
        icon:const Icon(Icons.arrow_back),label:const Text('Мой телевизор'))),
      televisionCard(tv),
    ]);
    return TvToolkitCard(key:const ValueKey('tv-toolkit-card'),id:id,name:tv['name']?.toString()??'Телевизор',duplicateLabel:sameNameNote(tv),
      state:state, fresh:stateFresh&&foreground&&!toolkitCovered,
      onChoose:tvs.length>1&&available?()=>chooseTelevision():null,
      // Same gate as the existing saved-TV section. Entering the old
      // RemotePad renders controls only; it sends no ADB request by itself.
      onRemote:!available?null:linked?()=>toolkitRoute(()=>tvToolbox(tv,initialSection:3)):()=>toolkitRoute(()async{
        // Opening this shortcut never sends a key. An authenticated inbound
        // profile does not bind the reverse ADB transport to this physical TV.
        final settings=await showDialog<bool>(context:context,builder:(ctx)=>AlertDialog(scrollable:true,
          title:const Text('Управление телевизором'),
          content:const Text('Пульт использует ADB. Ответ приложения на ТВ сам по себе не подтверждает этот канал. Для настройки откройте «Подробнее → Подключение». Кнопки на ТВ не отправлялись.'),
          actions:[TextButton(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Закрыть')),
            FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:const Text('Настроить подключение'))]));
        if(settings==true)connection();
      }),
      onFiles:available?(){toolkitFileTarget=id;openPage(OmniPage.files,rememberOrigin:true);}:null,
      onCheck:available?()=>toolkitRoute(openViewingCheck):null,
      onApps:linked?()=>toolkitRoute(()=>tvToolbox(tv,initialSection:2)):null,
      onHistory:linked?()=>toolkitRoute(()=>tvToolbox(tv,initialSection:1)):null,
      onConnect:available?connection:null,
      onSources:available?openSourceSettings:null);
  }

  List<Widget> televisions() => [
    if (tvs.isEmpty) firstSetupCard(),
    if(tvs.isNotEmpty&&selectedTv==null)nodeCard([
      nodeSection(Icons.tv,'Выберите телевизор'),
      nodeNote('Управление начнётся только после выбора конкретного устройства.'),
      nodeButton('Выбрать телевизор',Icons.tv,operation.isEmpty?()=>chooseTelevision():null),
    ]),
    if (selectedTv != null) ...[
      if(tvToolkitEnabled) myTelevision(selectedTv!) else televisionCard(selectedTv!),
      if (tvs.length == 1)
        TextButton.icon(
          onPressed: operation.isEmpty ? () => run('Ищем ТВ…', discover) : null,
          icon: const Icon(Icons.add), label: const Text('Добавить телевизор')),
    ],

  ];
  IconData statusIcon(dynamic level) => level == 'ok'
      ? Icons.check_circle_outline
      : level == 'warn' ? Icons.error_outline : Icons.remove_circle_outline;
  Color statusColor(dynamic level) => level == 'ok'
      ? successColor : level == 'warn' ? Colors.amber : dim;

  Widget metricPill(IconData icon, String text) => Container(
    padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 7),
    decoration: BoxDecoration(
      color: metricBackground,
      borderRadius: BorderRadius.circular(14),
      border: Border.all(color: edge),
    ),
    child: Row(mainAxisSize: MainAxisSize.min, children: [
      Icon(icon, color: cyan, size: 15),
      const SizedBox(width: 6),
      Text(text, style: const TextStyle(color: ink, fontWeight: FontWeight.w600, fontSize: 12)),
    ]),
  );

  Widget serviceStatus(Json row) => ListTile(
    contentPadding: EdgeInsets.zero,
    dense: true,
    leading: Icon(statusIcon(row['level']), color: statusColor(row['level'])),
    title: Text(row['name'] as String),
    subtitle: Text(row['detail'] as String),
  );

  Widget resourceTile(
    String label,
    String value,
    String sub,
    IconData icon, {
    double? fraction,
  }) => Container(
    padding: const EdgeInsets.all(12),
    decoration: BoxDecoration(
      borderRadius: BorderRadius.circular(16),
      border: Border.all(color: edge),
      color: chartBackground,
    ),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Icon(icon, size: 16, color: accent),
            const SizedBox(width: 6),
            Expanded(
              child: Text(
                label,
                style: const TextStyle(color: dim, fontSize: 12),
              ),
            ),
          ],
        ),
        const SizedBox(height: 8),
        Text(
          value,
          style: const TextStyle(fontSize: 22, fontWeight: FontWeight.w700,
            fontFeatures:[FontFeature.tabularFigures()]),
        ),
        Text(sub, style: const TextStyle(fontSize: 11, color: dim)),
        if (fraction != null) ...[
          const SizedBox(height: 8),
          LinearProgressIndicator(
            value: fraction.clamp(0.0, 1.0).toDouble(),
            minHeight: 4,
            borderRadius: BorderRadius.circular(4),
          ),
        ],
      ],
    ),
  );

  Widget moduleLoad(String title, String key) {
    final raw = currentMetrics['moduleMetrics'];
    final row = raw is Map ? raw[key] : null;
    final rss = row is Map ? LoadPoint.number(row['rssMb']) : null;
    final cpu = row is Map ? LoadPoint.number(row['cpu']) : null;
    final count = row is Map ? LoadPoint.number(row['count']) : null;
    return ListTile(
      dense: true,
      contentPadding: EdgeInsets.zero,
      leading: Icon(Icons.memory, size: 19, color: count == null ? dim : accent),
      title: Text(title),
      subtitle: Text(count == null
          ? 'Нет измерения группы'
          : 'CPU: ${cpu == null ? "—" : "${cpu.toStringAsFixed(1)}%"} · RAM: ${rss == null ? "—" : "${rss.toInt()} МБ"} · процессов: ${count.toInt()}'),
    );
  }

  List<Widget> loadCharts({bool oled = false}) {
    final points = loadHistory.points;
    final current = metricsFresh ? metrics : const {};
    return [
      LoadChart(points: points, title: 'CPU NODE01', value: metricNumber(current, 'appCpu', digits: 1), unit: '%',
        primary: (p) => p.cpu, color: loadCpu, minimumMax: 100, compact: oled, oled: oled),
      const SizedBox(height: 8),
      LoadChart(points: points, title: 'RAM NODE01', value: metricNumber(current, 'appRssMb'), unit: 'МБ RSS',
        primary: (p) => p.rss, color: loadRam, minimumMax: 256, compact: oled, oled: oled),
      const SizedBox(height: 8),
      LoadChart(points: points, title: 'Сеть · весь телефон',
        value: '${metricNumber(current, 'rxMbps', digits: 1)} / ${metricNumber(current, 'txMbps', digits: 1)}',
        unit: 'Мбит/с', primary: (p) => p.rx, secondary: (p) => p.tx,
        color: loadReceive, minimumMax: 10, compact: oled, oled: oled),
    ];
  }

  Future<void> setOledAwake(bool hold) async {
    final request = ++oledRequest;
    final active = oledMonitorOpen && foreground && mounted;
    try {
      final applied = await native.invokeMethod<bool>('oledScreen', {
        'enabled': active, 'keepAwake': active && hold,
      });
      if (!mounted || request != oledRequest) return;
      oledDimmed = active && applied == true && oledMonitorOpen && foreground;
      oledAwake = oledDimmed && hold;
    } catch (_) {
      if (!mounted || request != oledRequest) return;
      oledDimmed = false;
      oledAwake = false;
    }
    monitorRevision.value++;
  }

  Future<void> openOledMonitor() async {
    if (operation.isNotEmpty || oledMonitorOpen) return;
    oledMonitorOpen = true;
    scheduleMetrics();
    try {
      await setOledAwake(false);
      if (!mounted || !foreground) return;
      await Navigator.of(context).push<void>(MaterialPageRoute(
        fullscreenDialog: true,
        builder: (_) => ValueListenableBuilder<int>(
          valueListenable: monitorRevision,
          builder: (ctx, _, child) => NodeOledMonitor(
            metrics: metrics,
            history: loadHistory.points,
            fresh: metricsFresh,
            status: stateFresh ? headline : 'Нет свежих данных',
            dimmed: oledDimmed,
            keepAwake: oledAwake,
            onKeepAwake: setOledAwake,
            onClose: () => Navigator.pop(ctx),
            shift: loadHistory.points.isEmpty ? 0 :
                loadHistory.points.last.ms ~/ 15000 % 4,
          ),
        ),
      ));
    } finally {
      oledMonitorOpen = false;
      scheduleMetrics();
      await setOledAwake(false);
    }
  }

  Widget healthGuardPanel({bool controls = false}) {
    final h = stateFresh && state['health'] is Map ? state['health'] as Map : const {};
    final enabled = h['enabled'] == true;
    final critical = (h['critical'] as num?)?.toInt() ?? 0;
    final warnings = (h['warning'] as num?)?.toInt() ?? 0;
    final known = (h['known'] as num?)?.toInt() ?? 0;
    const causes = <int, String>{1: 'Температура батареи', 2: 'Тепловое состояние Android', 4: 'Свободная RAM', 8: 'Свободное место', 16: 'Низкий заряд', 32: 'CPU NODE01'};
    final severity = h['severity'];
    final description = severity == 'critical' ? 'Критическая нагрузка'
        : severity == 'warning' ? 'Есть предупреждения'
        : severity == 'ok' ? 'Норма'
        : severity == 'partial' ? 'Норма по доступным датчикам'
        : 'Нет свежего замера';
    return nodeCard([
      nodeSection(Icons.health_and_safety_outlined, 'Health Guard'),
      Text(description, style: TextStyle(fontWeight: FontWeight.w700,
        color: critical != 0 ? Colors.redAccent : warnings != 0 ? Colors.amber : null)),
      for (final e in causes.entries)
        if (((critical | warnings) & e.key) != 0)
          nodeNote('${(critical & e.key) != 0 ? 'Критично' : 'Внимание'} · ${e.value}'),
      if (known != 63 && known != 0) nodeNote('Часть показателей недоступна; это не означает, что с ними всё в порядке.'),
      if (h['deferred'] == true) nodeNote('Новые запуски модулей отложены. Текущие процессы не останавливаются системой защиты.'),
      if (h['backend'] == 'rust' || h['backend'] == 'java')
        nodeNote('Расчёт: ${h['backend'] == 'rust' ? 'Rust' : 'Java (резерв)'} · замер от ${h['sampleAgeSec']} с назад'),
      if(controls) SwitchListTile(
        contentPadding: EdgeInsets.zero,
        title: const Text('Защита от новых запусков'),
        subtitle: const Text('При критических показателях отложить запуск модулей. Предупреждения работают и без защиты.'),
        value: enabled,
        onChanged: stateFresh && operation.isEmpty ? (v) => run('Сохраняем режим Health Guard…', () async {
          await native.invokeMethod('healthGuard', {'enabled': v});
          await refresh();
        }) : null,
      ) else ...[
        nodeNote(enabled?'Защита включена':'Только предупреждения'),
        TextButton.icon(onPressed:()=>openPage(OmniPage.advanced,rememberOrigin:true),
          icon:const Icon(Icons.settings_outlined),label:const Text('Настройка защиты')),
      ],
    ]);
  }

  Map get currentMetrics => metricsFresh ? metrics : const {};
  num? metric(String key) => LoadPoint.number(currentMetrics[key]);
  String measure(String key, String unit, {int digits = 0}) {
    final v = metricNumber(currentMetrics, key, digits: digits);
    return v == '—' ? v : '$v $unit';
  }

  Widget resourcePanel() {
    final ramFree=metric('ramFreeMb'), ramTotal=metric('ramTotalMb'),
      diskFree=metric('diskFreeMb'),diskTotal=metric('diskTotalMb'),temp=metric('batteryTemp');
    String gb(num? v)=>v==null?'—':'${(v/1024).toStringAsFixed(1)} ГБ';
    double? used(num? free,num? total)=>free!=null&&total!=null&&total>0
        ? ((total-free)/total).clamp(0.0,1.0).toDouble():null;
    return nodeCard([
      nodeSection(Icons.monitor_heart_outlined, 'Нагрузка сейчас'),
      nodeNote(metricsFresh
        ? 'Телефон · каждые 3 с · последний замер: '+(lastMonitorSample?.toLocal().toString().substring(11,19)??'—')
        : 'Нет свежего замера. Неизвестные значения отмечены «—».'),
      const SizedBox(height:6),
      Row(children:[
        Expanded(child:OutlinedButton(
          style:OutlinedButton.styleFrom(padding:const EdgeInsets.symmetric(horizontal:3),minimumSize:const Size(0,48)),
          onPressed:()=>openPage(OmniPage.resourceCharts),child:const Text('Графики',maxLines:1,overflow:TextOverflow.ellipsis))),
        const SizedBox(width:6),
        Expanded(child:OutlinedButton(
          style:OutlinedButton.styleFrom(padding:const EdgeInsets.symmetric(horizontal:3),minimumSize:const Size(0,48)),
          onPressed:()=>openPage(OmniPage.resourceModules),child:const Text('Модули',maxLines:1,overflow:TextOverflow.ellipsis))),
        const SizedBox(width:6),
        Expanded(child:Tooltip(message:'OLED-монитор',child:OutlinedButton(
          style:OutlinedButton.styleFrom(padding:const EdgeInsets.symmetric(horizontal:3),minimumSize:const Size(0,48)),
          onPressed:openOledMonitor,child:const Text('OLED')))),
      ]),
      const SizedBox(height:8),
      LayoutBuilder(builder:(context,layout){
        final large=MediaQuery.textScalerOf(context).scale(14)>=19;
        final width=large||layout.maxWidth<250?layout.maxWidth:(layout.maxWidth-10)/2;
        return Wrap(spacing:10,runSpacing:10,children:[
          SizedBox(width:width,child:resourceTile('CPU NODE01',
            measure('appCpu','%',digits:1),'Доля всех ядер · процессы',Icons.speed,
            fraction:metric('appCpu')==null?null:metric('appCpu')!/100)),
          SizedBox(width:width,child:resourceTile('RAM телефона',
            gb(ramFree),ramTotal==null?'Свободно':'Свободно из ${gb(ramTotal)}',Icons.memory,
            fraction:used(ramFree,ramTotal))),
          SizedBox(width:width,child:resourceTile('RAM NODE01',
            measure('appRssMb','МБ'),'RSS видимых процессов',Icons.memory)),
          SizedBox(width:width,child:resourceTile('PSS процесса NODE01',
            measure('appPssMb','МБ'),'Процесс интерфейса; не сумма серверов',Icons.memory)),
          SizedBox(width:width,child:resourceTile('CPU устройства',
            '—','Общая загрузка недоступна',Icons.speed)),
          SizedBox(width:width,child:resourceTile('Батарея',
            measure('batteryTemp','°C',digits:1),
            '${measure('batteryPercent','%')}${currentMetrics['charging']==true?' · зарядка':''}',Icons.thermostat)),
          SizedBox(width:width,child:resourceTile('Сеть телефона',
            measure('rxMbps','Мбит/с',digits:1),
            'Приём · передача ${measure('txMbps','Мбит/с',digits:1)}',Icons.wifi)),
          SizedBox(width:width,child:resourceTile('Диск',
            gb(diskFree),diskTotal==null?'Свободно':'Свободно из ${gb(diskTotal)}',Icons.sd_storage_outlined,
            fraction:used(diskFree,diskTotal))),
        ]);
      }),
      if(currentMetrics['lowMemory']==true)
        const Padding(padding:EdgeInsets.only(top:8),child:Text('Android сообщает о нехватке памяти',style:TextStyle(color:Colors.amber))),
      if(temp!=null&&temp>=45)
        const Padding(padding:EdgeInsets.only(top:6),child:Text('Повышенная температура батареи',style:TextStyle(color:Colors.amber))),
      if((currentMetrics['thermal'] as int? ?? 0)>=3)
        const Padding(padding:EdgeInsets.only(top:6),child:Text('Android сообщает о повышенной тепловой нагрузке',style:TextStyle(color:Colors.amber))),
      TextButton.icon(onPressed:operation.isEmpty?() async {await collectMonitorMetrics();await refresh();}:null,icon:const Icon(Icons.refresh),
        label:const Text('Обновить показатели')),
    ]);
  }

  List<Widget> resourceChartsPage()=>[
    nodeCard([
      nodeSection(Icons.show_chart,'Динамика нагрузки'),
      nodeNote('До 6 минут фактических замеров на открытом мониторе. Пропуски не соединяются.'),
      ...loadCharts(),
      const SizedBox(height:8),
      LoadChart(points:loadHistory.points,title:'Свободная RAM телефона',
        value:metricNumber(currentMetrics,'ramFreeMb'),unit:'МБ',
        primary:(p)=>p.ramFree,color:loadRam,minimumMax:1024),
      const SizedBox(height:8),
      LoadChart(points:loadHistory.points,title:'Температура батареи',
        value:metricNumber(currentMetrics,'batteryTemp',digits:1),unit:'°C',
        primary:(p)=>p.batteryTemp,color:Colors.amberAccent,minimumMax:50),
    ]),
  ];

  List<Widget> resourceModulesPage()=>[
    nodeCard([
      nodeSection(Icons.dns_outlined,'Службы NODE01'),
      if(stateFresh) for(final row in serviceRows(state,config)) serviceStatus(row)
      else nodeNote('Нет свежего состояния служб.'),
      TextButton.icon(onPressed:openServerOverview,icon:const Icon(Icons.movie_outlined),
        label:const Text('Управление просмотром')),
    ]),
    nodeCard([
      nodeSection(Icons.memory,'Нагрузка модулей'),
      resourceTile('RAM процессов NODE01',measure('appRssMb','МБ'),
        metric('appProcessCount')==null||metric('appProcessCount')!<=0
          ? 'Нет доступных счётчиков'
          : 'Видимых процессов: ${metric('appProcessCount')!.toInt()} · сумма RSS',Icons.memory),
      nodeNote('RSS — память видимых процессов этого приложения. Общие страницы могут учитываться несколько раз. Это не уникальное потребление RAM.'),
      moduleLoad('TorrServer','torr'),moduleLoad('Prowlarr','parser'),moduleLoad('Lampac','online'),
      nodeNote('Только подтверждённые группы процессов. CPU — доля всех ядер; RAM — сумма RSS. «—» означает отсутствие доступного измерения.'),
    ]),
  ];

  Future<void> pairPanel() async {
    final admin = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Подключить браузер'),
        content: const Text(
          'Просмотр: только состояние и показатели. Управление: запуск/остановка онлайн и повтор запуска неисправных модулей. Выдавайте доступ только своим устройствам.',
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Отмена')),
          TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('Просмотр')),
          FilledButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('Управление')),
        ],
      ),
    );
    if (admin == null || !mounted) return;
    final result = await native.invokeMapMethod<String, dynamic>('panelPair', {'admin': admin});
    if (!mounted || result == null || result['code'] is! String) return;
    final url = result['panelUrl'] as String? ?? '';
    final code = result['code'] as String;
    await showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Одноразовый код · 2 минуты'),
        content: SelectableText('$url\n\n$code\n\nВ браузере на своём устройстве введите этот код после настройки доверия HTTPS. Код одноразовый; доступ действует 7 дней.'),
        actions: [
          TextButton(onPressed: () async { await Clipboard.setData(ClipboardData(text: url)); }, child: const Text('Копировать адрес')),
          FilledButton(onPressed: () => Navigator.pop(ctx), child: const Text('Готово')),
        ],
      ),
    );
  }

  String dropSize(int bytes) => bytes >= 1073741824
      ? '${(bytes / 1073741824).toStringAsFixed(2)} ГиБ'
      : '${(bytes / 1048576).toStringAsFixed(1)} МиБ';

  Future<void> issueDrop() async {
    final rawCapacity = state['dropCapacity'];
    final capacity = rawCapacity is num && rawCapacity.isFinite && rawCapacity>=0 ? rawCapacity.toInt() : null;
    if (capacity==null) { message('Доступный объём не проверен. Обновите состояние.'); return; }
    if (capacity < 16) { message('Недостаточно места для приёма с учётом резерва.'); return; }
    final limits = <int>[268435456, 1073741824, 2147483648, 4294967296, 8589934592]
      .where((n) => n <= capacity).toSet()..add(capacity);
    final options = limits.toList()..sort();
    int selected = capacity;
    final requested = await showDialog<int>(
      context: context,
      builder: (ctx) => StatefulBuilder(builder: (ctx, update) => AlertDialog(
        title: const Text('Разрешить приём одного файла?'),
        scrollable: true,
        content: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text('Доступно: ${dropSize(capacity)} ($capacity байт) с резервом 512 МиБ. Код действует 2 минуты. Выберите максимальный размер файла.'),
          const SizedBox(height: 12),
          const Text('Лимит файла'),
          DropdownButton<int>(
            key: const Key('drop-quota-selector'),
            isExpanded: true,
            value: selected,
            items: options.map((n) => DropdownMenuItem<int>(value: n, child: Text('До ${dropSize(n)}'))).toList(),
            onChanged: (n) { if (n != null) update(() => selected = n); },
          ),
          const Text('Передача после подготовки может занять до 2 часов; пауза сети более 20 секунд прерывает приём. Файл останется в закрытом хранилище.'),
        ]),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Отмена')),
          FilledButton(onPressed: () => Navigator.pop(ctx, selected), child: const Text('Разрешить')),
        ],
      )),
    );
    if (!mounted || requested == null) return;
    final consent = await native.invokeMapMethod<String, dynamic>('dropIssue', {'limit': requested});
    await refresh();
    if (!mounted || consent == null || consent['code'] is! String || consent['limit'] is! num) return;
    final code = consent['code'];
    final actual = (consent['limit'] as num).toInt();
    await showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('NODE Drop · код приёма'),
        content: SelectableText('$code\n\nЛимит: ${dropSize(actual)} ($actual байт). Введите код в разделе NODE Drop в подключённом браузере. Код действует 2 минуты; после подготовки действует отдельное время передачи.'),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Готово')),
        ],
      ),
    );
  }

  List<Json> get pairedFileTvs => tvs.where((tv) => state['linked.${tv['id']}'] == true).toList();

  bool tvReceivableFile(String name) => RegExp(r'\.(png|jpe?g|mp4|mov|mkv|webm)$', caseSensitive: false).hasMatch(name);
  Future<void> offerDropToTv() async {
    final target=tvToolkitEnabled?toolkitFileTarget:null;
    final choices=target==null?pairedFileTvs:pairedFileTvs.where((tv)=>tv['id']==target).toList();
    if(target!=null&&(currentPage!=OmniPage.files||selectedTv?['id']!=target)){
      message('Выбран другой телевизор. Вернитесь в его карточку.');return;
    }
    if (!stateFresh || state['ready'] != true || choices.isEmpty) {
      message('Запустите NODE01 и подключите телевизор.'); return;
    }
    final currentName=state['dropName'] as String? ?? '';
    if (!tvReceivableFile(currentName)) return;
    final chosen=await showDialog<Json>(context:context,builder:(ctx)=>SimpleDialog(
      title:const Text('Куда сохранить файл?'),
      children:[
        Padding(padding:const EdgeInsets.fromLTRB(24,4,24,12),
          child:Text('$currentName\nПодтвердите сохранение отдельной копии на выбранном ТВ.')),
        for(final tv in choices) SimpleDialogOption(
          onPressed:()=>Navigator.pop(ctx,tv),child:ListTile(
            contentPadding:EdgeInsets.zero,leading:const Icon(Icons.tv_rounded),title:Text(tv['name'].toString()),
            trailing:const Icon(Icons.chevron_right_rounded))),
      ],
    ));
    if(!mounted||chosen==null)return;
    if(target!=null&&(target!=toolkitFileTarget||selectedTv?['id']!=target||currentPage!=OmniPage.files))return;
    if(!stateFresh||state['dropName']!=currentName||!pairedFileTvs.any((tv)=>tv['id']==chosen['id'])){
      message('Файл или телевизор изменился. Выберите повторно.');return;
    }
    await run('Предлагаем файл телевизору…',() async {
      await native.invokeMethod('dropOfferToTv',{'id':chosen['id']});
      await refresh();message('Откройте раздел «Файлы» в NODE01 на выбранном ТВ.');
    });
  }

  Widget dropCard() {
    final dropState = state['dropState'] as String? ?? '';
    final ready = state['panelReady'] == true;
    final waiting = dropState == 'waiting';
    final receiving = dropState == 'receiving';
    final received = dropState == 'received';
    final bytes = state['dropBytes'];
    final tvFileState=state['tvFileState'] as String? ?? 'idle';
    final tvFileBusy=['offered','sending','verifying'].contains(tvFileState);
    final targets=tvs.where((tv)=>tv['id']==state['tvFileTarget']).toList();
    final targetName=targets.isEmpty?'выбранный ТВ':targets.first['name'].toString();
    final rawCapacity=state['dropCapacity'];
    final capacity=rawCapacity is num&&rawCapacity.isFinite&&rawCapacity>=0?rawCapacity.toInt():null;
    final limit = (state['dropLimit'] as num?)?.toInt() ?? 0;
    final total = (state['dropTotalBytes'] as num?)?.toInt() ?? 0;
    final progress = (state['dropProgressBytes'] as num?)?.toInt() ?? 0;
    return nodeCard([
      nodeSection(Icons.folder_outlined, 'NODE Drop'),
      nodeNote('Примите фото, PDF или видео из браузера. Один файл до 8 ГиБ, без автооткрытия.'),
      if (!received && !receiving && dropState != 'unavailable')
        nodeNote(capacity==null?'Доступный объём не проверен. Обновите состояние.':
          'Лимит файла · ${dropSize(capacity)}'),
      if (dropState == 'unavailable')
        nodeNote('Хранилище приёма недоступно.'),
      if (received) ...[
        Text(state['dropName'] as String? ?? 'Принятый файл', style: const TextStyle(fontWeight: FontWeight.w600)),
        if (bytes is num) Text(dropSize(bytes.toInt()), style: const TextStyle(color: dim)),
        nodeNote('Выберите передачу, чтобы сохранить или отправить файл через системное меню. Проверьте содержимое перед открытием.'),
        button('Передать файл', Icons.share_outlined, () => run('Готовим передачу…', () async { await native.invokeMethod('dropShare'); })),
        if(tvReceivableFile(state['dropName'] as String? ?? '')) ...[
          nodeNote('Сохранение создаёт отдельную копию на ТВ. Отзыв предложения не удаляет уже сохранённую копию.'),
          if(tvFileBusy) ...[
            nodeNote(tvFileState=='offered'?'Предложение ждёт подтверждения: $targetName (до 5 минут). Откройте «Файлы» на ТВ.'
              :tvFileState=='sending'?'Телевизор принимает файл. Не выключайте NODE01.':'Телевизор проверяет целостность файла.'),
            button('Отменить передачу на ТВ',Icons.close,()=>run('Отменяем…',() async{
              await native.invokeMethod('dropCancelTv');await refresh();
            })),
          ] else ...[
            if(tvFileState=='verified')nodeNote('Переданные байты подтверждены телевизором. Сохранение и открытие проверьте на самом ТВ.'),
            if(tvFileState=='expired'||tvFileState=='failed')nodeNote('Предыдущая передача не подтверждена. Предложите файл заново.'),
            if(state['ready']==true&&pairedFileTvs.isNotEmpty)
              button('Сохранить на ТВ',Icons.tv_rounded,offerDropToTv)
            else nodeNote('Для передачи на ТВ запустите NODE01 и подключите телевизор.'),
          ],
        ],
        TextButton.icon(
          onPressed: operation.isEmpty ? () async {
            if (!await confirm('Удалить принятый файл?', 'Удаляется только файл из закрытого хранилища NODE01.', 'Удалить')) return;
            await run('Удаляем принятый файл…', () async { await native.invokeMethod('dropDelete'); await refresh(); });
          } : null,
          icon: const Icon(Icons.delete_outline), label: const Text('Удалить файл'),
        ),
      ] else if (waiting || receiving) ...[
        nodeNote(receiving ? 'Принимаем файл. Дождитесь подтверждения.' : 'Окно приёма открыто. Передайте код своему устройству.'),
        if (waiting && limit > 0) nodeNote('Разрешено: ${dropSize(limit)} ($limit байт).'),
        if (receiving && total > 0) ...[
          LinearProgressIndicator(value: (progress / total).clamp(0.0, 1.0).toDouble()),
          nodeNote('${dropSize(progress)} / ${dropSize(total)} записано.'),
        ],
        button('Отменить приём', Icons.close, () => run('Отменяем приём…', () async { await native.invokeMethod('dropCancel'); await refresh(); })),
      ] else if (ready && dropState == 'idle' && capacity != null && capacity >= 16)
        button('Разрешить приём файла', Icons.download_outlined, () => run('Разрешаем приём…', issueDrop)),
      if (dropState == 'idle' && capacity != null && capacity < 16) nodeNote('Недостаточно свободного места с учётом резерва.'),
      if (dropState == 'idle' && capacity == null) button('Обновить состояние',Icons.refresh,refresh),
      if (!ready && !received) nodeNote('Сначала включите веб-панель и подключите браузер в режиме управления.'),
    ]);
  }

  Widget panelCard() {
    final enabled = state['panelEnabled'] == true;
    final ready = state['panelReady'] == true;
    final url = state['panelUrl'] as String? ?? '';
    final fingerprint = state['panelFingerprint'] as String? ?? '';
    return nodeCard([
      nodeSection(Icons.language_rounded, 'NODE Panel'),
      nodeNote('Управляйте телефоном-сервером с iPhone или ПК по домашней сети. Не открывает порт в интернет. Работает без открытого экрана телефона при запущенной службе.'),
      SwitchListTile(
        contentPadding: EdgeInsets.zero,
        value: enabled,
        title: const Text('Веб-панель'),
        subtitle: Text(state['panelStatus'] as String? ?? 'Выключена'),
        onChanged: !stateFresh || operation.isNotEmpty || (!serverActive && !enabled) ? null : (value) async {
          if (!value && !await confirm('Отключить веб-панель?', 'Все браузерные сеансы будут отозваны. Сервисы кинотеатра продолжат работу.', 'Отключить')) return;
          await run('Настраиваем панель…', () async {
            await native.invokeMethod('panelToggle', {'enabled': value});
            await refresh();
          });
        },
      ),
      if (enabled && !ready)
        TextButton.icon(
          onPressed: operation.isEmpty && serverActive ? () => run('Повторяем запуск панели…', () async { await native.invokeMethod('panelRetry'); }) : null,
          icon: const Icon(Icons.refresh),
          label: const Text('Повторить HTTPS'),
        ),
      if (ready) ...[
        const Divider(),
        SelectableText(url, style: const TextStyle(color: accent, fontWeight: FontWeight.w600)),
        TextButton.icon(
          onPressed: () async { await Clipboard.setData(ClipboardData(text: url)); message('Адрес скопирован'); },
          icon: const Icon(Icons.copy), label: const Text('Копировать адрес'),
        ),
        nodeNote('На iPhone/ПК один раз установите публичный сертификат именно своей станции и включите доверие к нему. Сравните SHA-256 перед установкой. Не вводите код, если браузер показывает ошибку сертификата.'),
        if (fingerprint.isNotEmpty)
          SelectableText('CA SHA-256: $fingerprint', style: const TextStyle(fontSize: 11, color: dim)),
        TextButton.icon(
          onPressed: operation.isEmpty ? () => run('Готовим сертификат…', () async { await native.invokeMethod('panelCertificate'); }) : null,
          icon: const Icon(Icons.verified_user_outlined),
          label: const Text('Передать публичный сертификат'),
        ),
        button('Подключить браузер', Icons.phonelink, () => run('Подключаем браузер…', pairPanel)),
        nodeNote('Активные браузеры: ${state['panelClients'] ?? 0} из 4. Доступ можно отозвать в любой момент.'),
        TextButton.icon(
          onPressed: operation.isEmpty ? () async {
            if (await confirm('Отозвать весь доступ?', 'Все браузеры отключатся. Для повторного входа потребуется новый код.', 'Отозвать')) {
              await run('Отзываем доступ…', () async { await native.invokeMethod('panelRevoke'); });
            }
          } : null,
          icon: const Icon(Icons.lock_reset), label: const Text('Отозвать все подключения'),
        ),
      ],
    ]);
  }

  Widget sectionBack(String label, VoidCallback onTap) => Align(
    alignment: Alignment.centerLeft,
    child: TextButton.icon(
      icon: const Icon(Icons.arrow_back),
      label: Text(label),
      onPressed: onTap,
    ),
  );

  String backLabel(OmniPage target) => switch (target) {
    OmniPage.home => 'Назад к кино',
    OmniPage.cinema => 'Назад к кино',
    OmniPage.extensions => 'Назад к расширениям',
    OmniPage.televisions => 'Назад к телевизорам',
    OmniPage.files => 'Назад к файлам',
    OmniPage.streams => 'Назад в медиа',
    OmniPage.settings => 'Назад к настройкам',
    OmniPage.phoneResources => 'Назад к монитору',
    _ => 'Назад',
  };

  Widget toolLink(IconData icon, String title, String detail, OmniPage destination,
      {bool rememberOrigin = false}) => ListTile(
    contentPadding: EdgeInsets.zero,
    leading: Icon(icon, color: accent),
    title: Text(title),
    subtitle: Text(detail),
    trailing: const Icon(Icons.chevron_right),
    onTap: () => openPage(destination, rememberOrigin: rememberOrigin),
  );

  List<Widget> pageContent() => switch (currentPage) {
    OmniPage.home || OmniPage.cinema => const [],
    OmniPage.station => stationSettings(),
    OmniPage.sources => serverSources(),
    OmniPage.extensions || OmniPage.catalog => storePage(),
    OmniPage.televisions => televisions(),
    OmniPage.files => filesPage(),
    OmniPage.streams => streamsPage(),
    OmniPage.settings => settingsOverview(),
    OmniPage.browser => browserSettings(),
    OmniPage.phoneResources => serverResources(),
    OmniPage.resourceCharts => resourceChartsPage(),
    OmniPage.resourceModules => resourceModulesPage(),
    OmniPage.diagnostics => serverDiagnostics(),
    OmniPage.appearance => appearanceSettings(),
    OmniPage.recovery => recoverySettings(),
    OmniPage.backup => backupSettings(),
    OmniPage.advanced => advancedSettings(),
  };

  List<Widget> stationSettings()=>[
    nodeCard([
      nodeSection(Icons.dns_outlined,'Состояние станции'),
      nodeNote(headline),
      if(!stateFresh)button('Обновить состояние',Icons.refresh,refresh)
      else if(!serverActive)button('Запустить сервер',Icons.play_arrow_rounded,()=>run('Запускаем сервер…',applyServerSettings))
      else button('Остановить сервер',Icons.stop_circle_outlined,()=>run('Останавливаем сервисы…',stopServer)),
      if(stateFresh)for(final row in serviceRows(state,config))serviceStatus(row),
      toolLink(Icons.search,'Источники и службы кино','Настройка онлайн и поиска',OmniPage.sources,rememberOrigin:true),
      toolLink(Icons.monitor_heart_outlined,'Нагрузка','Графики и OLED-монитор',OmniPage.phoneResources),
    ],focus:true),
    if(stateFresh&&running)viewingStatus(),
  ];

  // A failed refresh retains the last valid snapshot. Losing freshness must
  // not turn a known pause of every source into permission to search.
  bool get _lastSourcesAllPaused {
    final count = state['indexersEnabled'];
    return count is int && count > 0 && state['indexersPaused'] == count;
  }

  bool _cinemaModeReady(CinemaMode mode)=>stateFresh&&running&&(mode==CinemaMode.online?
    state['onlineReady']==true:managedParser&&state['parserReady']==true&&
      (state['indexersEnabled'] as int? ?? -1)>0&&!_lastSourcesAllPaused);

  CinemaMode _initialCinemaMode(){
    final other=_preferredCinemaMode==CinemaMode.online?CinemaMode.torrent:CinemaMode.online;
    return !_cinemaModeReady(_preferredCinemaMode)&&_cinemaModeReady(other)?other:_preferredCinemaMode;
  }

  void _focusCinema(){
    final visit=_cinemaVisit;
    WidgetsBinding.instance.addPostFrameCallback((_){
      if(mounted&&foreground&&currentPage==OmniPage.cinema&&visit==_cinemaVisit&&_cinemaFocus.context!=null){
        _cinemaFocus.requestFocus();
      }
    });
  }

  void _selectCinemaMode(CinemaMode mode){
    if(_preferredCinemaMode!=mode){
      _preferredCinemaMode=mode;
      unawaited(save('cinemaMode',mode.name).catchError((_){}));
    }
    if(_cinemaMode==mode)return;
    _cancelMediaNavigation();
    _cinemaFocus.unfocus();
    setState((){_cinemaMode=mode;_cinemaVisit++;});
  }

  void _goCinema(CinemaMode mode){
    openPage(OmniPage.cinema);_selectCinemaMode(mode);_focusCinema();
  }

  Future<void> _chooseCinemaTv()async{
    if(!mounted||!foreground||operation.isNotEmpty)return;
    _cinemaFocus.unfocus();
    if(tvs.isEmpty){
      openPage(OmniPage.televisions,rememberOrigin:true);
      await run('Ищем ТВ…',discover);
    }else{
      await chooseTelevision(rememberCinemaOrigin:true);
    }
  }

  CinemaGate? _cinemaGate(CinemaMode mode){
    if(!stateFresh&&!(mode==CinemaMode.torrent&&_lastSourcesAllPaused)){
      return CinemaGate('Состояние сервиса не подтверждено','Обновите состояние перед поиском.','Обновить состояние',Icons.refresh,operation.isEmpty?refresh:null);
    }
    if(stateFresh&&!running){
      return serverActive?CinemaGate('Готовим поиск','Службы ещё запускаются.','Отменить',Icons.stop_circle_outlined,
        operation.isEmpty?()=>run('Останавливаем сервисы…',stopServer):null):
        CinemaGate('Сервис поиска выключен','Запустите сервер, затем выполните поиск.','Запустить сервер',Icons.play_arrow_rounded,
          operation.isEmpty?()=>run('Запускаем сервер…',applyServerSettings):null);
    }
    if(mode==CinemaMode.torrent){
      if(_lastSourcesAllPaused){
        return CinemaGate('Поиск торрентов приостановлен',stateFresh?'Все источники сейчас на паузе.':'При последней проверке все источники были на паузе. Срок не подтверждён.',
          'Обновить состояние',Icons.refresh,operation.isEmpty?refresh:null);
      }
      if(stateFresh&&!managedParser){
        return CinemaGate('Поиск торрентов выключен','Включите поиск, чтобы выбрать источники.','Включить поиск',Icons.search,
          operation.isEmpty?()=>run('Запускаем поиск…',()async{setState(()=>managedParser=true);await applyServerSettings();}):null);
      }
      if(stateFresh&&state['parserReady']==false){
        return CinemaGate('Сервис поиска не отвечает','Проверьте состояние сервера.','Проверить сервер',Icons.info_outline,operation.isEmpty?openStationControls:null);
      }
      if(stateFresh&&state['parserReady']==true&&state['indexersEnabled']==0){
        return CinemaGate('Нет включённых источников','Выберите разрешённый источник.','Выбрать источники поиска',Icons.playlist_add,
          operation.isEmpty?()=>run('Загружаем каталог…',chooseSource):null);
      }
    }else if(stateFresh&&state['onlineReady']==false){
      return CinemaGate('Онлайн недоступен','Онлайн-сервис не готов.','Включить онлайн (Lampac)',Icons.play_arrow_rounded,
        operation.isEmpty&&state['onlineProbeBusy']!=true?()=>run('Запускаем онлайн…',startOnline):null);
    }
    return null;
  }

  String? _cinemaModeHint(CinemaMode mode){
    if(mode==CinemaMode.torrent&&_lastSourcesAllPaused)return 'Торренты: все источники на паузе.';
    if(!stateFresh)return null;
    if(mode==CinemaMode.online&&state['onlineReady']==false)return 'Онлайн недоступен.';
    if(mode==CinemaMode.torrent&&(state['parserReady']==false||state['indexersEnabled']==0||!managedParser))return 'Торренты пока недоступны.';
    return null;
  }

  Widget cinemaTopBar(){
    final tv=selectedTv;
    final name=tv?['name']?.toString()??'Выбрать ТВ';
    final mark=const Row(mainAxisSize:MainAxisSize.min,children:[
      SizedBox(width:32,height:32,child:CustomPaint(painter:NodeMark())),
      SizedBox(width:6),Text('NODE01',style:TextStyle(fontSize:16,fontWeight:FontWeight.w700)),
    ]);
    final picker=Semantics(label:'Выбранный телевизор: $name. Изменить',button:true,child:
      OutlinedButton.icon(key:const ValueKey('home-tv-picker'),onPressed:operation.isEmpty?_chooseCinemaTv:null,
        icon:const Icon(Icons.tv,size:18),label:Text(name,maxLines:2,overflow:TextOverflow.ellipsis),
        style:OutlinedButton.styleFrom(minimumSize:const Size(0,48),backgroundColor:surface)));
    return Padding(padding:const EdgeInsets.fromLTRB(16,12,16,2),child:LayoutBuilder(builder:(context,box){
      if(MediaQuery.textScalerOf(context).scale(14)>20||box.maxWidth<290){
        return Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[mark,const SizedBox(height:8),picker]);
      }
      return Row(children:[mark,const SizedBox(width:10),Expanded(child:picker)]);
    }));
  }

  Widget cinemaModes(){
    Widget cell(CinemaMode mode,String label){
      final selected=_cinemaMode==mode;
      return Semantics(selected:selected,button:true,child:OutlinedButton(
        key:ValueKey('cinema-mode-${mode.name}'),onPressed:()=>_selectCinemaMode(mode),
        style:OutlinedButton.styleFrom(minimumSize:const Size(0,48),backgroundColor:selected?cardHighlight:surface,
          foregroundColor:selected?ink:dim),child:Text(label,textAlign:TextAlign.center)));
    }
    final other=_cinemaMode==CinemaMode.online?CinemaMode.torrent:CinemaMode.online;
    final hint=_cinemaModeHint(other);
    return Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
      LayoutBuilder(builder:(context,box)=>MediaQuery.textScalerOf(context).scale(14)>21||box.maxWidth<270?
        Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
          cell(CinemaMode.online,'Онлайн'),const SizedBox(height:6),cell(CinemaMode.torrent,'Торренты')]):
        Row(children:[Expanded(child:cell(CinemaMode.online,'Онлайн')),const SizedBox(width:8),Expanded(child:cell(CinemaMode.torrent,'Торренты'))])),
      if(hint!=null)Padding(padding:const EdgeInsets.only(top:6),child:nodeNote(hint)),
    ]);
  }

  List<Widget> cinemaFooter(){
    final tv=selectedTv;
    final id=tv?['id'] as String?;
    final name=tv?['name']?.toString()??'ТВ';
    final localSession=_activeSessionFor(id);
    return [
      if(localSession!=null)nodeCard([
        nodeSection(Icons.play_circle_outline,'Текущий просмотр · $name'),
        if(localSession['title'] is String)nodeTitle(localSession['title'] as String),
        nodeNote(localSession['playerFresh']==false?'Последний ответ плеера устарел. Проверьте просмотр.':localSession['status']=='playing'?'Идёт просмотр':localSession['status']=='paused'?'Пауза':'Загружается видео'),
        if(localSession['playerFresh']!=false&&localSession['durationMs'] is num&&(localSession['durationMs'] as num)>0&&localSession['positionMs'] is num)
          LinearProgressIndicator(value:((localSession['positionMs'] as num)/(localSession['durationMs'] as num)).clamp(0.0,1.0).toDouble()),
        TextButton.icon(onPressed:operation.isEmpty?openActivePlayback:null,icon:const Icon(Icons.tune),label:const Text('Управление просмотром')),
      ]),
      const SizedBox(height:12),
      nodeCard([
        nodeSection(Icons.bolt_outlined,'Быстрые действия'),
        if(tv!=null)...[
          ListTile(contentPadding:EdgeInsets.zero,leading:const Icon(Icons.gamepad_outlined,color:accent),
            title:const Text('Пульт'),subtitle:Text('Управление · $name'),trailing:const Icon(Icons.chevron_right),
            onTap:operation.isEmpty?()=>tvToolbox(tv,initialSection:3):null),
          nodeNote(tvReplyTitle(tv)),
          nodeNote(tvProfileNote(tv)),
        ],
        ListTile(contentPadding:EdgeInsets.zero,leading:const Icon(Icons.fact_check_outlined,color:accent),
          title:const Text('Проверить просмотр'),subtitle:const Text('От поиска до кадра'),trailing:const Icon(Icons.chevron_right),
          onTap:operation.isEmpty?openViewingCheck:null),
        toolLink(Icons.folder_outlined,'Файлы','Передача и личная медиатека',OmniPage.files,rememberOrigin:true),
        toolLink(Icons.movie_filter_outlined,'Источники','Настройка поиска и онлайн',OmniPage.sources,rememberOrigin:true),
        toolLink(Icons.extension_outlined,'Расширения','Профиль выбранного ТВ',OmniPage.extensions,rememberOrigin:true),
        toolLink(Icons.settings_outlined,'Сервер','Управление службами',OmniPage.station,rememberOrigin:true),
      ]),
    ];
  }

  Widget cinemaBody(){
    final tv=selectedTv;
    final id=tv?['id'] as String?,name=tv?['name']?.toString()??'ТВ';
    final mode=_cinemaMode,visit=_cinemaVisit,selection=_selectionEpoch;
    final gate=_cinemaGate(mode);
    if(id==null){
      return ListView(padding:const EdgeInsets.all(16),children:[
        cinemaTitle(),const SizedBox(height:10),
        cinemaQueryField(_cinemaQuery,_cinemaFocus,onSubmitted:(_)=>unawaited(_chooseCinemaTv())),
        const SizedBox(height:8),cinemaModes(),const SizedBox(height:12),
        ...CinemaGate('Куда отправить видео?','Введите название заранее. Поиск начнётся только после выбора ТВ.',
          tvs.isEmpty?'Добавить телевизор':'Выбрать ТВ',Icons.tv,operation.isEmpty?_chooseCinemaTv:null).body(),
        ...cinemaFooter(),
      ]);
    }
    bool live()=>mounted&&foreground&&currentPage==OmniPage.cinema&&_cinemaMode==mode&&
      _cinemaVisit==visit&&_selectionEpoch==selection&&selectedTv?['id']==id;
    Future<bool> authorize()async{
      if(!live()||operation.isNotEmpty||_cinemaGate(mode)!=null||ModalRoute.of(context)?.isCurrent!=true)return false;
      final ticket=++_mediaEpoch,route=widget._routeStamp,visibility=visibilityEpoch;
      await persistDeviceScope();
      if(!mounted)return false;
      return live()&&operation.isEmpty&&_cinemaGate(mode)==null&&ticket==_mediaEpoch&&route==widget._routeStamp&&
        visibility==visibilityEpoch&&ModalRoute.of(context)?.isCurrent==true;
    }
    Future<void> manageFilmSources(bool disabled,bool Function() current)async{
      if(!live()||!current())return;
      bool valid()=>live()&&current();
      await run(disabled?'Открываем источники…':'Загружаем каталог…',()async{
        if(!valid())return;
        if(disabled){await openSources(enableDisabled:true,stillCurrent:valid);}
        else {await chooseSource(stillCurrent:valid);}
      });
    }
    Future<void> diagnostic(bool failed,bool Function() current)async{
      final origin=ModalRoute.of(context);
      bool valid()=>live()&&origin?.isActive==true&&current();
      if(!valid()||origin?.isCurrent!=true)return;
      await Navigator.of(context).push(MaterialPageRoute<void>(builder:(_)=>NetworkRoutesScreen(
        native:native,cinemaEntry:true,priorFilmSearchFailed:failed,
        onOpenSources:(){if(valid()){unawaited(manageFilmSources(false,valid));}})));
    }
    final embedding=CinemaEmbedding(query:_cinemaQuery,year:_cinemaYear,focus:_cinemaFocus,
      modes:[cinemaModes()],footer:cinemaFooter(),authorize:authorize,current:live,gate:gate,
      onAlternative:()=>_selectCinemaMode(mode==CinemaMode.online?CinemaMode.torrent:CinemaMode.online),
      onCheckServer:openStationControls);
    final key=ValueKey('cinema-${mode.name}-$id-$visit');
    return mode==CinemaMode.online?OnlineCinemaScreen(key:key,native:native,tvId:id,tvName:name,embedding:embedding):
      TorrentCinemaScreen(key:key,native:native,tvId:id,tvName:name,embedding:embedding,
        scopeCurrent:live,onManageSources:manageFilmSources,
        onSearchDiagnostic:(failed,current)=>unawaited(diagnostic(failed,current)),
        onTvStatus:()=>openPage(OmniPage.televisions,rememberOrigin:true));
  }

  void openTorrentCinema()=>_goCinema(CinemaMode.torrent);
  void openOnlineCinema()=>_goCinema(CinemaMode.online);

  Map? _activeSessionFor(String? id) {
    final session = state['personalPlayback'];
    if (!stateFresh || id == null || session is! Map || session['tvId'] != id) return null;
    return ['loading','playing','paused'].contains(session['status']) ? session : null;
  }

  Future<void> _openMedia(_MediaDestination destination) async {
    bool admitted() => mounted && foreground && operation.isEmpty &&
        ModalRoute.of(context)?.isCurrent == true;
    if (!admitted()) return;
    final intendedTv = selectedTv?['id'] as String?;
    final routeEpoch = widget._routeStamp;
    if (_pendingMedia == destination && _pendingScope == _selectionEpoch &&
        _pendingRouteEpoch == routeEpoch) {
      return;
    }
    final ticket = ++_mediaEpoch;
    _pendingMedia = destination;
    _pendingRouteEpoch = routeEpoch;
    _pendingScope = _selectionEpoch;
    bool current() => ticket == _mediaEpoch && admitted();
    try {
      final session = destination == _MediaDestination.playback
          ? _activeSessionFor(selectedTv?['id'] as String?) : null;
      if (destination == _MediaDestination.playback && session == null) return;
      await persistDeviceScope();
      if (!current()) return;
      if (session != null) {
        final now = _activeSessionFor(selectedTv?['id'] as String?);
        if (now == null || now['commandId'] != session['commandId']) return;
      }
      if (!mounted || selectedTv?['id'] != intendedTv || _selectionEpoch != _pendingScope ||
          widget._routeStamp != _pendingRouteEpoch) {
        return;
      }
      final tv = selectedTv;
      final id = tv?['id'] as String?;
      final name = tv?['name'] as String?;
      if (id == null && destination != _MediaDestination.library) return;
      await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) =>
        PersonalMediaScreen(native:native,tvId:id,tvName:name,playbackOnly:destination==_MediaDestination.playback)));
    } finally {
      if (ticket == _mediaEpoch) _pendingMedia = null;
    }
  }

  Future<void> openViewingCheck() async {
    if(operation.isNotEmpty||!foreground||!mounted)return;
    final tv=selectedTv;
    final chosen=tv?['id'] as String?;
    final action=await Navigator.of(context).push<ViewingAction>(MaterialPageRoute(
      builder:(_)=>ViewingCheckScreen(native:native,tvId:chosen,tvName:tv?['name']?.toString(),onOpenSources:openSourceSettings)));
    if(!mounted||!foreground||action==null||operation.isNotEmpty)return;
    if(action==ViewingAction.chooseTv){
      await chooseTelevision();
      if(mounted&&foreground&&selectedTv?['id']!=chosen)await openViewingCheck();
      return;
    }
    // Never dispatch an action for a selection that changed while the guide was open.
    if(selectedTv?['id']!=chosen){message('Телевизор изменился. Откройте проверку заново.');return;}
    switch(action){
      case ViewingAction.server:openServerOverview();break;
      case ViewingAction.profile:openPage(OmniPage.televisions);break;
      case ViewingAction.sources:openSourceSettings();break;
      case ViewingAction.search:
        await Navigator.of(context).push(MaterialPageRoute<void>(builder:(_)=>NetworkRoutesScreen(
          native:native,onOpenSources:openSourceSettings,cinemaEntry:true)));break;
      default:break;
    }
  }

  Widget viewingStatus() {
    final rows=serviceRows(state,config);
    final count=state['indexersEnabled'] as int? ?? -1;
    final enabled=config['managedParser']==true;
    final parser=enabled&&state['parserReady']==true;
    final online=state['onlineReady']==true;
    final hasSources=parser&&count>0;
    final paused=stateFresh&&parser?state['indexersPaused'] as int? ?? -1:-1;
    final allPaused=hasSources&&_lastSourcesAllPaused;
    final tv=selectedTv;
    final tvName=tv?['name']?.toString()??'Не выбран';
    final tvConnected=tv!=null&&tvRecentlyConnected(tv['id'] as String);
    final video=tv!=null&&stateFresh&&running&&state['linked.${tv['id']}']==true&&state['playback.${tv['id']}'] is Map?state['playback.${tv['id']}'] as Map:const {};
    final videoHeight=video['height'];
    final videoStatus=switch(video['status']){
      'presented'=>'Тест: ${videoHeight}p',
      'decoded'=>'Декодирование: ${videoHeight}p',
      'checking'=>'Проверяется',
      'failed'=>'Ошибка теста',
      'unverified'=>'Не подтверждено',
      'cancelled'=>'Отменено',
      _=>'Не проверено',
    };
    final tvStatus=tv==null?'Не выбран':tvConnected?'На связи':'Нет свежего ответа';
    final title=allPaused?'Поиск торрентов приостановлен':hasSources?'Найти видео':
      !enabled?'Поиск торрентов выключен':!parser?'Поиск пока не готов':
      count==0?'Нет источников для поиска':'Источники ещё не проверены';
    final detail=allPaused?'На паузе все источники ($count из $count) после ошибок. Новые запросы пока не помогут. Причина сбоя ещё не установлена.':
      hasSources?'Выберите способ просмотра. Найденные ссылки не подтверждают, что видео запустится.':
      !enabled?'Можно пользоваться онлайн или личными видео, если доступны, либо включить поиск.':
      !parser?'Дождитесь запуска службы или откройте настройки просмотра.':
      count==0?'Пока нет включённых источников. Выберите источник и проверьте подключение.':'Обновите состояние источников.';
    void checkSearch()=>Navigator.of(context).push(MaterialPageRoute<void>(
      builder:(_)=>NetworkRoutesScreen(native:native,onOpenSources:openSourceSettings,cinemaEntry:true)));
    return nodeCard([
      if(online||hasSources&&!allPaused)...[
        nodeTitle('Способ просмотра'),
      if(online)
        nodeButton('Поиск онлайн',Icons.play_circle_outline,operation.isEmpty?openOnlineCinema:null),
      if(hasSources&&!allPaused)
        nodeButton('Поиск торрентов',Icons.search,operation.isEmpty?openTorrentCinema:null),
        const Divider(height:20),
      ],
      CinemaStatusHeader(title:title,detail:detail),
      CinemaStatusLine('Телевизор · $tvName',tvStatus,
        tone:tvConnected?CinemaTone.confirmed:CinemaTone.unknown),
      CinemaStatusLine('Поиск торрентов',parser&&count>=0?
        paused>=0?'На паузе: $paused из $count':'Источников: $count · доступ не подтверждён':
        'Не готов',tone:parser&&(count==0||paused>0)?CinemaTone.attention:CinemaTone.unknown),
      if(allPaused)
        nodeButton('Состояние источников',Icons.info_outline,operation.isEmpty?checkSearch:null),
      if(hasSources&&!allPaused)
        TextButton.icon(onPressed:operation.isEmpty?checkSearch:null,icon:const Icon(Icons.search),label:const Text('Проверить поиск и подключение')),
      if(!enabled && !parserChanged)
        nodeButton('Включить поиск',Icons.search,operation.isEmpty?()=>run('Запускаем поиск…',()async{
            setState(()=>managedParser=true);
            await applyServerSettings();
          }):null),
      if(parser && count<0)
        nodeButton('Обновить состояние источников',Icons.refresh,operation.isEmpty?refresh:null),
      if(parser && count==0)...[
        if((state['starterStatus'] as String? ?? '').isNotEmpty)nodeNote(state['starterStatus']),
        button('Выбрать источники поиска',Icons.playlist_add,()=>run('Загружаем каталог…',chooseSource)),
        if(count==0)
          TextButton.icon(onPressed:operation.isEmpty&&state['starterStatus']!='Подключаем основные источники…'?
            ()=>run('Подключаем основные источники…',starterSource):null,
            icon:const Icon(Icons.refresh),label:const Text('Подключить основные источники')),
      ],
      if(enabled&&!parser)
        TextButton.icon(onPressed:operation.isEmpty?openSourceSettings:null,
          icon:const Icon(Icons.settings_outlined),label:const Text('Настройки поиска')),
      const Divider(height:24),
      CinemaStatusLine('Онлайн',online?'Служба отвечает · видео не проверено':rows[2]['detail'].toString(),
        tone:online?CinemaTone.unknown:CinemaTone.attention),
      if(!online && state['onlineProbeBusy']!=true)
        TextButton.icon(onPressed:operation.isEmpty?()=>run('Запускаем онлайн…',startOnline):null,
          icon:const Icon(Icons.play_arrow_rounded),
          label:Text(state['wantedOnline']==true?'Повторить запуск онлайн':'Включить онлайн (Lampac)')),
      ExpansionTile(
        title:const Text('Проверки просмотра и передачи'),
        tilePadding:EdgeInsets.zero,
        children:[
          CinemaStatusLine('Видео на ТВ',videoStatus,
            tone:video['status']=='presented'?CinemaTone.confirmed:CinemaTone.unknown),
          if(video['status']=='presented')
            nodeNote('Подтверждён кадр локального тестового ролика. Онлайн-видео проверяется отдельно.'),
          if(video['status']=='decoded')
            nodeNote('Декодирование локального ролика подтверждено; показ кадра пока не доказан.'),
          CinemaStatusLine('Передача видео',state['torrReady']==true?
            'Служба отвечает · передача не проверена':rows[0]['detail'].toString(),
            tone:state['torrReady']==true?CinemaTone.unknown:CinemaTone.attention),
          nodeButton('Проверить просмотр',Icons.fact_check_outlined,operation.isEmpty?openViewingCheck:null),
        ]),
    ],focus:true);
  }

  Widget recoveryNote(String module, bool ready) {
    final raw=state['recovery'];
    if(ready||raw is! Map||raw[module] is! Map)return const SizedBox.shrink();
    final value=raw[module] as Map;
    if(value['exhausted']==true) {
      return nodeNote('Автовосстановление завершено. Повторите запуск вручную.');
    }
    final attempts=value['attempts'];
    final wait=value['waitMs'];
    if(wait is num&&wait>0) {
      return nodeNote('Ожидаем повторный запуск · около ${(wait/1000).ceil()} сек.');
    }
    if(attempts is int&&attempts>0) {
      return nodeNote('Автовосстановление: попытка $attempts из 3.');
    }
    return const SizedBox.shrink();
  }

  Future<void> retryOnlyModule(String module,String name) async {
    if(!await confirm('Повторить запуск $name?',
      'NODE01 повторит запуск только этой службы. Остальные службы, настройки и привязки не изменятся.', 'Запустить'))return;
    if(!mounted)return;
    final accepted=await native.invokeMethod<bool>('retryModule',{'module':module,'confirmed':true})??false;
    if(mounted)message(accepted?'Запуск запрошен. Проверим состояние отдельно.':'Служба сейчас работает, занята или нет домашней сети.');
  }

  Widget parserInstallProgress(){
    final progress=state['parserProgress'];
    if(progress is! Map||!stateFresh)return const SizedBox.shrink();
    final phase=progress['phase'];
    if(phase==null)return const SizedBox.shrink();
    final detail=switch(phase){
      'packages'=>'Устанавливаем системные пакеты',
      'download'=>'Скачиваем пакет Prowlarr',
      'verify'=>'Проверяем целостность пакета',
      'unpack'=>'Распаковываем проверенный пакет',
      'activate'=>'Сохраняем установленный Prowlarr',
      _=>'Подготовка поиска',
    };
    final bytes=progress['bytes'],total=progress['total'];
    final known=phase=='download'&&bytes is num&&total is num&&total>0&&bytes>=0&&bytes<=total;
    return Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
      nodeNote(known?'$detail · ${(bytes/1048576).toStringAsFixed(1)} из ${(total/1048576).toStringAsFixed(1)} МБ':detail),
      if(known)LinearProgressIndicator(value:(bytes/total).toDouble()),
    ]);
  }

  Future<void> changeTorrentWanted(bool wanted) async{
    final approved=await confirm(wanted?'Включить передачу торрентов?':'Выключить передачу торрентов?',
      wanted?'TorrServer запустится вместе со станцией. Остальные службы не изменятся.':
        'Текущий просмотр через TorrServer может прерваться. Поиск, онлайн и настройки останутся без изменений. Автоматический запуск будет отключён.',
      wanted?'Включить':'Выключить');
    if(!approved||!mounted)return;
    final result=await native.invokeMethod<bool>('torrentWanted',{'wanted':wanted,'confirmed':true})??false;
    if(!result)throw const FormatException('Не удалось сохранить состояние передачи.');
    await refresh();
  }

  List<Widget> serverSources() => [
    if (!stateFresh) nodeNote('Нет свежего состояния сервера.'),
    if (stateFresh && (state['guestDnsWarning']?.toString() ?? '').isNotEmpty)
      nodeCard([
        nodeSection(Icons.warning_amber_outlined, 'Сеть Linux'),
        Text(state['guestDnsWarning'].toString()),
        TextButton.icon(onPressed: () => openPage(OmniPage.diagnostics, rememberOrigin: true),
          icon: const Icon(Icons.fact_check_outlined), label: const Text('Перейти к диагностике')),
      ]),
    if (stateFresh) ...[
      nodeCard([
        nodeSection(Icons.movie_filter_outlined, 'Онлайн'),
        serviceStatus(serviceRows(state, config)[2]),
        if(state['wantedOnline']==true)recoveryNote('online',state['onlineReady']==true),
        if (state['onlineProbeBusy'] == true || state['onlineReady'] == true)
          TextButton.icon(
            onPressed: operation.isEmpty ? () => run('Останавливаем онлайн…', () async {
              await native.invokeMethod('stopOnlineProbe');
            }) : null,
            icon: const Icon(Icons.stop_circle_outlined),
            label: Text(state['onlineReady'] == true ? 'Остановить онлайн' : 'Отменить запуск онлайн'),
          ),
        if (running && state['onlineProbeBusy'] != true && state['onlineReady'] != true)
          button(state['wantedOnline'] == true ? 'Повторить запуск онлайн' : 'Включить онлайн (Lampac)',
              Icons.movie_filter_outlined, () => run('Запускаем онлайн…', startOnline)),
        if (serverActive && state['wantedOnline'] == true &&
            state['onlineProbeBusy'] != true && state['onlineReady'] != true)
          TextButton.icon(
            onPressed: operation.isEmpty ? () => run('Останавливаем онлайн…', () async {
              await native.invokeMethod('stopOnlineProbe');
            }) : null,
            icon: const Icon(Icons.stop_circle_outlined),
            label: const Text('Отключить онлайн'),
          ),
      ], focus: true),
      nodeCard([
        nodeSection(Icons.search, 'Поиск по источникам'),
        serviceStatus(serviceRows(state, config)[1]),
        parserInstallProgress(),
        if(config['managedParser']==true)recoveryNote('parser',state['parserReady']==true),
        SwitchListTile(
          contentPadding: EdgeInsets.zero,
          value: managedParser,
          onChanged: operation.isEmpty ? (v) => setState(() => managedParser = v) : null,
          title: const Text('Использовать поиск Prowlarr'),
          subtitle: Text(parserChanged
              ? 'Изменение ещё не применено'
              : managedParser ? 'Включён в профиле' : 'Выключен в профиле'),
        ),
        if (managedParser)
          nodeNote('При первом запуске NODE01 проверит три основных источника. Дополнительные доступны ниже.'),
        if (parserChanged || (serverActive && config['managedParser'] == true && state['parserReady'] != true && state['parserBusy'] != true))
          button(
            parserChanged
                ? serverActive ? 'Применить настройки поиска' : 'Сохранить и запустить'
                : 'Повторить запуск поиска',
            Icons.settings_outlined,
            () => parserChanged?run('Применяем настройки…',applyServerSettings):
                run('Запускаем поиск…',()=>retryOnlyModule('parser','поиска')),
          ),
        TextButton.icon(
          onPressed: operation.isEmpty
              ? () => Navigator.of(context).push(MaterialPageRoute<void>(
                  builder: (_) => NetworkRoutesScreen(native:native,onOpenSources:openSourceSettings)))
              : null,
          icon: const Icon(Icons.search),
          label: const Text('Проверить поиск и подключение'),
        ),
        if (state['parserReady'] == true && config['managedParser'] == true) ...[
          nodeNote(state['indexerStatus'] ?? 'Источники ещё не проверены'),
          if ((state['starterStatus'] as String? ?? '').isNotEmpty)
            nodeNote(state['starterStatus']),
          TextButton.icon(
            onPressed: operation.isEmpty && state['starterStatus'] != 'Подключаем основные источники…'
                ? () => run('Подключаем основные источники…', starterSource) : null,
            icon: const Icon(Icons.playlist_add_check),
            label: const Text('Подключить основные источники'),
          ),
          button(
            'Каталог источников',
            Icons.settings_outlined,
            () => run('Загружаем каталог…', chooseSource),
          ),
          TextButton.icon(
            onPressed: operation.isEmpty
                ? () => run('Проверяем источники…', refreshSources)
                : null,
            icon: const Icon(Icons.refresh),
            label: const Text('Проверить источники'),
          ),
          if (state['searchStatus'] is String && state['searchStatus'] != '')
            nodeNote('Последний поиск: ${state['searchStatus']}'),
          TextButton.icon(
            onPressed: operation.isEmpty
                ? () => run('Открываем источники…', openSources)
                : null,
            icon: const Icon(Icons.settings_outlined),
            label: const Text('Полные настройки Prowlarr'),
          ),
          ExpansionTile(
            tilePadding: EdgeInsets.zero,
            title: const Text('Расширенные настройки поиска'),
            children: [
              TextButton.icon(
                onPressed: operation.isEmpty
                    ? () => run('Открываем источники…', () => openSources(proxy: true))
                    : null,
                icon: const Icon(Icons.network_check),
                label: const Text('Прокси источников (Prowlarr)')),
              nodeNote('Только для уже настроенного доверенного прокси. Необязательно.'),
            ],
          ),
        ],
      ]),
      nodeCard([
        nodeSection(Icons.play_circle_outline, 'Воспроизведение'),
        serviceStatus(serviceRows(state, config)[0]),
        if(state['torrentWanted']!=false)recoveryNote('torrent',state['torrReady']==true),
        SwitchListTile(contentPadding:EdgeInsets.zero,
          title:const Text('Передача торрентов (TorrServer)'),
          subtitle:Text(state['torrentWanted']==false?'Выключена владельцем':'Запускается вместе со станцией'),
          value:state['torrentWanted']!=false,onChanged:operation.isEmpty?(wanted)=>run('Сохраняем состояние передачи…',()=>changeTorrentWanted(wanted)):null),
        if(serverActive&&state['torrentWanted']!=false&&state['torrReady']!=true&&state['torrRunning']==false)
          button('Повторить запуск передачи',Icons.refresh,()=>run('Запускаем передачу…',()=>retryOnlyModule('torrent','TorrServer'))),
        nodeNote('Это состояние службы, видео проверяется на ТВ.'),
      ]),
    ],
  ];

  List<Widget> serverResources() => [
    resourcePanel(),
    healthGuardPanel(),
    nodeCard([
      nodeSection(Icons.network_check,'Локальная сеть'),
      nodeNote(stateFresh?'Параметры соединения телефона.':'Нет свежих данных Wi-Fi.'),
      if(stateFresh&&state['wifiFrequency'] is int) ...[
        nodeNote("Wi-Fi: ${state['wifiFrequency']} МГц · сигнал ${state['wifiRssi']??'—'} дБм"),
        if(state['wifiLink'] is int&&state['wifiLink']>0)
          nodeNote("Скорость соединения Wi-Fi: ${state['wifiLink']} Мбит/с (не скорость передачи)"),
      ] else nodeNote('Параметры Wi-Fi недоступны.'),
      TextButton.icon(onPressed:()=>Navigator.of(context).push(
        MaterialPageRoute<void>(builder:(_)=>NetworkRoutesScreen(native:native,onOpenSources:openSourceSettings))),
        icon:const Icon(Icons.network_check),label:const Text('Проверить сеть')),
    ]),
  ];

  List<Widget> serverDiagnostics() => [
    nodeCard([
      nodeSection(Icons.fact_check_outlined, 'Проверки и отчёты'),
      TextButton.icon(
        onPressed: operation.isEmpty ? () => Navigator.of(context).push(
          MaterialPageRoute<void>(builder: (_) => const DotCardScreen(native: native)),
        ) : null,
        icon: const Icon(Icons.fact_check_outlined),
        label: const Text('Передать Dot'),
      ),
      nodeNote('Короткая обезличенная карточка последней ошибки. Перед отправкой покажем содержимое TXT.'),

      if (stateFresh)
        button('Проверить всё', Icons.fact_check_outlined, () => run('Проверяем систему…', runDoctor)),
      TextButton.icon(
        onPressed: () async {
          final report = await native.invokeMethod<String>('diagnostics') ?? '';
          if (report.isEmpty) {
            message('Диагностика недоступна');
            return;
          }
          await Clipboard.setData(ClipboardData(text: report));
          message('Диагностика скопирована без ключей и адресов.');
        },
        icon: const Icon(Icons.copy_outlined),
        label: const Text('Скопировать диагностику'),
      ),
      nodeNote('Журнал действий телефона и ТВ записывается автоматически, без режима отслеживания. Содержимое поиска, файлы и ключи не записываются. Хранятся последние события в ограниченном локальном журнале.'),
      if (stateFresh) ...[
        if ((state['traceRequestedAt'] as num? ?? 0) == 0)
          nodeNote('Свежий журнал ТВ ещё не запрошен. При выгрузке доступны только ранее полученные события.'),
        if ((state['traceRequestedAt'] as num? ?? 0) > 0)
          nodeNote('Синхронизация ТВ: ${state['traceReceived'] ?? 0} из ${state['traceExpected'] ?? 0}. ${state['tracePending'] == true ? 'Ожидаем ответ ТВ при штатной проверке (до 3 минут).' : (state['traceReceived'] == state['traceExpected'] ? 'Запрос завершён.' : 'Не все ТВ ответили; доступны только ранее полученные данные.')}'),
        if ((state['traceCompletedAt'] as num? ?? 0) > 0)
          nodeNote('Последний завершённый запрос: ${DateTime.fromMillisecondsSinceEpoch((state['traceCompletedAt'] as num).toInt()).toLocal().toString().substring(0,16)}'),
        if (!serverActive) nodeNote('Запустите сервер, чтобы запросить свежий журнал ТВ.'),
        if (serverActive && state['tracePending'] != true)
          button('Запросить журнал с ТВ', Icons.sync, () => run('Запрашиваем журнал ТВ…', () async {
          await native.invokeMethod('requestTvLogs');
          await refresh();
          message('Запрос создан. Оставьте NODE01 на ТВ открытым и дождитесь ответа.');
        })),
      ],
      TextButton.icon(
        onPressed: operation.isEmpty ? () => run('Готовим журнал…', () async {
          await native.invokeMethod('exportLogs');
        }) : null,
        icon: const Icon(Icons.download_outlined),
        label: const Text('Выгрузить доступный журнал'),
      ),
      TextButton.icon(
        onPressed: operation.isEmpty ? () => Navigator.of(context).push(
          MaterialPageRoute<void>(builder: (_) => const GithubReportScreen(native: native)),
        ) : null,
        icon: const Icon(Icons.cloud_upload_outlined),
        label: const Text('Отправить диагностику в GitHub'),
      ),
      nodeNote('Проверка служб не запускает видео. Тест декодера и скорости доступны в меню NODE01 на ТВ.'),
    ]),
    if (stateFresh) ...[
      nodeCard([
        nodeSection(Icons.science_outlined, 'Метки проверки (не режим записи)'),
        nodeNote((state['testStartedAt'] as num? ?? 0) > 0
            ? 'Начало отмечено в журнале. После проверки нажмите «Отметить завершение» и выгрузите журнал.'
            : 'Запись уже работает автоматически. Метки лишь отделяют события конкретной проверки; включать запись не нужно.'),
        button((state['testStartedAt'] as num? ?? 0) > 0
            ? 'Отметить завершение' : 'Отметить начало',
          Icons.flag_outlined, () => run('Отмечаем тест…', () async {
            await native.invokeMethod('testMark', {
              'start': (state['testStartedAt'] as num? ?? 0) == 0,
            });
            await refresh();
          })),
      ]),
    ],
    nodeCard([
      nodeSection(Icons.monitor_heart_outlined, 'NODE Pulse'),
      nodeNote('Причины сбоев: запросы поиска и онлайн, LAN, фактическое качество, буфер и ресурсы. Разовый анализ существующего журнала.'),
      FilledButton.icon(onPressed: () => showModalBottomSheet<void>(
        context: context, isScrollControlled: true, useSafeArea: true,
        builder: (_) => NodePulseSheet(load: () => native.invokeMethod('pulse'))),
        icon: const Icon(Icons.timeline), label: const Text('Открыть NODE Pulse')),
    ]),
  ];

  Widget connectionShortcut() {
    final ready = stateFresh && running && state['panelReady'] == true;
    final url = ready ? lanPanelAddress(state['panelUrl']) : null;
    return nodeCard([
      nodeSection(Icons.language_rounded, 'Подключение к станции'),
      nodeNote(!stateFresh ? 'Состояние не проверено.' : url != null
          ? 'Откройте панель на другом устройстве в домашней сети.'
          : ready ? 'Адрес панели не подтверждён. Проверьте подключение браузера.'
          : 'Для файлов и трансляций нужна локальная HTTPS-панель. Настройте её один раз.'),
      if (url != null) ...[
        SelectableText(url,
          style: const TextStyle(color: accent, fontWeight: FontWeight.w600)),
        const SizedBox(height: 8),
        PanelQr(url: url),
        TextButton.icon(
          onPressed: () async {
            await Clipboard.setData(ClipboardData(text: url));
            message('Адрес скопирован');
          },
          icon: const Icon(Icons.copy), label: const Text('Копировать адрес'),
        ),
      ],
      TextButton.icon(
        onPressed: () => openPage(OmniPage.browser, rememberOrigin: true),
        icon: const Icon(Icons.settings_outlined), label: const Text('Настроить подключение браузера'),
      ),
    ]);
  }

  Future<void> openActivePlayback() => _openMedia(_MediaDestination.playback);
  Future<void> openPersonalMedia() => _openMedia(_MediaDestination.library);

  List<Widget> filesPage() => [
    if(tvToolkitEnabled&&toolkitFileTarget!=null&&selectedTv?['id']==toolkitFileTarget)
      nodeNote('Файлы для ${selectedTv?['name']??'выбранного ТВ'}. Если файла ещё нет, примите его через NODE Drop.'),
    if (stateFresh && state['dropState'] is String) dropCard()
    else nodeCard([
      nodeSection(Icons.folder_outlined, 'Приём файлов'),
      nodeNote(!stateFresh ? 'Состояние приёма неизвестно. Обновите данные.'
          : 'Служба приёма файлов недоступна. Проверьте подключение к станции.'),
      if (!stateFresh) button('Обновить состояние', Icons.refresh, refresh),
    ]),
    nodeCard([
      nodeSection(Icons.folder_copy_outlined,'Несколько файлов'),
      nodeNote('Очередь до 10 файлов: разрешение на телефоне, приём по одному, сохранение в телефоне.'),
      TextButton.icon(onPressed:()=>Navigator.of(context).push(MaterialPageRoute<void>(builder:(_)=>DropQueueScreen(native:native))),
        icon:const Icon(Icons.arrow_forward),label:const Text('Открыть очередь файлов')),
    ]),
    connectionShortcut(),
    nodeCard([
      nodeSection(Icons.video_library_outlined, 'Личные медиа'),
      nodeNote('Смотрите видео с телефона или сохраните копию на выбранном ТВ. Для просмотра с телефона оставьте станцию включённой.'),
      TextButton.icon(
        onPressed: operation.isEmpty ? openPersonalMedia : null,
        icon: const Icon(Icons.folder_open),
        label: const Text('Открыть медиатеку'),
      ),
    ]),
  ];

  List<Widget> streamsPage() => [
    nodeCard([nodeSection(Icons.folder_outlined,'Файлы и медиатека'),
      toolLink(Icons.folder_outlined,'Файлы','Приём, передача, QR и личные медиа',OmniPage.files),
    ]),
    if (stateFresh && state['castSupported'] == true)
      nodeCard([ExpansionTile(
        key:const ValueKey('media-cast-guide'),tilePadding:EdgeInsets.zero,
        leading:const Icon(Icons.cast,color:accent),title:const Text('Трансляции'),
        subtitle:const Text('Видео с iPhone или ПК'),children:[

        const StationRow(Icons.language, '1. Подключите оба устройства',
          'Откройте панель в двух браузерах и дайте им доступ «Управление».'),
        const StationRow(Icons.desktop_windows_outlined, '2. На экране приёма',
          'Выберите «Принимать видео». Появится код.'),
        const StationRow(Icons.send_to_mobile, '3. На устройстве с видео',
          'Выберите файл и введите код с экрана приёма.'),
        const Divider(height: 16),
        nodeNote('Видео идёт по локальной сети без записи на станцию. Нужен формат, который поддерживает браузер. AirPlay и повтор экрана недоступны.'),
        connectionShortcut(),
      ])],focus:true)
    else nodeCard([
      nodeSection(Icons.cast, 'Трансляции видео'),
      nodeNote(!stateFresh ? 'Не удалось подтвердить доступность трансляций.'
          : 'Трансляции в этой сборке недоступны. Передача готовых файлов остаётся в разделе «Файлы».'),
      if (!stateFresh) button('Обновить состояние', Icons.refresh, refresh),
    ]),
  ];

  List<Widget> settingsOverview() => [
    nodeCard([
      nodeSection(Icons.system_update_alt, 'Обновление NODE01'),
      nodeNote('Версия ${state['version'] ?? '—'} · ручная проверка'),
      if (downloadingUpdate && (state['updateTotal'] as num? ?? 0) > 0)
        nodeNote('Скачано ${((state['updateBytes'] as num? ?? 0) / 1048576).floor()} из ${((state['updateTotal'] as num) / 1048576).ceil()} МБ'),
      button(
        'Проверить обновление',
        Icons.system_update_alt,
        () => run('Проверяем обновление…', updateApp),
      ),
      ListTile(contentPadding:EdgeInsets.zero,leading:const Icon(Icons.analytics_outlined,color:accent),
        title:const Text('После обновления'),subtitle:const Text('Сравнить контрольные замеры'),
        trailing:const Icon(Icons.chevron_right),
        onTap:operation.isNotEmpty?null:()=>Navigator.of(context).push(MaterialPageRoute<void>(builder:(_)=>
          AfterUpdateScreen(native:native,tvId:selectedTv?['id'] as String?,tvName:selectedTv?['name']?.toString())))),
    ], focus: true),
    nodeCard([
      nodeSection(Icons.hub_outlined, 'Станция'),
      toolLink(Icons.dns_outlined,'Сервер','Службы и управление запуском',OmniPage.station),
      toolLink(Icons.monitor_heart_outlined,'Нагрузка','Графики и монитор OLED',OmniPage.phoneResources),
      toolLink(Icons.language_rounded, 'Подключение браузера',
        'QR-код и права устройств', OmniPage.browser),
      ListTile(contentPadding:EdgeInsets.zero,leading:const Icon(Icons.network_check,color:accent),
        title:const Text('Сеть и доступ'),subtitle:const Text('Поиск и способы подключения'),
        trailing:const Icon(Icons.chevron_right),onTap:()=>Navigator.of(context).push(
          MaterialPageRoute<void>(builder:(_)=>NetworkRoutesScreen(native:native,onOpenSources:openSourceSettings)))),
      toolLink(Icons.fact_check_outlined, 'Диагностика',
        'Журналы и тесты', OmniPage.diagnostics),
    ]),
    nodeCard([
      nodeSection(Icons.settings_outlined, 'Приложение'),
      toolLink(Icons.palette_outlined, 'Оформление и экран',
        'Анимации и показатели на экране блокировки', OmniPage.appearance),
      toolLink(Icons.restart_alt, 'Восстановление',
        'Автозапуск и восстановление службы', OmniPage.recovery),
      toolLink(Icons.lock_outline, 'Резервные копии',
        'Зашифрованный профиль, история и откат', OmniPage.backup),
      toolLink(Icons.memory, 'Дополнительно',
        'Режимы производительности', OmniPage.advanced),
    ]),
  ];

  List<Widget> browserSettings() => [
    if (stateFresh) panelCard()
    else nodeCard([
      nodeNote('Нет свежего состояния веб-панели.'),
      button('Обновить состояние', Icons.refresh, refresh),
    ]),
    if (stateFresh && !serverActive)
      nodeCard([
        nodeNote('Для веб-панели нужен общий локальный шлюз. Откройте управление сервером, чтобы запустить его.'),
        button('К запуску сервера', Icons.play_arrow, openStationControls),
      ]),
  ];

  List<Widget> appearanceSettings() => [
    nodeCard([
      nodeSection(Icons.palette_outlined, 'Оформление и экран'),
      SwitchListTile(
        contentPadding: EdgeInsets.zero,
        title: const Text('Уменьшить движение'),
        subtitle: const Text('Мгновенная смена экранов, без переходов. Системные настройки доступности также учитываются.'),
        value: reduceMotion,
        onChanged: operation.isEmpty ? (v) => run('Сохраняем…', () async {
          await save('reduceMotion', v);
          setState(() => reduceMotion = v);
        }) : null,
      ),
      SwitchListTile(
        contentPadding: EdgeInsets.zero,
        title: const Text('Показатели на экране блокировки'),
        subtitle: const Text('Только CPU, RAM и скорость сети из уведомления NODE01. Видимость зависит от настроек Android.'),
        value: lockMetrics,
        onChanged: operation.isEmpty ? (v) => run('Сохраняем…', () async {
          await save('lockMetrics', v);
          setState(() => lockMetrics = v);
        }) : null,
      ),
      nodeNote('OLED-монитор открывается из постоянной кнопки «Монитор». Он не подменяет системный Always-on Display.'),
    ]),
  ];

  Future<void> cleanTemporaryFiles() async {
    final plan=await native.invokeMapMethod<String,dynamic>('previewTempCleanup')??{};
    if(!mounted)return;
    final bytes=plan['bytes'],files=plan['files'],token=plan['token'];
    if(bytes is! num||files is! int||token is! String||files<=0){
      message(plan['busy']==true?'Часть временных файлов сейчас занята. Повторите проверку позже.':'Просроченных временных файлов нет.');
      return;
    }
    final amount='${(bytes/1048576).toStringAsFixed(2)} МБ';
    if(!await confirm('Освободить $amount?',
      'Удалим $files просроченных незавершённых временных файлов NODE01. Буфер видео, фильмы, настройки, журналы, базы и ключи не затрагиваются.', 'Очистить'))return;
    if(!mounted)return;
    final result=await native.invokeMapMethod<String,dynamic>('cleanTempFiles',{'token':token,'confirmed':true})??{};
    if(!mounted)return;
    final removed=result['bytes'] as num? ?? 0,skipped=result['skipped'] as int? ?? 0;
    message('Освобождено ${(removed/1048576).toStringAsFixed(2)} МБ.${skipped>0?' Занятые или изменённые файлы оставлены.':''}');
  }

  List<Widget> recoverySettings() => [
    nodeCard([
      nodeSection(Icons.restart_alt, 'Восстановление'),
      SwitchListTile(
        contentPadding: EdgeInsets.zero,
        title: const Text('Автозапуск после перезагрузки'),
        subtitle: const Text(
          'После разблокировки, только если сервер не был остановлен вручную.',
        ),
        value: state['autoBoot'] == true,
        onChanged: stateFresh && operation.isEmpty ? (v) => run('Сохраняем…', () async {
          await native.invokeMethod('autoBoot', {'enabled': v});
          await refresh();
        }) : null,
      ),
      nodeNote(
        'Служба ожидает Wi-Fi и ограничивает повторные запуски при ошибке. ТВ ищет знакомый сервер в локальной сети.',
      ),
      TextButton.icon(
        onPressed: () => openPage(OmniPage.diagnostics),
        icon: const Icon(Icons.fact_check_outlined),
        label: const Text('Открыть диагностику'),
      ),
    ]),
    nodeCard([
      nodeSection(Icons.cleaning_services_outlined,'Временные файлы'),
      nodeNote('Только собственные незавершённые загрузки обновления и старые результаты сетевых проб. Личные файлы и активный кэш не удаляются.'),
      button('Проверить объём',Icons.storage_outlined,()=>run('Проверяем временные файлы…',cleanTemporaryFiles)),
    ]),
  ];

  List<Widget> backupSettings() => [
    nodeCard([
      nodeSection(Icons.lock_outline, 'Резервная копия'),
      nodeNote('Сохраните зашифрованный файл с набором и кодом расширений и настройкой поиска. Ключи, привязки ТВ, журналы и данные серверных модулей в него не входят.'),
      TextButton.icon(
        onPressed: operation.isEmpty ? () => run('Сохраняем резервную копию…', exportEncrypted) : null,
        icon: const Icon(Icons.save_alt),
        label: const Text('Сохранить зашифрованную копию'),
      ),
      TextButton.icon(
        onPressed: operation.isEmpty ? () => run('Восстанавливаем…', importEncrypted) : null,
        icon: const Icon(Icons.restore),
        label: const Text('Восстановить из файла'),
      ),
    ]),
    nodeCard([
      nodeSection(Icons.history, 'История и откат'),
      nodeNote('До 6 локальных редакций, общий лимит 6 МиБ. Копии не отправляются в сеть. Откат не останавливает серверы и не меняет привязки телевизоров.'),
      TextButton.icon(
        onPressed: operation.isEmpty ? () => run('Сохраняем точку восстановления…', () async {
          await native.invokeMethod('profileCheckpoint');
          message('Текущая редакция сохранена.');
        }) : null,
        icon: const Icon(Icons.bookmark_add_outlined),
        label: const Text('Сохранить контрольную точку'),
      ),
      TextButton.icon(
        onPressed: operation.isEmpty ? () => run('Восстанавливаем…', restore) : null,
        icon: const Icon(Icons.undo),
        label: const Text('История настроек / откат расширений'),
      ),
    ]),
  ];

  List<Widget> advancedSettings() => [
    healthGuardPanel(controls:true),
    nodeCard([
      nodeSection(Icons.memory, 'Расширенные настройки производительности'),
      SwitchListTile(
        contentPadding: EdgeInsets.zero,
        title: const Text('Нативный сборщик Rust'),
        subtitle: Text(
          metrics['metricsBackend'] == 'rust'
              ? 'Активен · без отдельного процесса'
              : metrics['metricsBackend'] == 'java'
              ? 'Java · резервный сборщик'
              : 'Ожидаем первый замер',
        ),
        value: state['nativeMetrics'] != false,
        onChanged: operation.isEmpty
            ? (v) => run('Сохраняем…', () async {
                await native.invokeMethod('metricsMode', {'enabled': v});
                await refresh();
              })
            : null,
      ),
      SwitchListTile(
        contentPadding: EdgeInsets.zero,
        title: const Text('Разбор метаданных Rust'),
        subtitle: const Text('Большие файлы метаданных · Java как резерв'),
        value: state['nativeTorrent'] != false,
        onChanged: operation.isEmpty ? (v) => run('Сохраняем…', () async {
          await native.invokeMethod('torrentMode', {'enabled': v});
          await refresh();
        }) : null,
      ),
    ]),
  ];

  Future<void> togglePlugin(Map plugin, bool enabled) async {
    final url = plugin['url'] as String;
    bool onlineVariant(String u) =>
        u.endsWith('/online.js') || u.endsWith('/mi8-live.js');
    final next = [
      for (final p in plugins)
        if (p['url'] == url)
          {...p, 'enabled': enabled}
        else if (enabled && onlineVariant(url) && onlineVariant(p['url']))
          {...p, 'enabled': false}
        else
          p,
    ];
    await publish({'plugins': next});
  }

  Future<void> exportPortable() async {
    final portable = portableProfile(config);
    await native.invokeMethod('shareProfile', {
      'profile': jsonEncode(portable),
    });
  }

  Future<void> importPortable() async {
    final controller = TextEditingController();
    final value = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Импорт профиля'),
        content: TextField(
          controller: controller,
          maxLines: 6,
          decoration: const InputDecoration(
            hintText: 'Вставьте текст профиля NODE01',
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text('Отмена'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, controller.text),
            child: const Text('Проверить'),
          ),
        ],
      ),
    );
    controller.dispose();
    if (value == null || value.isEmpty) return;
    final imported = parsePortableProfile(value);
    if (!await confirm(
      'Применить переносимый профиль?',
      'Будут загружены ${(imported['plugins'] as List).length} расширений из проверенных вами ссылок. Локальные расширения, телевизоры и ключи останутся.',
      'Применить',
    ))
      return;
    final next = <Json>[
      for (final p in plugins)
        if (!portableUrl(p['url'])) Map<String, dynamic>.from(p),
    ];
    for (final p in imported['plugins']) {
      final matches = catalog.where((a) => builtin(a)['url'] == p['url']);
      final built = matches.isEmpty ? null : matches.first;
      if (built != null) {
        next.add({...builtin(built), 'enabled': p['enabled']});
      } else {
        final url = p['url'] as String,
            js = await fetchText(p['url'] as String);
        if (js.trim().isEmpty || js.trimLeft().startsWith('<'))
          throw const FormatException('По адресу нет JavaScript');
        next.add({
          'name': Uri.parse(url).pathSegments.last,
          'url': url,
          'source': js,
          'enabled': p['enabled'],
        });
      }
    }
    await publish({
      'plugins': next,
      'managedParser': imported['managedParser'],
    }, startServer: running);
    fields();
    render();
  }

  Future<void> restorePlugin(Map plugin) async {
    final url = plugin['url'] as String;
    final raw = await native.invokeMethod<String>('profilePluginHistory', {'url': url}) ?? '[]';
    final rows = (jsonDecode(raw) as List).cast<Map>();
    if (!mounted) return;
    if (rows.isEmpty) {
      message('Предыдущих отличающихся версий этого расширения нет.');
      return;
    }
    final snapshot = await showDialog<Map>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text('Версии · ${plugin['name']}'),
        content: SizedBox(
          width: double.maxFinite,
          child: ListView(
            shrinkWrap: true,
            children: [
              nodeNote('Локальные копии. Изменится только код этого расширения, не его включение или настройки ТВ.'),
              for (final row in rows)
                ListTile(
                  title: Text('Редакция № ${row['rev']}'),
                  subtitle: Text('${DateTime.fromMillisecondsSinceEpoch(row['time'] as int).toLocal().toString().substring(0, 16)} · ${((row['bytes'] as int) / 1024).ceil()} КиБ\nSHA-256: ${row['hash']}…'),
                  onTap: () => Navigator.pop(ctx, row),
                ),
            ],
          ),
        ),
        actions: [TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Отмена'))],
      ),
    );
    if (snapshot == null || !mounted) return;
    if (!await confirm(
      'Вернуть код из № ${snapshot['rev']}?',
      'Текущий код сохранится в истории. Другие расширения, настройки и привязки ТВ не изменятся. Сеть не нужна.',
      'Вернуть код',
    )) return;
    final source = await native.invokeMethod<String>('profilePluginSource', {'id': snapshot['id'], 'url': url});
    if (source == null || source.isEmpty || !mounted) return;
    final next = restorePluginCode(config, url, source);
    if (next == null) { message('Код уже актуален.'); return; }
    await publish({'plugins': next});
  }

  List<Widget> storePage() {
    final available = availableBuiltins(plugins);
    final id = extensionTvId;
    final tvName = id == null ? 'все ТВ' : selectedTv!['name'] as String;
    final overrides = id == null ? <String,dynamic>{} : tvOverrides(config,id);
    final enabled = plugins.where((p)=>pluginEnabledFor(p as Map,overrides)).length;
    final ack = id == null || !stateFresh ? null : state['ack.$id'];
    final applied = id != null && tvRecentlyConnected(id) && ack == '${config['rev']}:ok';
    final pending = id != null && ack == '${config['rev']}:pending';
    return [
      if (!catalogOpen) ...[
        button('Открыть каталог', Icons.extension_outlined,
          () => openPage(OmniPage.catalog)),
        const SizedBox(height: 12),
      ],
      extensionScopePicker(),
      if (!catalogOpen) nodeCard([
        nodeSection(Icons.extension_outlined, id==null ? 'Общие настройки' : 'Профиль выбранного ТВ'),
        Text(id==null ? 'По умолчанию включено $enabled из ${plugins.length}' : 'Настроено $enabled из ${plugins.length}',
          style: const TextStyle(fontSize:19,fontWeight:FontWeight.w700)),
        if (id!=null)
          ListTile(
            dense:true, contentPadding:EdgeInsets.zero,
            leading:Icon(applied ? Icons.check_circle_outline : Icons.info_outline,color: applied ? successColor : Colors.amber),
            title:Text(applied ? 'Профиль подтверждён на ТВ' : pending ? 'Ожидает открытия Lampa' : 'ТВ ещё не подтвердил профиль'),
            subtitle:Text(!tvRecentlyConnected(id) ? 'Нет свежей связи с $tvName' : 'Версия настроек № ${config['rev']}'),
            trailing:applied ? null : const Icon(Icons.chevron_right),
            onTap:applied ? null : () => openPage(OmniPage.televisions),
          )
        else
          nodeNote('Действует для всех ТВ без индивидуальных настроек. Выберите ТВ отдельно, чтобы изменить только его профиль.'),
        if (id!=null && plugins.isEmpty)
          button('Настроить стартовый набор', Icons.auto_awesome_outlined,
            () => installWithChoice(selectedTv!, 'profile')),
        if (plugins.isEmpty && id==null)
          nodeNote('Откройте каталог, чтобы добавить расширения.'),
        TextButton.icon(onPressed: operation.isEmpty ? () => run('Загружаем расширение…', addUrl) : null,
          icon: const Icon(Icons.add_link), label: const Text('Добавить по ссылке')),
        ExpansionTile(
          title: const Text('Импорт и экспорт профиля'), tilePadding: EdgeInsets.zero,
          children: [
            TextButton.icon(onPressed: operation.isEmpty ? () => run('Экспорт…', exportPortable) : null,
              icon: const Icon(Icons.ios_share), label: const Text('Поделиться профилем')),
            TextButton.icon(onPressed: operation.isEmpty ? () => run('Импорт…', importPortable) : null,
              icon: const Icon(Icons.download_outlined), label: const Text('Импортировать профиль')),
          ],
        ),
      ], focus: true),
      if (!catalogOpen && plugins.isNotEmpty) ...[
        nodeLabel('Добавленные расширения'),
        for (final p in plugins)
          nodeCard([
            Row(children: [
              Icon(pluginEnabledFor(p,overrides)?Icons.check_circle_outline:Icons.extension_outlined,
                color:pluginEnabledFor(p,overrides)?accent:dim),
              const SizedBox(width:10),
              Expanded(child: Column(crossAxisAlignment:CrossAxisAlignment.start, children:[
                Text(p['name'].toString(),style:const TextStyle(fontWeight:FontWeight.w700,fontSize:16)),
                const SizedBox(height:3),
                Text(id==null
                    ? (pluginEnabledFor(p,overrides)?'Включено по умолчанию':'Выключено по умолчанию')
                    : (pluginEnabledFor(p,overrides)?'Включено на $tvName':'Выключено на $tvName')+
                      (overrides.containsKey(p['url'])?' · индивидуально':' · общий профиль'),
                  style:const TextStyle(color:dim,fontSize:12)),
              ])),
              Switch(
                key:ValueKey('enabled:${p['url']}'),
                value:pluginEnabledFor(p,overrides),
                onChanged:operation.isEmpty ? (v)=>run('Сохраняем…',()=>setScopedPlugin(p,v,id)) : null,
              ),
              PopupMenuButton<String>(
                key:ValueKey('extension-menu:${p['url']}'),
                tooltip:'Действия: ${p['name']}',
                enabled:operation.isEmpty,
                onSelected:(v) async {
                  if(v=='inherit' && id!=null){
                    await run('Сохраняем…',()=>clearScopedPlugin(p,id));return;
                  }
                  if(v=='restore'){await run('Восстанавливаем…',()=>restorePlugin(p));return;}
                  if(v=='update'){await run('Проверяем обновления…',()=>addUrl(p['url'],plugins.indexOf(p)));return;}
                  if(v=='remove'&&await confirm('Удалить расширение со всех ТВ?',
                      '${p['name']}. Для отключения только на выбранном ТВ используйте переключатель.', 'Удалить')){
                    await run('Сохраняем…',()=>publish({'plugins':List.of(plugins)..remove(p)}));
                  }
                },
                itemBuilder:(_)=>[
                  if(id!=null&&overrides.containsKey(p['url']))const PopupMenuItem(value:'inherit',child:Text('Вернуть общую настройку')),
                  if(!p['url'].startsWith('built:')&&!communityStarter.any((addon)=>addon.url==p['url'])) const PopupMenuItem(value:'update',child:Text('Проверить обновление кода')),
                  const PopupMenuItem(value:'restore',child:Text('Предыдущая версия')),
                  const PopupMenuItem(value:'remove',child:Text('Удалить со всех ТВ')),
                ],
              ),
            ]),
          ]),
      ],
      if (catalogOpen) ...[
      nodeNote('Встроенные дополнения можно добавить в общий профиль или только для выбранного ТВ.'),
      nodeLabel('Каталог встроенных расширений'),
      if (available.isEmpty)
        nodeNote('Все встроенные расширения уже добавлены.'),
      for (final addon in available)
        nodeCard([
          Row(children:[
            Expanded(child:Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
              Text(addon['name']!,style:const TextStyle(fontWeight:FontWeight.w700,fontSize:16)),
              const SizedBox(height:4),
              Text(addon['desc']!,style:const TextStyle(color:dim,fontSize:13)),
            ])),
            const SizedBox(width:8),
            IconButton(
              key:ValueKey('catalog:${addon['name']}'),
              tooltip:'Добавить ${addon['name']}',
              icon:const Icon(Icons.add_circle_outline,color:accent),
              onPressed:operation.isEmpty ? ()=>run('Добавляем…',()=>addScopedPlugin(builtin(addon),id)) : null,
            ),
          ]),
        ]),
      ],
      if (!catalogOpen) ...[
        nodeNote('Изменения профиля применяются при следующем открытии Lampa. Пользовательские настройки ТВ сохраняются.'),
        nodeNote('На ТВ управление набором доступно через NODE01 · Настройка. Штатный каталог Lampa не показывает управляемые расширения.'),
      ],
    ];
  }
  Widget navigationList(){
    final page=currentPage;
    if(page==OmniPage.cinema){return KeyedSubtree(key:const ValueKey('page:cinema'),child:cinemaBody());}
    final compact=MediaQuery.textScalerOf(context).scale(14)>21;
    return PageStorage(key:ValueKey('page:${page.stableKey}'),bucket:navigationStorage,
                          child:NotificationListener<ScrollEndNotification>(
                          onNotification:(notice){
                            if(notice.depth==0&&currentPage==page&&navigation.recordScroll(page,notice.metrics.pixels.clamp(0.0,100000.0).toDouble()))saveNavigation();
                            return false;
                          },child:ListView(
                        controller:scrollForPage(page),key: PageStorageKey(page.stableKey),
                        padding: const EdgeInsets.fromLTRB(18, 12, 18, 20),
                        children: [
                          Text(
                            page.title,
                            style: TextStyle(
                              fontSize: compact?22:31,
                              letterSpacing: -1.1,
                              fontWeight: FontWeight.w700,
                            ),
                          ),
                          SizedBox(height: compact?8:18),
                          ...pageContent().map((child)=>PageStorage(
                            bucket:navigationContentStorage.putIfAbsent(page,PageStorageBucket.new),
                            child:child)),

                        ],
                      )));
  }

  Widget stationHeader() => Padding(
    padding: const EdgeInsets.fromLTRB(20, 18, 18, 12),
    child: LayoutBuilder(builder: (context, constraints) {
      // Give the brand and full server status separate rows when the scaled
      // text no longer has room side by side. Keep the system font scale.
      final compact = constraints.maxWidth <
          260 * MediaQuery.textScalerOf(context).scale(14) / 14;
      const mark = SizedBox(
        width: 32, height: 32,
        child: CustomPaint(painter: NodeMark()),
      );
      const brand = Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          mainAxisSize: MainAxisSize.min,
          children: [
            Text('NODE01', style: TextStyle(fontSize: 19, fontWeight: FontWeight.w800, letterSpacing: -.7)),
            Text('MEDIA HUB', style: TextStyle(color: dim, fontSize: 9, fontWeight: FontWeight.w700, letterSpacing: 1.7)),
          ],
      );
      final monitor = InkWell(
        key: const ValueKey('station-monitor-entry'),
        borderRadius: BorderRadius.circular(12),
        onTap: () => openPage(OmniPage.phoneResources,
          rememberOrigin: ![OmniPage.phoneResources,OmniPage.resourceCharts,OmniPage.resourceModules].contains(currentPage)),
        child: Semantics(
          button: true, excludeSemantics: true,
          label: 'Открыть монитор станции. $headline',
          child: ConstrainedBox(
            constraints: const BoxConstraints(minHeight: 48),
            child: Row(
              mainAxisAlignment: MainAxisAlignment.end,
              children: [
                Container(
                  padding: const EdgeInsets.all(6),
                  decoration: BoxDecoration(color: surface, borderRadius: BorderRadius.circular(10)),
                  child: Icon(Icons.monitor_heart_rounded,
                    color: !stateFresh ? Colors.amber : running ? cyan : dim, size: 19),
                ),
                const SizedBox(width: 6),
                Flexible(child: Column(
                  crossAxisAlignment: CrossAxisAlignment.end,
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    const Text('Монитор', style: TextStyle(color: accent, fontWeight: FontWeight.w700, fontSize: 14)),
                    Text(headline, textAlign: TextAlign.end,
                      style: const TextStyle(color: dim, fontSize: 11)),
                  ],
                )),
              ],
            ),
          ),
        ),
      );
      return compact
          ? Row(children: [
              Semantics(label:'NODE01',child:mark),const SizedBox(width:12),
              Expanded(child:monitor),
            ])
          : Row(children: [
              mark, const SizedBox(width: 8), const Expanded(child: brand), Flexible(child: monitor),
            ]);
    }),
  );

  // Use the same tab keys and handlers in both layouts. At large font sizes
  // each visible label gets its own space rather than shrinking system text.
  Widget rootNavigation() {
    const tabs=[
      ('cinema','Кино',Icons.movie_outlined),
      ('television','ТВ',Icons.tv),('streams','Медиа',Icons.cast),
      ('settings','Настройки',Icons.settings_outlined),
    ];
    final index=_rootTabs.indexOf(currentPage.tab);
    final scaled=MediaQuery.textScalerOf(context).scale(14);
    if(scaled<=21 && MediaQuery.sizeOf(context).width>=320){
      return NavigationBar(height:72,backgroundColor:Colors.transparent,selectedIndex:index,
        labelBehavior:NavigationDestinationLabelBehavior.alwaysShow,
        animationDuration:motion?const Duration(milliseconds:200):Duration.zero,
        onDestinationSelected:selectPage,
        destinations:[for(final tab in tabs) NavigationDestination(
          key:ValueKey('omni:${tab.$1}'),icon:Icon(tab.$3),label:tab.$2,tooltip:tab.$2)],
      );
    }
    Widget cell(int i){
      final tab=tabs[i],selected=i==index;
      return Expanded(child:Semantics(key:ValueKey('omni:${tab.$1}'),selected:selected,button:true,
        child:Material(color:selected?cardHighlight:Colors.transparent,child:InkWell(
          onTap:()=>selectPage(i),child:ConstrainedBox(constraints:const BoxConstraints(minHeight:48),
            child:Center(child:Text(tab.$2,textAlign:TextAlign.center,
              style:TextStyle(fontFamily:'Onest',fontSize:11.5,
                color:selected?accent:dim,fontWeight:selected?FontWeight.w700:FontWeight.w500))))))));
    }
    return Column(mainAxisSize:MainAxisSize.min,children:[
      Row(children:[cell(0),cell(1)]),
      Row(children:[cell(2),cell(3)]),
    ]);
  }

  @override
  Widget build(BuildContext context) => PopScope(
    canPop: navigation.backTarget == null && !(tvToolkitEnabled && currentPage==OmniPage.televisions && toolkitConnectionId!=null),
    onPopInvokedWithResult: (didPop, _) {
      if (!didPop) backPage();
    },
    child: Scaffold(
    body: SafeArea(
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 620),
          child: Column(
            children: [
              if(currentPage==OmniPage.cinema)cinemaTopBar() else stationHeader(),
              if (operation.isNotEmpty) ...[
                if (downloadingUpdate && (state['updateTotal'] as num? ?? 0) > 0)
                  LinearProgressIndicator(
                    value: ((state['updateBytes'] as num? ?? 0) /
                      (state['updateTotal'] as num)).clamp(0.0, 1.0).toDouble(),
                  )
                else
                  const SizedBox(height: 2, child: ColoredBox(color: accent)),
                Padding(
                  padding: const EdgeInsets.all(10),
                  child: Row(
                    children: [
                      Expanded(
                        child: Text(
                          adbInstalling
                              ? cancelBatch
                                    ? 'Отмена операции…'
                                    : state['adbBusy'] == true
                                    ? "$operation · ${state['adbStage']}"
                                    : operation
                              : operation,
                        ),
                      ),
                      if (adbInstalling)
                        TextButton(
                          onPressed: cancelBatch
                              ? null
                              : () async {
                                  cancelBatch = true;
                                  render();
                                  await native.invokeMethod('cancelAdb');
                                },
                          child: const Text('Отмена'),
                        ),
                    ],
                  ),
                ),
              ],
              if (!loading && navigation.backTarget != null)
                Padding(padding: const EdgeInsets.symmetric(horizontal: 12),
                  child: sectionBack(backLabel(navigation.backTarget!), backPage)),
              Expanded(
                child: loading
                    ? const Center(child: CircularProgressIndicator())
                    : currentPage==OmniPage.cinema?navigationList():AnimatedSwitcher(
                        duration: motion ? const Duration(milliseconds: 180) : Duration.zero,
                        switchInCurve: Curves.easeOutCubic,
                        switchOutCurve: Curves.easeIn,
                        // Render only the incoming page; no double painting over the outgoing one.
                        layoutBuilder: (current, previous) => current ?? const SizedBox.shrink(),
                        transitionBuilder: (child, animation) => FadeTransition(
                          opacity: animation, child: child,
                        ),
                        child: navigationList(),
                    ),
              ),
            ],
          ),
        ),
      ),
    ),
    bottomNavigationBar: SafeArea(
      top: false,
      child: Padding(
        padding: EdgeInsets.fromLTRB(MediaQuery.sizeOf(context).width < 400 ? 4 : 14, 0,
            MediaQuery.sizeOf(context).width < 400 ? 4 : 14, 8),
        child: Container(
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(26),
            border: Border.all(color: edge),
            color: navigationSurface,
          ),
          child: ClipRRect(
            borderRadius: BorderRadius.circular(25),
            child: rootNavigation(),
          ),
        ),
      ),
    ),
    ),
  );
}
