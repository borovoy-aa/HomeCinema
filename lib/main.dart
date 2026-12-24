import 'dart:async';
import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:flutter/foundation.dart' show mapEquals;
import 'package:material_ui/material_ui.dart';

import 'domain.dart';
import 'starter_pack.dart';
import 'telemetry_view.dart';
import 'palette.dart';
import 'ui/components.dart';
import 'ui/node_mark.dart';
import 'ui/source_picker.dart';
import 'ui/pulse.dart';
import 'ui/oled_monitor.dart';

const native = MethodChannel('homecinema/android');
void main() => runApp(const HomeCinema());

class HomeCinema extends StatelessWidget {
  const HomeCinema({super.key});
  @override
  Widget build(BuildContext context) => MaterialApp(
    title: 'NODE01',
    debugShowCheckedModeBanner: false,
    theme: ThemeData(
      useMaterial3: true,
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
          textStyle: const TextStyle(fontWeight: FontWeight.w700, fontSize: 15),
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
    home: const Dashboard(),
  );
}

class Dashboard extends StatefulWidget {
  const Dashboard({super.key});
  @override
  State<Dashboard> createState() => _DashboardState();
}

class _DashboardState extends State<Dashboard> with WidgetsBindingObserver {
  int page = 0, serverArea = 0;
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

  final List<Json> tvs = [];
  final Map<String, String> adbChecks = {};
  // A manual, authenticated ADB observation. Do not infer installation state
  // from the linked profile, a previous deployment, or the availability of a port.
  final Map<String, Map> tvClientChecks = {};
  int get recentTvs => tvs.where((tv) {
    final age = state['seen.${tv['id']}'];
    return stateFresh && running &&
        state['linked.${tv['id']}'] == true &&
        age is int &&
        age <= 150;
  }).length;
  bool managedParser = false;
  Timer? timer;
  bool foreground = true, refreshing = false;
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
    WidgetsBinding.instance.addObserver(this);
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
      await refresh();
      scheduleRefresh();
    } catch (_) {
      message('Не удалось прочитать данные приложения');
    }
    loading = false;
    render();
  }

  void selectPage(int index) {
    setState(() {page = index; if (index == 1) serverArea = 0;});
    native.invokeMethod('tracePage', {'page': index}).catchError((_) => null);
    if (index == 1) refresh();
  }

  void fields() {
    managedParser = config['managedParser'] == true;
  }

  void scheduleRefresh() {
    timer?.cancel();
    if (!mounted || !foreground) return;
    timer = Timer.periodic(
      Duration(seconds: adbInstalling ? 1 : 15),
      (_) => refresh(),
    );
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState lifecycle) {
    foreground = lifecycle == AppLifecycleState.resumed;
    if (!foreground && oledMonitorOpen) {
      oledAwake = false;
      oledDimmed = false;
      monitorRevision.value++;
      unawaited(setOledAwake(false));
    }
    scheduleRefresh();
    if (foreground) {
      // A resumed monitor may dim again, but never silently resume holding.
      if (oledMonitorOpen) unawaited(setOledAwake(false));
      refresh();
      refreshSources();
    }
  }

  Future<void> refreshSources() async {
    try {
      await native.invokeMethod('checkSources');
      await refresh();
    } catch (_) {
      // The server can be stopped while the app is in the background.
    }
  }

  Future<void> starterSource() async {
    final status = await native.invokeMethod<String>('starterSource');
    await refresh();
    message(status ?? 'Проверка завершена. Состояние источников в каталоге.');
  }

  Future<void> chooseSource() async {
    String? raw;
    try {
      raw = await native.invokeMethod<String>('sourceCatalog');
    } on PlatformException catch (e) {
      if (!mounted) return;
      message(e.message ?? 'Не удалось загрузить каталог источников. Повторите проверку.');
      return;
    }
    final rows = (jsonDecode(raw ?? '[]') as List).cast<Map>();
    if (!mounted) return;
    final selected = await showDialog<String>(
      context: context,
      builder: (ctx) => SourcePicker(rows: rows),
    );
    if (selected == null) return;
    if (selected == '__advanced__') {
      await openSources();
      return;
    }
    try {
      await native.invokeMethod('addSource', {'id': selected});
      await refresh();
      message('Источник проверен и добавлен. Можно проверить поиск.');
    } on PlatformException catch (e) {
      if (!mounted) return;
      final advanced = await confirm(
        'Источник не подключён',
        e.message ?? 'Нужна дополнительная настройка.',
        'Открыть настройки',
      );
      if (advanced) await openSources();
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

  Future<void> openSources() async {
    final pass = await native.invokeMethod<String>('parserLogin') ?? '';
    if (pass.isNotEmpty && mounted) {
      final agreed = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
          title: const Text('Вход в Prowlarr'),
          content: const Text(
            'Имя: homecinema. Скопируйте локальный пароль, откройте Indexers и добавьте разрешённый источник. Затем вернитесь сюда.',
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx),
              child: const Text('Отмена'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('Открыть и скопировать пароль'),
            ),
          ],
        ),
      );
      if (agreed != true) return;
      await Clipboard.setData(ClipboardData(text: pass));
      await native.invokeMethod('openParser');
    } else {
      await native.invokeMethod('openParser');
    }
  }

  Future<void> refresh() async {
    if (refreshing || !mounted) return;
    refreshing = true;
    try {
      final raw = await native.invokeMethod('state');
      if (!mounted) return;
      if (raw is! Map || raw['ready'] is! bool) {
        throw const FormatException('Состояние недоступно');
      }
      final next = Map.of(raw);
      final recovered = !stateFresh;
      bool changed = recovered;
      if (foreground && page == 1) {
        try {
          final rawMetrics = await native.invokeMethod('metrics');
          if (!mounted) return;
          if (rawMetrics is! Map || rawMetrics.isEmpty) {
            throw const FormatException('Показатели недоступны');
          }
          final sample = Map.of(rawMetrics);
          final ts = sample['sampleMs'];
          final appended = loadHistory.add(ts is int ? ts : sampleClock.elapsedMilliseconds, sample);
          if (!metricsFresh || !mapEquals(metrics, sample) || appended) {
            metrics = sample;
            metricsFresh = true;
            changed = true;
          }
        } catch (_) {
          if (!mounted) return;
          if (metricsFresh) {
            metricsFresh = false;
            changed = true;
          }
        }
      }
      // Coarse buckets retain evidence of response age without a live clock.
      for (final k in next.keys.toList()) {
        if (k is String && k.startsWith('seen.') && next[k] is int) {
          final age = next[k] as int;
          next[k] = age > 150
              ? 151
              : age >= 120
              ? 120
              : age >= 60
              ? 60
              : 0;
        }
      }
      // Nested health snapshot otherwise compares by map identity after each channel
      // call. Reuse equal values and bucket the age to avoid needless screen rebuilds.
      if (next['health'] is Map) {
        final health = Map.of(next['health'] as Map);
        final age = health['sampleAgeSec'];
        if (age is int && age >= 0) health['sampleAgeSec'] = (age ~/ 15) * 15;
        final prior = state['health'];
        next['health'] = prior is Map && mapEquals(prior, health) ? prior : health;
      }
      stateFresh = true;
      if (recovered || !mapEquals(state, next)) {
        state = next;
        changed = true;
      }
      if (changed) {
        monitorRevision.value++;
        render();
      }
    } catch (_) {
      // Retain last values, but never label a stale snapshot as current.
      if (!mounted) return;
      if (stateFresh || metricsFresh) {
        stateFresh = false;
        metricsFresh = false;
        monitorRevision.value++;
        render();
      }
    } finally {
      refreshing = false;
    }
  }

  @override
  void dispose() {
    timer?.cancel();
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
      'Применяем профиль', 'Готовим журнал', 'Проверяем обновление',
    ];
    final action = actions.indexWhere((prefix) => text.startsWith(prefix)) + 1;
    native.invokeMethod('traceAction', {'action': action}).catchError((_) => null);
    operation = text;
    scheduleRefresh();
    cancelBatch = false;
    render();
    try {
      await task();
    } on PlatformException catch (e) {
      message(e.message ?? 'Проверьте подключение');
    } on FormatException catch (e) {
      message(e.message);
    } catch (_) {
      message('Действие не выполнено. Проверьте адрес и сеть.');
    } finally {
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
          : 'Сохранено. Включите синхронизацию в разделе «Сервер».',
    );
  }

  Future<bool> confirm(String heading, String body, String action) async =>
      await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
          title: Text(heading),
          content: Text(body),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('Отмена'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: Text(action),
            ),
          ],
        ),
      ) ??
      false;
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
            title: const Text('Плагины прежней сборки'),
            subtitle: const Text('Full Hero, Стильный интерфейс, Status Serials, Collections. Код загружается из закреплённых версий GitHub и проверяется. Требуется интернет.'),
          ),
          nodeNote('Без галочки ваш профиль не меняется. Дополнительные плагины можно добавить позже в каталоге.'),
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
      if(packStatus!=null)message(packStatus);
    });
  }

  Future<void> deploy(Json tv, String mode) async {
    await refresh();
    if (!stateFresh) {
      throw const FormatException('Нет свежих данных о сервере. Откройте вкладку «Сервер» и обновите состояние.');
    }
    if (!running) await start();
    if (cancelBatch) return;
    if (!stateFresh || !running) {
      throw const FormatException('Сервер пока недоступен. Проверьте домашнюю сеть и повторите установку.');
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
      if (result['result'] != success || result['status'] != 'current') {
        throw const FormatException('Не удалось подтвердить операцию на ТВ.');
      }
      final detail = mode == 'install' ? 'Клиент установлен'
          : mode == 'update' ? 'Клиент обновлён' : 'Привязка клиента восстановлена';
      adbChecks[tv['id']] = '$detail · сборка ${result['current']}. Запуск выполнен.';
      tv['installed'] = true;
      await save('tvs', tvs);
      await refresh();
      message('${tv['name']}: $detail. Ожидаем подтверждение профиля.');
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

  Future<void> tvToolbox(Json tv) async {
    if (!mounted) return;
    final id = tv['id'];
    String filter = '';
    Map? report;
    Map? baseline;
    Map changeHistory = {};
    bool historyUnavailable = false;
    try {
      final value = await native.invokeMethod('tvChangeHistory', {'id':id});
      if (value is Map) changeHistory = value;
    } catch (_) { historyUnavailable = true; }
    if (!mounted) return;
    String statusText = 'Готово к проверке. Включите сетевую отладку на ТВ.';
    bool busy = false;
    await showModalBottomSheet<void>(
      context: context, isScrollControlled: true, useSafeArea: true,
      builder: (sheet) => StatefulBuilder(builder: (ctx, update) {
        Future<void> perform(String method, [String? key, String? pkg]) async {
          if (busy) return;
          update(() { busy = true; statusText = method == 'tvInspect' ? 'Читаем данные ТВ…' : 'Отправляем команду…'; });
          try {
            final response = await native.invokeMethod(method, {'id': id, if (method == 'tvKey' && key != null) 'key': key, if (method == 'tvSettings' && key != null) 'setting': key, if (pkg != null) 'pkg': pkg});
            if (!ctx.mounted) return;
            update(() {
              if (response is Map) {
                if (baseline == null || ['brand','device','build'].any((key) => baseline?[key] != response[key])) baseline = response;
                report = response; statusText = 'Паспорт обновлён. Это разовый замер.';
              }
              else { statusText = response == true ? 'Команда передана телевизору' : 'ТВ не подтвердил операцию'; }
            });
          } on PlatformException catch (e) {
            if (ctx.mounted) update(() { statusText = e.message ?? 'ADB недоступен'; });
          } catch (_) {
            if (ctx.mounted) update(() { statusText = 'Не удалось связаться с ТВ'; });
          } finally {
            if (ctx.mounted) update(() { busy = false; });
          }
        }
        const pilotPackages = {
          'com.google.android.youtube.tvmusic','com.google.android.play.games',
          'com.google.android.videos','com.xiaomi.mimusic2',
        };
        Future<void> changePackage(String? pkg, {bool restore = false}) async {
          if (busy || historyUnavailable) return;
          update(() { busy = true; statusText = restore ? 'Проверяем журнал…' : 'Проверка безопасности пакета…'; });
          try {
            if (restore) {
              final name = changeHistory['package'];
              final yes = await showDialog<bool>(context: ctx, builder: (dialog) => AlertDialog(
                title: const Text('Восстановить приложение?'),
                content: Text('Вернуть $name к его точному исходному состоянию. Только на том же ТВ и той же прошивке.'),
                actions: [TextButton(onPressed: () => Navigator.pop(dialog, false), child: const Text('Отмена')),
                  FilledButton(onPressed: () => Navigator.pop(dialog, true), child: const Text('Восстановить'))]));
              if (yes != true || !ctx.mounted) { if(ctx.mounted) update(() {statusText = 'Операция отменена';}); return; }
              await native.invokeMethod('tvChangeRestore', {'id': id});
              if (ctx.mounted) update(() { statusText = 'Исходное состояние подтверждено. Обновите диагностику.'; });
            } else {
              final checked = await native.invokeMethod('tvChangePrepare', {'id': id,'pkg': pkg});
              if (!ctx.mounted) return;
              if (checked is! Map || checked['package'] != pkg || checked['permit'] is! String) {
                update(() {statusText = 'Предварительная проверка не подтверждена';}); return;
              }
              final yes = await showDialog<bool>(context: ctx, builder: (dialog) => AlertDialog(
                title: const Text('Отключить одно приложение?'),
                content: Text('$pkg\n\nРучной эксперимент: приложение перестанет работать, данные не удаляются. NODE01 сохранит исходное состояние перед командой. Пройдите проверку пульта, HOME, HDMI, звука и сети. Без ADB автоматический возврат невозможен.'),
                actions: [TextButton(onPressed: () => Navigator.pop(dialog, false), child: const Text('Отмена')),
                  FilledButton(onPressed: () => Navigator.pop(dialog, true), child: const Text('Отключить'))]));
              if (yes != true || !ctx.mounted) { if(ctx.mounted) update(() {statusText = 'Операция отменена';}); return; }
              update(() { statusText = 'Отключаем и проверяем результат…'; });
              await native.invokeMethod('tvChangeApply', {'id': id,'pkg':pkg,'permit':checked['permit']});
              if (ctx.mounted) update(() { statusText = 'Отключение подтверждено. Обновите диагностику.'; });
            }
          } on PlatformException catch(e) {
            if (ctx.mounted) update(() { statusText = e.message ?? 'Операция не подтверждена. Проверьте журнал.'; });
          } catch (_) {
            if (ctx.mounted) update(() { statusText = 'Операция не подтверждена. Проверьте журнал.'; });
          } finally {
            try {
              final value=await native.invokeMethod('tvChangeHistory', {'id':id});
              if(ctx.mounted) update(() { changeHistory = value is Map ? value : {}; historyUnavailable=false; });
            } catch (_) {
              if(ctx.mounted) update(() { historyUnavailable=true; });
            }
            if(ctx.mounted) update(() {busy=false;});
          }
        }
        String metric(String key) {
          final v = report?[key];
          return v is num && v >= 0 ? '${(v / 1024).toStringAsFixed(0)} МБ' : '—';
        }
        String delta(String key) {
          final first = baseline?[key], last = report?[key];
          if (first is! num || last is! num || first < 0 || last < 0) return '—';
          final mb = ((last-first)/1024).round();
          return '${mb > 0 ? '+' : ''}$mb МБ';
        }
        String field(String key) => report?[key]?.toString() ?? '—';
        String count(String key) {
          final v = report?[key];
          return v is num && v >= 0 ? '${v.toInt()}${report?['truncated'] == true && v >= 256 ? '+' : ''}' : '—';
        }
        Widget remote(String label, IconData icon, String key) => SizedBox(
          width: MediaQuery.sizeOf(ctx).width < 340 ? 72 : 86, child: OutlinedButton(onPressed: busy ? null : () => perform('tvKey', key),
            style: OutlinedButton.styleFrom(padding: const EdgeInsets.symmetric(vertical: 12, horizontal: 4)),
            child: Column(mainAxisSize: MainAxisSize.min, children: [Icon(icon), const SizedBox(height: 3), Text(label, textAlign: TextAlign.center, style: const TextStyle(fontSize: 10))])));
        final rawApps = report?['apps'];
        final apps = rawApps is List ? rawApps.whereType<String>().where((p) => p.toLowerCase().contains(filter.toLowerCase())).toList() : <String>[];
        final rawOptimization = report?['optimization'];
        final optimization = rawOptimization is List ? rawOptimization.whereType<Map>().toList() : <Map>[];
        final candidates = optimization.where((e) => e['action'] == 'REVIEW').toList();
        final protected = optimization.where((e) => e['action'] == 'KEEP').toList();
        final profile = field('optimizationProfile');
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
        Widget recommendation(Map entry, bool review) {
          final pkg = entry['package'];
          return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            ListTile(dense: true, contentPadding: EdgeInsets.zero,
              title: Text(pkg?.toString() ?? '—', style: const TextStyle(fontSize: 12)),
              subtitle: Text(reasons[entry['reason']] ?? 'Недостаточно данных'),
              leading: Icon(review ? Icons.info_outline : Icons.lock_outline, size: 18),
              trailing: review && pkg is String ? IconButton(
                onPressed: busy ? null : () => perform('tvSettings','APP',pkg),
                icon: const Icon(Icons.settings_outlined), tooltip: 'Открыть штатные настройки') : null),
            if (review && pkg is String && pilotPackages.contains(pkg))
              TextButton.icon(onPressed: busy || historyUnavailable || changeHistory['active'] == true
                ? null : () => changePackage(pkg), icon: const Icon(Icons.verified_user_outlined),
                label: const Text('Проверить отключение')),
          ]);
        }
        return SizedBox(
          height: MediaQuery.sizeOf(sheet).height * .88,
          child: Padding(
            padding: const EdgeInsets.fromLTRB(18, 16, 18, 20),
            child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
              Row(children: [
                Expanded(child: Text('TV Toolbox · ${tv['name']}', style: Theme.of(sheet).textTheme.titleLarge)),
                IconButton(onPressed: () => Navigator.pop(sheet), icon: const Icon(Icons.close), tooltip: 'Закрыть'),
              ]),
              Text('Адрес: ${tv['host']}:${tv['port']} · только сохранённый ТВ'),
              const SizedBox(height: 5),
              nodeNote('Проверьте адрес и доступ ADB. Диагностика не меняет лаунчер. Изменения приложений только отдельным подтверждённым действием.'),
              if (busy) const LinearProgressIndicator(),
              Expanded(child: ListView(children: [
                nodeCard([
                  nodeSection(Icons.monitor_heart_outlined, 'Паспорт телевизора'),
                  Text(statusText),
                  const SizedBox(height: 8),
                  FilledButton.icon(onPressed: busy ? null : () => perform('tvInspect'), icon: const Icon(Icons.refresh), label: const Text('Обновить диагностику')),
                  if (busy) TextButton(onPressed: () async { await native.invokeMethod('cancelAdb'); }, child: const Text('Отменить операцию')),
                  Wrap(spacing: 6, children: [
                    TextButton.icon(onPressed: busy ? null : () => perform('tvSettings','STORAGE'), icon: const Icon(Icons.storage), label: const Text('Хранилище на ТВ')),
                    TextButton.icon(onPressed: busy ? null : () => perform('tvSettings','APPS'), icon: const Icon(Icons.apps), label: const Text('Приложения на ТВ')),
                  ]),
                  if (historyUnavailable) nodeNote('Журнал изменений недоступен. Отключение заблокировано.'),
                  if (changeHistory['active'] == true) ...[
                    nodeNote('Журнал: ${changeHistory['package']} · ${changeHistory['phase'] == 'disabled' ? 'отключено' : 'результат требует проверки'}'),
                    OutlinedButton.icon(onPressed: busy || historyUnavailable ? null : () => changePackage(null, restore: true),
                      icon: const Icon(Icons.restore), label: const Text('Вернуть исходное состояние')),
                  ],
                  if (changeHistory['phase'] == 'restored') nodeNote('Последнее изменение восстановлено: ${changeHistory['package']}'),
                  if (report != null) ...[
                    nodeNote('${field('brand')} · ${field('model')} · Android ${field('android')} (SDK ${field('sdk')})'),
                    nodeNote('ABI: ${field('abi')} · ${field('size')} · ${field('density')}'),
                    nodeNote('RAM доступно: ${metric('ramAvailableKb')} из ${metric('ramTotalKb')}'),
                    nodeNote('Хранилище /data свободно: ${metric('diskAvailableKb')} из ${metric('diskTotalKb')}'),
                    nodeNote('Сторонних приложений: ${count('userCount')} · системных: ${count('systemCount')}'),
                    if (report?['truncated'] == true) nodeNote('Список ограничен 256 записями в категории.'),
                    nodeNote('Разбор: ${field('backend') == 'rust' ? 'Rust' : 'Java (резерв)'} · размеры отдельных приложений не измерены.'),
                    ExpansionTile(
                      leading: const Icon(Icons.speed_outlined),
                      title: Text('Оптимизация ТВ · ${candidates.length} кандидатов'),
                      subtitle: Text(profileNames[profile] ?? 'Нет подтверждённых данных'),
                      children: [
                        nodeNote('Плата: ${field('device')} · сборка: ${field('build')}. Совпадение семейства, не гарантия совместимости конкретной прошивки.'),
                        if (baseline != null) ...[
                          nodeNote('От первого замера: доступная RAM ${delta('ramAvailableKb')} · свободно на диске ${delta('diskAvailableKb')}. Это изменение показателей, не доказательство эффекта.'),
                          TextButton(onPressed: busy ? null : () => update(() { baseline = report; }), child: const Text('Начать новый замер до/после')),
                        ],
                        nodeNote('Кандидаты не гарантируют прирост RAM. Ручной пилот только для нескольких необязательных приложений после проверки. Не удаляем данные и не меняем HOME.'),
                        if (candidates.isNotEmpty) ...[
                          const Text('Проверить вручную · открываются штатные настройки'),
                          for (final entry in candidates) recommendation(entry, true),
                        ] else const Text('Нет кандидатов по текущей проверке.'),
                        if (protected.isNotEmpty) ...[
                          const Text('Оставить включёнными'),
                          for (final entry in protected) recommendation(entry, false),
                        ],
                      ],
                    ),
                    ExpansionTile(title: const Text('Сторонние приложения'), children: [
                      TextField(decoration: const InputDecoration(prefixIcon: Icon(Icons.search), labelText: 'Поиск по пакету'), onChanged: (value) => update(() { filter = value; })),
                      if (apps.isEmpty) const ListTile(title: Text('Нет доступных записей')),
                      for (final app in apps.take(40)) ListTile(dense: true, contentPadding: EdgeInsets.zero, title: Text(app, style: const TextStyle(fontSize: 12)), trailing: IconButton(onPressed: busy ? null : () => perform('tvSettings','APP',app), icon: const Icon(Icons.settings_outlined), tooltip: 'Открыть настройки приложения на ТВ')),
                      if (apps.length > 40) const Text('Первые 40 совпадений. Уточните поиск.'),
                    ]),
                  ]
                ]),
                const SizedBox(height: 12),
                nodeCard([
                  nodeSection(Icons.settings_remote, 'Пульт'),
                  nodeNote('Разовые кнопки через ADB. Не требуется менять домашний экран ТВ.'),
                  const SizedBox(height: 8),
                  Center(child: remote('Вверх', Icons.keyboard_arrow_up, 'UP')),
                  Row(mainAxisAlignment: MainAxisAlignment.center, children: [remote('Влево', Icons.keyboard_arrow_left, 'LEFT'), const SizedBox(width: 6), remote('OK', Icons.circle_outlined, 'OK'), const SizedBox(width: 6), remote('Вправо', Icons.keyboard_arrow_right, 'RIGHT')]),
                  Center(child: remote('Вниз', Icons.keyboard_arrow_down, 'DOWN')),
                  Wrap(alignment: WrapAlignment.center, spacing: 6, runSpacing: 6, children: [
                    remote('Назад', Icons.arrow_back, 'BACK'), remote('Домой', Icons.home_outlined, 'HOME'),
                    remote('Громче', Icons.volume_up, 'VOLUME_UP'), remote('Тише', Icons.volume_down, 'VOLUME_DOWN'),
                    remote('Без звука', Icons.volume_off, 'MUTE'), remote('Пауза', Icons.play_arrow, 'PLAY_PAUSE'),
                  ]),
                ]),
              ])),
            ]),
          ),
        );
      }),
    );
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
    } else {
      adbChecks.remove(id);
      tvClientChecks.remove(id);
      edit.addAll(tv);
    }
    await save('tvs', tvs);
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
                'Укажите адрес доверенного расширения .js. Скрипт будет работать внутри Lampa на всех привязанных ТВ и получит доступ к данным веб-клиента.',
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
      data.add(p);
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

  Future<void> editTvExtensions(Json tv) async {
    final id = tv['id'] as String;
    final draft = tvOverrides(config, id);
    final result = await showDialog<Json>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, update) => AlertDialog(
          title: Text('Расширения · ${tv['name']}'),
          content: SizedBox(
            width: double.maxFinite,
            child: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  nodeNote('Общие настройки действуют по умолчанию. Здесь можно сделать исключение только для этого ТВ.'),
                  if (plugins.isEmpty) nodeNote('Сначала добавьте расширения в общий каталог.'),
                  for (final p in plugins) ...[
                    const Divider(),
                    Text(p['name']?.toString() ?? p['url'].toString()),
                    DropdownButton<String>(
                      isExpanded: true,
                      value: draft[p['url']] == true ? 'on' : draft[p['url']] == false ? 'off' : 'inherit',
                      items: [
                        DropdownMenuItem(value: 'inherit', child: Text('Общий профиль: ${p['enabled'] != false ? "вкл." : "выкл."}', overflow: TextOverflow.ellipsis)),
                        const DropdownMenuItem(value: 'on', child: Text('Всегда включено', overflow: TextOverflow.ellipsis)),
                        const DropdownMenuItem(value: 'off', child: Text('Всегда выключено', overflow: TextOverflow.ellipsis)),
                      ],
                      onChanged: (value) => update(() {
                        if (value == 'inherit') { draft.remove(p['url']); }
                        else { draft[p['url']] = value == 'on'; }
                      }),
                    ),
                  ],
                ],
              ),
            ),
          ),
          actions: [
            TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Отмена')),
            FilledButton(onPressed: () => Navigator.pop(ctx, draft), child: const Text('Сохранить')),
          ],
        ),
      ),
    );
    if (result == null || !mounted) return;
    final all = cleanTvOverrides(config['tvOverrides'], plugins);
    if (mapEquals(tvOverrides(config, id), result)) return;
    if (result.isEmpty) { all.remove(id); } else { all[id] = result; }
    await publish({'tvOverrides': all});
  }

  List<Widget> televisions() => [
    nodeCard([
      nodeSection(
        Icons.connected_tv_rounded,
        tvs.isEmpty ? 'Первое подключение' : 'Домашняя сеть',
      ),
      nodeNote(
        tvs.isEmpty
            ? 'Подключите телефон и Android TV к одной сети. NODE01 установит Lampa и передаст профиль с этого телефона.'
            : !stateFresh
                ? 'Сохранено ТВ: ${tvs.length} · свежих данных нет'
                : 'Недавно ответили: $recentTvs из ${tvs.length} ТВ · Расширений: ${plugins.length}',
      ),
      if (tvs.isEmpty)
        button(
          'Найти телевизор',
          Icons.radar,
          () => run('Ищем ТВ в домашней сети…', discover),
        )
      else
        nodeNote('Проверяйте и обновляйте клиент на карточке нужного ТВ. '
            'NODE01 не переустанавливает актуальную сборку.'),
      if (tvs.isEmpty)
        TextButton(
          onPressed: operation.isEmpty ? addTv : null,
          child: const Text('Добавить по IP'),
        ),
      if (stateFresh && running) ...[
        const Divider(),
        Text(mediaSetupSummary(state, config), style: const TextStyle(color: dim)),
        TextButton.icon(
          onPressed: operation.isEmpty ? () => selectPage(1) : null,
          icon: const Icon(Icons.play_circle_outline),
          label: const Text('Настроить просмотр'),
        ),
      ],
      const Divider(),
      InkWell(
        onTap: () => selectPage(1),
        child: Padding(
          padding: const EdgeInsets.symmetric(vertical: 9),
          child: Row(children: [
            Icon(Icons.dns_outlined, color: stateFresh && running ? successColor : dim, size: 20),
            const SizedBox(width: 10),
            Expanded(child: Text(headline)),
            const Icon(Icons.chevron_right, color: dim),
          ]),
        ),
      ),
    ], focus: true),
    if (tvs.isNotEmpty) ...[
      nodeLabel('Мои телевизоры'),
      for (final tv in tvs)
        nodeCard([
          nodeSection(
            Icons.tv,
            tv['name'],
            PopupMenuButton<String>(
              enabled: operation.isEmpty,
              onSelected: (v) async {
                if (v == 'edit') {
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
                if (await confirm(
                  'Отвязать ТВ?',
                  'Клиент останется на ТВ, но доступ к серверу будет отозван. Для восстановления потребуется повторная привязка.',
                  'Отвязать',
                )) {
                  await run('Сохраняем…', () async {
                    final all = cleanTvOverrides(config['tvOverrides'], plugins);
                    if (all.remove(tv['id']) != null) {
                      await publish({'tvOverrides': all});
                    }
                    await native.invokeMethod('forget', {'id': tv['id']});
                    adbChecks.remove(tv['id']);
                    tvClientChecks.remove(tv['id']);
                    tvs.remove(tv);
                    await save('tvs', tvs);
                    render();
                  });
                }
              },
              itemBuilder: (_) => const [
                PopupMenuItem(value: 'edit', child: Text('Изменить')),
                PopupMenuItem(value: 'remove', child: Text('Отвязать')),
              ],
            ),
          ),
          nodeNote(tvClientSummary(tv)),
          nodeNote(stateFresh
              ? tvConnection(state, tv['id'])
              : 'Связь: нет свежих данных'),
          nodeNote(!stateFresh
              ? 'Профиль: нет свежего подтверждения'
              : state['linked.${tv['id']}'] == true
                  ? syncStatus(state['ack.${tv['id']}'], config['rev'])
                  : 'Требуется установка или повторная привязка'),
          if (stateFresh && state['peer.${tv['id']}'] is String &&
              state['peer.${tv['id']}'] != tv['host'] &&
              (state['seen.${tv['id']}'] as int? ?? 999) <= 150)
            nodeNote("Адрес последнего ответа: ${state['peer.${tv['id']}']}"),
          if (stateFresh && state['lan.mbps.${tv['id']}'] is num)
            nodeNote('Последний LAN-тест телефон → ТВ: ${(state['lan.mbps.${tv['id']}'] as num).toStringAsFixed(1)} Мбит/с · подключение ${state['lan.setupMs.${tv['id']}']} мс')
          else
            nodeNote('Локальный LAN-тест: «NODE01 · Скорость сети (локальная)» на ТВ'),
          if (adbChecks[tv['id']] != null)
            nodeNote('Последняя операция: ${adbChecks[tv['id']]}'),
          nodeNote(managedExtensionSummary(config, tv['id'],
              stateFresh ? state['ack.${tv['id']}'] as String? : null)),
          TextButton.icon(
            onPressed: operation.isEmpty
                ? () => run('Применяем профиль…', () => editTvExtensions(tv))
                : null,
            icon: const Icon(Icons.tune),
            label: const Text('Расширения для этого ТВ'),
          ),
          TextButton.icon(
            onPressed: operation.isEmpty && stateFresh && state['linked.${tv['id']}'] == true
                ? () => tvToolbox(tv) : null,
            icon: const Icon(Icons.settings_remote),
            label: const Text('TV Toolbox · диагностика и пульт'),
          ),
          TextButton.icon(
            onPressed: operation.isEmpty
                ? () => run('Проверяем порт ТВ…', () async {
                    final error = await native.invokeMethod<String>(
                      'checkTv',
                      tv,
                    );
                    adbChecks[tv['id']] = error == ''
                        ? 'Порт ADB доступен · авторизация не проверялась'
                        : error ?? 'Не удалось проверить порт ТВ';
                  })
                : null,
            icon: const Icon(Icons.network_check),
            label: const Text('Проверить связь ADB'),
          ),
          if (tvClientChecks[tv['id']] == null)
            button('Проверить состояние клиента', Icons.search,
                () => run('Проверяем порт…', () => checkTvClient(tv)))
          else ...[
            TextButton.icon(
              onPressed: operation.isEmpty
                  ? () => run('Проверяем порт…', () => checkTvClient(tv)) : null,
              icon: const Icon(Icons.refresh),
              label: const Text('Проверить версию ещё раз'),
            ),
            if (tvClientChecks[tv['id']]?['status'] == 'absent')
              button('Установить Lampa', Icons.install_desktop,
                  () => installWithChoice(tv, 'install')),
            if (tvClientChecks[tv['id']]?['status'] == 'outdated')
              button('Обновить Lampa', Icons.install_desktop,
                  () => installWithChoice(tv, 'update')),
            if (tvClientChecks[tv['id']]?['status'] == 'current')
              TextButton.icon(
                onPressed: operation.isEmpty ? () => installWithChoice(tv, 'profile') : null,
                icon: const Icon(Icons.auto_awesome_outlined),
                label: const Text('Настроить стартовый набор'),
              ),
            if (tvClientChecks[tv['id']]?['status'] == 'current' &&
                (!stateFresh || state['linked.${tv['id']}'] != true ||
                  (state['seen.${tv['id']}'] as int? ?? 999) > 150))
              TextButton.icon(
                onPressed: operation.isEmpty ? () async {
                  if (await confirm('Повторно привязать ${tv['name']}?',
                      'Для проверки подписи и восстановления подключения текущий APK будет установлен поверх себя без удаления данных. Lampa откроется заново.', 'Привязать')) {
                    await run('Подготовка…', () => deploy(tv, 'link'));
                  }
                } : null,
                icon: const Icon(Icons.link),
                label: const Text('Восстановить привязку'),
              ),
          ],
        ]),
      TextButton.icon(
        onPressed: () => run('Ищем ТВ…', discover),
        icon: const Icon(Icons.add),
        label: const Text('Добавить телевизор'),
      ),
    ],
    if (tvs.isNotEmpty)
      TextButton.icon(
        onPressed: () => selectPage(1),
        icon: const Icon(Icons.dns_outlined),
        label: const Text('Состояние сервисов'),
      ),
    if (tvs.isEmpty)
      nodeNote(
        'Для установки включите сетевую отладку на ТВ. После привязки для синхронизации достаточно домашней сети и работающего сервера.',
      ),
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
      gradient: const LinearGradient(
        colors: [cardHighlight, chartBackground],
        begin: Alignment.topLeft,
        end: Alignment.bottomRight,
      ),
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
          style: const TextStyle(fontSize: 22, fontWeight: FontWeight.w700),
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
    final raw = metrics['moduleMetrics'];
    final row = raw is Map ? raw[key] : null;
    final rss = row is Map && row['rssMb'] is num ? row['rssMb'] as num : null;
    final cpu = row is Map && row['cpu'] is num ? row['cpu'] as num : null;
    final count = row is Map && row['count'] is num ? row['count'] as num : null;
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
    try {
      await setOledAwake(false);
      if (!mounted || !foreground) return;
      await Navigator.of(context).push<void>(MaterialPageRoute(
        fullscreenDialog: true,
        builder: (_) => ValueListenableBuilder<int>(
          valueListenable: monitorRevision,
          builder: (ctx, _, child) => NodeOledMonitor(
            metrics: metrics,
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
      await setOledAwake(false);
    }
  }

  Widget healthGuardPanel() {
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
      SwitchListTile(
        contentPadding: EdgeInsets.zero,
        title: const Text('Защита от новых запусков'),
        subtitle: const Text('При критических показателях отложить запуск модулей. Предупреждения работают и без защиты.'),
        value: enabled,
        onChanged: stateFresh && operation.isEmpty ? (v) => run('Сохраняем режим Health Guard…', () async {
          await native.invokeMethod('healthGuard', {'enabled': v});
          await refresh();
        }) : null,
      ),
    ]);
  }

  Widget resourcePanel() {
    num? n(String key) => metrics[key] is num ? metrics[key] as num : null;
    final ramFree = n('ramFreeMb'),
        ramTotal = n('ramTotalMb'),
        diskFree = n('diskFreeMb'),
        diskTotal = n('diskTotalMb');
    final cpu = n('appCpu'),
        appRss = n('appRssMb'),
        processCount = n('appProcessCount'),
        rx = n('rxMbps'),
        tx = n('txMbps'),
        battery = n('batteryPercent'),
        temp = n('batteryTemp');
    String number(num? v) => v == null ? '—' : v.toStringAsFixed(1);
    String gb(num? v) => v == null ? '—' : (v / 1024).toStringAsFixed(1);
    final ramUsed = ramTotal != null && ramFree != null && ramTotal > 0
        ? (ramTotal - ramFree) / ramTotal
        : null;
    final diskUsed = diskTotal != null && diskFree != null && diskTotal > 0
        ? (diskTotal - diskFree) / diskTotal
        : null;
    return nodeCard([
      nodeSection(Icons.monitor_heart_outlined, 'Нагрузка устройства'),
      if (!metricsFresh) nodeNote(metrics.isEmpty
          ? 'Показатели ещё не получены.'
          : 'Последний замер · обновление недоступно.'),
      nodeNote(
        'CPU показывает процессы NODE01, сеть — весь телефон. Фоновые замеры реже и сохраняются в диагностике.',
      ),
      LayoutBuilder(
        builder: (context, layout) {
          final largeText = MediaQuery.textScalerOf(context).scale(14) >= 19;
          final width = largeText || layout.maxWidth < 250
              ? layout.maxWidth : (layout.maxWidth - 10) / 2;
          return Wrap(
            spacing: 10,
            runSpacing: 10,
            children: [
              SizedBox(
                width: width,
                child: resourceTile(
                  'CPU',
                  cpu == null ? '—' : '${number(cpu)}%',
                  'Процессы приложения',
                  Icons.memory,
                  fraction: cpu == null ? null : cpu / 100,
                ),
              ),
              SizedBox(
                width: width,
                child: resourceTile(
                  'RAM телефона',
                  '${gb(ramFree)} ГБ',
                  'Свободно из ${gb(ramTotal)}',
                  Icons.storage,
                  fraction: ramUsed,
                ),
              ),
              SizedBox(
                width: width,
                child: resourceTile(
                  'Диск',
                  '${gb(diskFree)} ГБ',
                  'Свободно из ${gb(diskTotal)}',
                  Icons.sd_storage_outlined,
                  fraction: diskUsed,
                ),
              ),
              SizedBox(
                width: width,
                child: resourceTile(
                  'Сеть',
                  '${number(rx)} Мбит/с',
                  'Приём · передача ${number(tx)}',
                  Icons.wifi_tethering,
                ),
              ),
            ],
          );
        },
      ),
      const SizedBox(height: 12),
      nodeSection(Icons.show_chart, 'Динамика нагрузки'),
      nodeNote('До 6 минут открытого экрана · только фактические замеры. Пропуски не соединяются.'),
      ...loadCharts(),
      const SizedBox(height: 10),
      resourceTile(
        'RAM процессов NODE01',
        appRss == null ? '—' : '${appRss.toInt()} МБ',
        processCount == null || processCount <= 0
            ? 'Нет доступных счётчиков'
            : 'Видимых процессов: ${processCount.toInt()} · сумма RSS',
        Icons.memory,
      ),
      nodeNote('RSS — память видимых процессов этого приложения. Общие страницы могут учитываться несколько раз. Это не уникальное потребление RAM.'),
      const Divider(),
      nodeSection(Icons.dns_outlined, 'Нагрузка модулей'),
      moduleLoad('TorrServer', 'torr'),
      moduleLoad('Prowlarr', 'parser'),
      moduleLoad('Lampac', 'online'),
      nodeNote('Учтены только подтверждённые группы процессов. CPU — доля всех ядер, RAM — сумма RSS. «—» означает отсутствие данных или изменение состава процессов между замерами. Часть процессов может не входить в группу.'),
      if (metrics['lowMemory'] == true)
        const Text('Android сообщает о нехватке памяти', style: TextStyle(color: Colors.amber)),
      const SizedBox(height: 8),
      nodeNote(
        'Батарея: ${battery == null ? '—' : '${battery.toInt()}%'} · ${number(temp)} °C${metrics['charging'] == true ? ' · заряжается' : ''}',
      ),
      if (temp != null && temp >= 45)
        const Text(
          'Повышенная температура батареи',
          style: TextStyle(color: Colors.amber),
        ),
      if ((metrics['thermal'] as int? ?? 0) >= 3)
        const Text(
          'Android сообщает о повышенной тепловой нагрузке',
          style: TextStyle(color: Colors.amber),
        ),
      TextButton.icon(
        onPressed: operation.isEmpty ? refresh : null,
        icon: const Icon(Icons.refresh),
        label: const Text('Обновить показатели'),
      ),
    ]);
  }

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

  static const serverSections = ['Обзор', 'Источники', 'Нагрузка', 'Диагностика', 'Настройки'];

  void goServerArea(int index) {
    if (serverArea == index) return;
    setState(() => serverArea = index);
  }

  Widget serverNavigation() => Padding(
    padding: const EdgeInsets.fromLTRB(18, 0, 18, 4),
    child: Wrap(
      spacing: 6, runSpacing: 2,
      children: [for (var i = 0; i < serverSections.length; i++)
        ChoiceChip(label: Text(serverSections[i], style: const TextStyle(fontSize: 12)),
          selected: serverArea == i, onSelected: (_) => goServerArea(i))],
    ),
  );

  List<Widget> server() {
    switch (serverArea) {
      case 1: return serverSources();
      case 2: return serverResources();
      case 3: return serverDiagnostics();
      case 4: return serverSettings();
      default: return serverOverview();
    }
  }

  List<Widget> serverOverview() => [
    nodeCard([
      nodeSection(Icons.hub_outlined, headline),
      nodeNote(!stateFresh
          ? 'Последнее состояние может быть устаревшим. Обновите данные.'
          : running
              ? 'Локальная сеть · ${state['ip'] ?? '—'}'
              : state['status'] ?? 'Служба остановлена'),
      if (running && stateFresh)
        nodeNote('Ответили ТВ: $recentTvs из ${tvs.length} · профиль № ${config['rev']}'),
      if (running && metricsFresh)
        Padding(
          padding: const EdgeInsets.only(top: 8),
          child: Wrap(spacing: 8, runSpacing: 8, children: [
            metricPill(Icons.speed, 'CPU ${metricNumber(metrics, 'appCpu', digits: 1)}%'),
            metricPill(Icons.memory, 'RSS ${metricNumber(metrics, 'appRssMb')} МБ'),
            if (metrics['batteryTemp'] is num)
              metricPill(Icons.thermostat, '${metricNumber(metrics, 'batteryTemp', digits: 1)}°C'),
          ]),
        ),
      if (!stateFresh)
        button('Обновить состояние', Icons.refresh, refresh)
      else if (!serverActive || !running || state['torrReady'] != true)
        button(
          !serverActive
              ? parserChanged ? 'Запустить и применить настройки' : 'Запустить сервер'
              : 'Повторить запуск сервера',
          Icons.play_arrow_rounded,
          () => run('Запускаем сервер…', applyServerSettings),
        ),
      if (stateFresh && serverActive)
        TextButton.icon(
          onPressed: operation.isEmpty ? () => run('Останавливаем сервисы…', stopServer) : null,
          icon: const Icon(Icons.stop_circle_outlined),
          label: const Text('Остановить сервер'),
        ),
      if (stateFresh)
        button(
          'Проверить всё',
          Icons.fact_check_outlined,
          () => run('Проверяем систему…', runDoctor),
        ),
      if (running && stateFresh) ...[
        const Divider(),
        nodeNote(mediaSetupSummary(state, config)),
        if (state['onlineProbeBusy'] != true && state['onlineReady'] != true)
          button(state['wantedOnline'] == true ? 'Повторить запуск онлайн' : 'Включить онлайн (Lampac)',
            Icons.movie_filter_outlined, () => run('Запускаем онлайн…', startOnline)),
        if (config['managedParser'] != true && !parserChanged)
          button('Включить поиск', Icons.search, () => run('Запускаем сервер…', () async {
            setState(() => managedParser = true);
            await applyServerSettings();
          })),
        if (state['parserReady'] == true && config['managedParser'] == true &&
            (state['indexersEnabled'] as int? ?? -1) <= 0) ...[
          if ((state['starterStatus'] as String? ?? '').isNotEmpty) nodeNote(state['starterStatus']),
          button('Выбрать источники поиска', Icons.list_alt, () => run('Загружаем каталог…', chooseSource)),
          if ((state['indexersEnabled'] as int? ?? -1) == 0)
            TextButton.icon(
              onPressed: operation.isEmpty && state['starterStatus'] != 'Подключаем основные источники…' ? () => run('Подключаем основные источники…', starterSource) : null,
              icon: const Icon(Icons.refresh), label: const Text('Подключить основные источники')),
        ],
      ],
    ], focus: true),

    if (stateFresh) nodeCard([
      nodeSection(Icons.movie_filter_outlined, 'Кинотеатр'),
      for (final row in serviceRows(state, config)) serviceStatus(row),
      button('Управление источниками', Icons.tune, () => goServerArea(1)),
    ]),
    nodeCard([
      nodeSection(Icons.dashboard_outlined, 'Управление'),
      for (final item in const [
        (2, Icons.speed_outlined, 'Нагрузка и OLED', 'Ресурсы телефона и Health Guard'),
        (3, Icons.fact_check_outlined, 'Проверки и журнал', 'NODE Pulse, сеть и сессия теста'),
        (4, Icons.settings_outlined, 'Настройки станции', 'Веб-панель, обновление, резервные копии'),
      ]) ListTile(
        contentPadding: EdgeInsets.zero, leading: Icon(item.$2, color: accent),
        title: Text(item.$3), subtitle: Text(item.$4),
        trailing: const Icon(Icons.chevron_right), onTap: () => goServerArea(item.$1),
      ),
    ]),
  ];

  List<Widget> serverSources() => [
    if (!stateFresh) nodeNote('Нет свежего состояния сервера.'),
    if (stateFresh) ...[
      nodeCard([
        nodeSection(Icons.movie_filter_outlined, 'Подготовка кинотеатра'),
        nodeNote('Сервер доступен — это только связь. Для просмотра выберите онлайн или настройте поиск. Воспроизведение проверяется отдельно.'),
        serviceStatus(serviceRows(state, config)[2]),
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
        const Divider(),
        serviceStatus(serviceRows(state, config)[1]),
        const Divider(),
        serviceStatus(serviceRows(state, config)[0]),
        if (state['onlineReady'] == true || (state['parserReady'] == true &&
            (state['indexersEnabled'] as int? ?? 0) > 0))
          nodeNote('После изменений вернитесь в Lampa на ТВ для применения. Состояние API не равно успешному просмотру.'),
        TextButton.icon(
          onPressed: operation.isEmpty ? () => selectPage(2) : null,
          icon: const Icon(Icons.extension_outlined),
          label: const Text('Настроить расширения')),
      ], focus: true),
      nodeCard([
        nodeSection(Icons.search, 'Дополнительно · поиск'),
        SwitchListTile(
          contentPadding: EdgeInsets.zero,
          value: managedParser,
          onChanged: operation.isEmpty ? (v) => setState(() => managedParser = v) : null,
          title: const Text('Prowlarr'),
          subtitle: Text(parserChanged
              ? 'Изменение ещё не применено'
              : managedParser ? 'Включён в профиле' : 'Выключен в профиле'),
        ),
        if (managedParser)
          nodeNote('При первой установке нужны интернет и 768 МБ свободного места. NODE01 один раз проверит основные источники (RuTor, NoNaMe Club, BigFANGroup); сохранённые настройки не меняются.'),
        if (parserChanged || (serverActive && config['managedParser'] == true && state['parserReady'] != true && state['parserBusy'] != true))
          button(
            parserChanged
                ? serverActive ? 'Применить настройки поиска' : 'Сохранить и запустить'
                : 'Повторить запуск поиска',
            Icons.settings_outlined,
            () => run('Запускаем сервер…', applyServerSettings),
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
            'Добавить источники',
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
            onPressed:
                operation.isEmpty &&
                    (state['indexersEnabled'] as int? ?? -1) > 0
                ? () => run('Проверяем поиск…', () async {
                    final query = TextEditingController(text: 'Big Buck Bunny');
                    final value = await showDialog<String>(
                      context: context,
                      builder: (ctx) => AlertDialog(
                        title: const Text('Проверка поиска'),
                        content: TextField(
                          controller: query,
                          decoration: const InputDecoration(
                            labelText: 'Свободно распространяемый материал',
                          ),
                        ),
                        actions: [
                          TextButton(
                            onPressed: () => Navigator.pop(ctx),
                            child: const Text('Отмена'),
                          ),
                          FilledButton(
                            onPressed: () =>
                                Navigator.pop(ctx, query.text.trim()),
                            child: const Text('Проверить'),
                          ),
                        ],
                      ),
                    );
                    query.dispose();
                    if (value == null || value.isEmpty) return;
                    final result = await native.invokeMethod<String>(
                      'testSearch',
                      {'query': value},
                    );
                    await refresh();
                    if (result != null) message(result);
                  })
                : null,
            icon: const Icon(Icons.search),
            label: const Text('Проверить поиск'),
          ),
          TextButton.icon(
            onPressed: operation.isEmpty
                ? () => run('Открываем источники…', openSources)
                : null,
            icon: const Icon(Icons.settings_outlined),
            label: const Text('Полные настройки Prowlarr'),
          ),
        ],
      ]),
    ],
  ];

  List<Widget> serverResources() => [
    nodeCard([
      nodeSection(Icons.monitor_outlined, 'Монитор'),
      nodeNote('Компактная чёрная заставка с основными показателями.'),
      button('OLED-монитор', Icons.monitor_outlined, openOledMonitor),
    ]),
    healthGuardPanel(),
    resourcePanel(),
  ];

  List<Widget> serverDiagnostics() => [
    nodeCard([
      nodeSection(Icons.fact_check_outlined, 'Проверки и отчёты'),
      if (stateFresh)
        button('Проверить всё', Icons.fact_check_outlined, () => run('Проверяем систему…', runDoctor)),
      TextButton.icon(
        onPressed: operation.isEmpty ? () => run('Готовим журнал…', () async {
          await native.invokeMethod('exportLogs');
        }) : null,
        icon: const Icon(Icons.download_outlined),
        label: const Text('Выгрузить журнал телефона и ТВ'),
      ),
      nodeNote('Проверка служб не запускает видео. Тест декодера и скорости доступны в меню NODE01 на ТВ.'),
    ]),
    if (stateFresh) ...[
      nodeCard([
        nodeSection(Icons.science_outlined, 'Сессия испытаний'),
        nodeNote((state['testStartedAt'] as num? ?? 0) > 0
            ? 'Начало отмечено в журнале. После проверки нажмите «Завершить тест» и выгрузите журнал.'
            : 'Отметьте начало и завершение проверки, чтобы отделить события теста в журнале. Дополнительных фоновых задач нет.'),
        button((state['testStartedAt'] as num? ?? 0) > 0
            ? 'Завершить тест' : 'Начать тест',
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
    nodeCard([
      nodeSection(Icons.network_check, 'Локальная сеть'),
      if (!stateFresh) nodeNote('Последние полученные данные.'),
      if (state['wifiFrequency'] is int) ...[
        nodeNote("Wi-Fi: ${state['wifiFrequency']} МГц · сигнал ${state['wifiRssi']} дБм"),
        if (state['wifiLink'] is int && state['wifiLink'] > 0)
          nodeNote("Скорость Wi-Fi соединения: ${state['wifiLink']} Мбит/с (не фактическая скорость передачи)"),
      ] else nodeNote('Параметры Wi-Fi недоступны.'),
      if (state['freeMb'] != null) nodeNote('Свободное место · ${state['freeMb']} МБ'),
      nodeNote('TorrServer встроен · порт 18090. Если старый сервер мешает работе NODE01, остановите его вручную.'),
    ]),
  ];

  List<Widget> serverSettings() => [
    if (stateFresh) panelCard(),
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
      nodeNote('OLED-монитор открывается из панели нагрузки. Он не подменяет системный Always-on Display.'),
    ]),
    nodeCard([
      nodeSection(Icons.system_update_alt, 'Обновление NODE01'),
      nodeNote('Версия: ${state['version'] ?? '—'}. Проверяем GitHub только по запросу. После обновления телефона обновите клиент ТВ через NODE01.'),
      if (downloadingUpdate && (state['updateTotal'] as num? ?? 0) > 0)
        nodeNote('Скачано ${((state['updateBytes'] as num? ?? 0) / 1048576).floor()} из ${((state['updateTotal'] as num) / 1048576).ceil()} МБ'),
      button(
        'Проверить обновление',
        Icons.system_update_alt,
        () => run('Проверяем обновление…', updateApp),
      ),
    ]),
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
      nodeNote('Журнал выгружается в разделе «Диагностика». Последние события ТВ синхронизируются по домашней сети; после теста подождите около минуты перед выгрузкой.'),
    ]),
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
    nodeNote(
      'Изменения профиля применяются при следующем открытии Lampa. Пользовательские настройки ТВ сохраняются.',
    ),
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
    final enabled = plugins.where((p) => p['enabled'] != false).length;
    return [
      nodeCard([
        nodeSection(Icons.extension_outlined, 'Расширения дома'),
        nodeNote(
          'Общий набор для всех ТВ. Исключения настраиваются в карточке телевизора. Локальные копии позволяют вернуть предыдущий код без интернета.',
        ),
        if (plugins.isEmpty)
          nodeNote('Управляемый профиль пуст. Расширения выбираются здесь; дополнительные встроенные модули поиска и онлайн включаются на вкладке «Сервер».'),
        if (plugins.isEmpty)
          button('Добавить базовое оформление', Icons.auto_awesome_outlined,
            () => run('Применяем профиль…', () async {
              if (!await confirm('Добавить оформление?', 'Крупные подписи и приглушённый фон. Это два локальных расширения; поиск и онлайн настраиваются отдельно.', 'Добавить')) return;
              if (plugins.isEmpty) await publish({'plugins': catalog.take(2).map(builtin).toList()});
            })),
        if (plugins.isEmpty)
          TextButton.icon(onPressed: operation.isEmpty ? () => selectPage(1) : null,
            icon: const Icon(Icons.movie_filter_outlined), label: const Text('Настроить поиск и онлайн')),
        nodeNote('Управляемые расширения загружаются NODE01 и не обязаны отображаться в штатном магазине Lampa. На ТВ: меню «NODE01 · Настройка».'),
        button(
          'Добавить по ссылке',
          Icons.add_link,
          () => run('Загружаем расширение…', addUrl),
        ),
        TextButton.icon(
          onPressed: operation.isEmpty
              ? () => run('Экспорт…', exportPortable)
              : null,
          icon: const Icon(Icons.ios_share),
          label: const Text('Поделиться профилем'),
        ),
        TextButton.icon(
          onPressed: operation.isEmpty
              ? () => run('Импорт…', importPortable)
              : null,
          icon: const Icon(Icons.download_outlined),
          label: const Text('Импортировать профиль'),
        ),
      ], focus: true),
      if (plugins.isNotEmpty) ...[
        nodeLabel('Добавлены · ${plugins.length} · вкл. $enabled'),
        for (final p in plugins)
          nodeCard([
            nodeSection(
              Icons.check_circle_outline,
              p['name'],
              IconButton(
                icon: const Icon(Icons.remove_circle_outline),
                tooltip: 'Убрать',
                onPressed: () => run('Сохраняем…', () async {
                  if (await confirm('Убрать расширение?', p['name'], 'Убрать')) {
                    await publish({'plugins': List.of(plugins)..remove(p)});
                  }
                }),
              ),
            ),
            SwitchListTile(
              title: const Text('Включено по умолчанию'),
              contentPadding: EdgeInsets.zero,
              value: p['enabled'] != false,
              onChanged: operation.isEmpty
                  ? (v) => run('Применяем профиль…', () => togglePlugin(p, v))
                  : null,
            ),
            nodeNote(p['url'].startsWith('built:')
                ? 'Встроенное расширение · NODE01'
                : 'Из вашей ссылки · код хранится на телефоне'),
            if (!p['url'].startsWith('built:')) ...[
              nodeNote(p['url']),
              TextButton(
                onPressed: () => run(
                  'Проверяем обновления…',
                  () => addUrl(p['url'], plugins.indexOf(p)),
                ),
                child: const Text('Проверить обновление'),
              ),
            ],
            TextButton.icon(
              key: ValueKey('restore:${p['url']}'),
              onPressed: operation.isEmpty ? () => run('Восстанавливаем…', () => restorePlugin(p)) : null,
              icon: const Icon(Icons.history),
              label: const Text('Предыдущая версия'),
            ),
          ]),
      ],
      nodeLabel('Встроенный каталог'),
      if (available.isEmpty)
        nodeNote('Все встроенные расширения уже добавлены. Управляйте ими выше.'),
      for (final addon in available)
        nodeCard([
          nodeSection(
            Icons.style_outlined,
            addon['name']!,
            Switch(
              key: ValueKey('catalog:${addon['name']}'),
              value: false,
              onChanged: operation.isEmpty ? (v) => run('Сохраняем…', () async {
                if (v && !plugins.any((p) => p['url'] == builtin(addon)['url'])) {
                  await publish({'plugins': [...plugins, builtin(addon)]});
                }
              }) : null,
            ),
          ),
          nodeNote('${addon['desc']} · включите, чтобы добавить'),
        ]),
    ];
  }
  @override
  Widget build(BuildContext context) => Scaffold(
    body: SafeArea(
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 620),
          child: Column(
            children: [
              Padding(
                padding: const EdgeInsets.fromLTRB(20, 18, 18, 12),
                child: Row(
                  children: [
                    const SizedBox(
                      width: 32,
                      height: 32,
                      child: CustomPaint(painter: NodeMark()),
                    ),
                    const SizedBox(width: 8),
                    const Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Text('NODE01', style: TextStyle(fontSize: 19, fontWeight: FontWeight.w800, letterSpacing: -.7)),
                          Text('MEDIA HUB', style: TextStyle(color: dim, fontSize: 9, fontWeight: FontWeight.w700, letterSpacing: 1.7)),
                        ],
                      ),
                    ),
                    Flexible(
                      child: InkWell(
                        onTap: () => selectPage(1),
                        child: Row(
                          mainAxisAlignment: MainAxisAlignment.end,
                          children: [
                            Icon(Icons.circle,
                              color: !stateFresh ? Colors.amber : running ? successColor : serverActive ? Colors.amber : dim,
                              size: 8),
                            const SizedBox(width: 6),
                            Flexible(child: Text(headline,
                              textAlign: TextAlign.end,
                              style: const TextStyle(color: dim, fontSize: 12))),
                          ],
                        ),
                      ),
                    ),
                  ],
                ),
              ),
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
              if (!loading && page == 1) serverNavigation(),
              Expanded(
                child: loading
                    ? const Center(child: CircularProgressIndicator())
                    : AnimatedSwitcher(
                        duration: motion ? const Duration(milliseconds: 180) : Duration.zero,
                        switchInCurve: Curves.easeOutCubic,
                        switchOutCurve: Curves.easeIn,
                        // Render only the incoming page; no double painting over the outgoing one.
                        layoutBuilder: (current, previous) => current ?? const SizedBox.shrink(),
                        transitionBuilder: (child, animation) => FadeTransition(
                          opacity: animation, child: child,
                        ),
                        child: ListView(
                        key: ValueKey(page == 1 ? 10 + serverArea : page),
                        padding: const EdgeInsets.fromLTRB(18, 12, 18, 20),
                        children: [
                          Text(
                            page == 1 ? (serverArea == 0 ? 'Сервер' : serverSections[serverArea]) : ['Телевизоры', 'Сервер', 'Расширения'][page],
                            style: const TextStyle(
                              fontSize: 31,
                              letterSpacing: -1.1,
                              fontWeight: FontWeight.w700,
                            ),
                          ),
                          const SizedBox(height: 18),
                          ...[televisions, server, storePage][page](),
                          const SizedBox(height: 16),
                          Center(
                            child: Text(
                              'NODE01   /   ${state['version'] ?? '0.2.0'}   ·   preview',
                              style: TextStyle(color: dim, fontSize: 12),
                            ),
                          ),
                        ],
                      ),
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
        padding: const EdgeInsets.fromLTRB(14, 0, 14, 8),
        child: Container(
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(26),
            border: Border.all(color: edge),
            gradient: const LinearGradient(colors: [navigationHighlight,navigationSurface]),
          ),
          child: ClipRRect(
            borderRadius: BorderRadius.circular(25),
            child: NavigationBar(
            height: 70,
            backgroundColor: Colors.transparent,
            selectedIndex: page,
            animationDuration: motion ? const Duration(milliseconds: 200) : Duration.zero,
            onDestinationSelected: selectPage,
            destinations: const [
              NavigationDestination(icon: Icon(Icons.tv), label: 'Телевизоры'),
              NavigationDestination(
                icon: Icon(Icons.dns_outlined),
                label: 'Сервер',
              ),
              NavigationDestination(
                icon: Icon(Icons.widgets_outlined),
                label: 'Расширения',
              ),
            ],
          ),
        ),
        ),
      ),
    ),
  );
}
