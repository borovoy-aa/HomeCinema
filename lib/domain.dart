import 'dart:convert';
import 'dart:io';
import 'dart:math';

import 'starter_pack.dart';

typedef Json = Map<String, dynamic>;

bool privateV4(String value) {
  final ip = InternetAddress.tryParse(value);
  if (ip == null ||
      ip.type != InternetAddressType.IPv4 ||
      ip.address != value) {
    return false;
  }
  final b = ip.rawAddress;
  return b.first == 10 ||
      b.first == 192 && b[1] == 168 ||
      b.first == 172 && b[1] >= 16 && b[1] < 32;
}

String checkedUrl(String input, {bool plugin = false}) {
  String s = input.trim();
  if (s.isEmpty && !plugin) return '';
  if (!s.contains('://')) s = 'http://$s';
  final u = Uri.tryParse(s);
  if (u == null ||
      u.host.isEmpty ||
      u.userInfo.isNotEmpty ||
      u.hasFragment ||
      u.hasQuery ||
      !['http', 'https'].contains(u.scheme) ||
      u.port < 1 ||
      u.port > 65535 ||
      (u.scheme == 'http' && !privateV4(u.host)) ||
      (!plugin && !privateV4(u.host)) ||
      (plugin && !u.path.toLowerCase().endsWith('.js'))) {
    throw FormatException(
      plugin
          ? 'Нужна ссылка на .js по HTTPS или локальному IP без ключей'
          : 'Введите локальный IPv4 и порт без ключа',
    );
  }
  return u.toString().replaceFirst(RegExp(r'/+$'), '');
}

String newId() {
  final r = Random.secure();
  return List.generate(
    16,
    (_) => r.nextInt(256).toRadixString(16).padLeft(2, '0'),
  ).join();
}

String syncStatus(String? ack, int rev) {
  if (ack == '$rev:ok') return 'Настройки применены · профиль № $rev';
  if (ack == '$rev:error') return 'Ошибка в Lampa · проверьте расширения';
  if (ack == '$rev:pending') return 'Откройте Lampa, чтобы применить профиль № $rev';
  return 'Нет подтверждения от ТВ для профиля № $rev';
}

// ADB, saved membership, profile receipt, and recent application contact are independent.
String tvConnection(Map state, String id) {
  if (state['linked.$id'] != true) return 'Не привязан к серверу';
  if (state['ready'] != true) return 'Сервер недоступен';
  final seconds = state['seen.$id'];
  if (seconds is! int) return 'Lampa ещё не ответила после запуска сервера';
  if (seconds > 150) {
    return 'Нет свежей связи · ответ был более 2 минут назад';
  }
  if (seconds < 60) return 'Lampa на связи · ответ менее минуты назад';
  if (seconds < 120) return 'Последний ответ Lampa · 1 минуту назад';
  return 'Последний ответ Lampa · 2 минуты назад';
}

Json defaults() => {
  'rev': 1,
  'embedded': true,
  'managedParser': false,
  'plugins': [],
};
// Migration from the alpha: only owned services are used in 0.1.1.
Json ownedProfile(Json profile) {
  final legacy = !profile.containsKey('managedParser');
  return {
    ...defaults(),
    'rev': (profile['rev'] as int? ?? 1) + (legacy ? 1 : 0),
    'managedParser': profile['managedParser'] == true,
    'plugins': profile['plugins'] is List ? profile['plugins'] : [],
    if (cleanTvOverrides(profile['tvOverrides'], profile['plugins']).isNotEmpty)
      'tvOverrides': cleanTvOverrides(profile['tvOverrides'], profile['plugins']),
  };
}

const catalog = [
  {
    'name': 'Крупные подписи',
    'desc': 'Увеличить названия под обложками',
    'css': '.card__title{font-size:1.24em!important;font-weight:600!important}',
  },
  {
    'name': 'Кинотеатр',
    'desc': 'Приглушить фоновое изображение',
    'css': '.background{opacity:.33!important}',
  },
  {
    'name': 'Спокойная навигация',
    'desc': 'Убрать анимации на слабых ТВ',
    'css': '*{transition-duration:0s!important;animation-duration:0.01s!important}',
  },
  {
    'name': 'Умный поиск',
    'desc': 'Русское и оригинальное название, точные дубли и фильтр сидов',
    'js': smartSearchScript,
  },
  {
    'name': 'Киноинформация',
    'desc': 'Метки качества, сиды, время окончания и акцент фокуса',
    'js': cinemaInfoScript,
  },
];
Json builtin(Map<String, String> p) => {
  'name': p['name'],
  'url': 'built:${p['name']}',
  'source':
      p['js'] ?? "(()=>{const s=document.createElement('style');s.textContent=${jsonEncode(p['css'])};document.head.appendChild(s)})();",
};
// The starter action enables modules only on the chosen TV. New entries
// inherit disabled globally, so other televisions never change.
List<Json> localStarter() => catalog.where((p)=>['Умный поиск','Киноинформация'].contains(p['name'])).map(builtin).toList();

Json? starterPatch(Json profile, String tvId, List<Json> selected) {
  if (!RegExp(r'^[0-9a-f]{32}$').hasMatch(tvId)) throw const FormatException('Неизвестный телевизор');
  final rows = List.of(profile['plugins'] as List);
  final all = cleanTvOverrides(profile['tvOverrides'], rows);
  final override = tvOverrides(profile, tvId);
  bool changed = false;
  for (final p in selected) {
    final url = p['url'] as String;
    final index = rows.indexWhere((x)=>x['url']==url);
    if (index < 0) {
      rows.add({...p,'enabled':false});
      override[url]=true;
      changed=true;
    } else if (!pluginEnabledFor(rows[index] as Map,override)) {
      override[url]=true;
      changed=true;
    }
  }
  if (!changed) return null;
  all[tvId]=override;
  return {'plugins':rows,'tvOverrides':all};
}

// Already added built-ins are controlled only in the installed list,
// including disabled variants. Do not offer a second switch for them.
List<Map<String, String>> availableBuiltins(List plugins) {
  final installed = plugins.whereType<Map>().map((p) => p['url']).toSet();
  return catalog.where((a) => !installed.contains(builtin(a)['url'])).toList();
}
// Overrides are local, only for existing extensions and known 32-hex device IDs.
Json cleanTvOverrides(dynamic raw, dynamic plugins) {
  final result = <String, dynamic>{};
  if (raw is! Map || plugins is! List) return result;
  final urls = {for (final p in plugins)
    if (p is Map && p['url'] is String) p['url'] as String};
  for (final entry in raw.entries) {
    if (entry.key is! String || !RegExp(r'^[0-9a-f]{32}$').hasMatch(entry.key) ||
        entry.value is! Map) continue;
    final row = <String, bool>{};
    for (final item in (entry.value as Map).entries) {
      if (item.key is String && urls.contains(item.key) && item.value is bool) {
        row[item.key as String] = item.value as bool;
      }
    }
    if (row.isNotEmpty) result[entry.key as String] = row;
  }
  return result;
}

Json tvOverrides(Json profile, String id) =>
    Map<String, dynamic>.from(cleanTvOverrides(profile['tvOverrides'], profile['plugins'])[id] ?? {});

bool pluginEnabledFor(Map plugin, Map overrides) {
  final override = overrides[plugin['url']];
  return override is bool ? override : plugin['enabled'] != false;
}

bool conflictingOnline(Iterable<String> urls) =>
    urls.any((u) => u.toLowerCase().endsWith('/online.js')) &&
    urls.any((u) => u.toLowerCase().endsWith('/mi8-live.js'));

// Decrypted backups carry only settings and code, never pairing keys or IDs.
Json parseEncryptedProfile(String input) {
  if (utf8.encode(input).length > 3000000) {
    throw const FormatException('Копия слишком большая');
  }
  final raw = jsonDecode(input);
  if (raw is! Map || raw['format'] != 'node01-encrypted-profile-1' ||
      raw['managedParser'] is! bool || raw['plugins'] is! List ||
      (raw['plugins'] as List).length > 512) {
    throw const FormatException('Неизвестный формат резервной копии');
  }
  final urls = <String>{}, rows = <Json>[];
  for (final p in raw['plugins']) {
    if (p is! Map || p['url'] is! String || p['name'] is! String ||
        p['source'] is! String || p['enabled'] is! bool ||
        (p['source'] as String).trim().isEmpty || !urls.add(p['url'] as String)) {
      throw const FormatException('Повреждённая запись расширения');
    }
    final url = p['url'] as String;
    if (!catalog.any((a) => builtin(a)['url'] == url) &&
        checkedUrl(url, plugin: true) != url) {
      throw const FormatException('Неподдерживаемая ссылка расширения');
    }
    rows.add({'name': p['name'], 'url': url, 'source': p['source'], 'enabled': p['enabled']});
  }
  return {'managedParser': raw['managedParser'], 'plugins': rows};
}

// A per-extension rollback preserves all metadata, enable flags and overrides.
List? restorePluginCode(Json profile, String url, String source) {
  if (source.trim().isEmpty) throw const FormatException('Копия расширения пуста');
  final plugins = profile['plugins'] as List;
  final match = plugins.where((p) => p['url'] == url).toList();
  if (match.length != 1) throw const FormatException('Расширение больше не установлено');
  if (match.single['source'] == source) return null;
  return [for (final p in plugins) if (p['url'] == url) {...p, 'source': source} else p];
}

Json amended(Json current, Json changes) {
  final next = {...current, ...changes, 'rev': current['rev'] + 1};
  final urls = <String>{}, activeUrls = <String>{};
  for (final p in next['plugins']) {
    if (!urls.add(p['url'])) throw const FormatException('Уже добавлено');
    if (p['enabled'] != false) activeUrls.add(p['url']);
  }
  if (conflictingOnline(activeUrls)) {
    throw const FormatException('Оставьте один вариант онлайн-модуля');
  }
  final overrides = cleanTvOverrides(next['tvOverrides'], next['plugins']);
  next.remove('tvOverrides');
  if (overrides.isNotEmpty) next['tvOverrides'] = overrides;
  for (final row in overrides.values) {
    final active = <String>[
      for (final p in next['plugins']) if (pluginEnabledFor(p, row as Map)) p['url'] as String,
    ];
    if (conflictingOnline(active)) {
      throw const FormatException('На одном из ТВ включены два варианта онлайн-модуля. Измените индивидуальные настройки ТВ.');
    }
  }
  if (utf8.encode(jsonEncode(next)).length > 3000000) {
    throw const FormatException('Общий лимит расширений 3 МБ');
  }
  return next;
}

Future<String> fetchText(
  String url, {
  int limit = 1300000,
  String key = '',
}) async {
  final http = HttpClient()..connectionTimeout = const Duration(seconds: 4);
  try {
    final request = await http.getUrl(Uri.parse(url));
    request.followRedirects = false;
    if (key.isNotEmpty) request.headers.set('X-Api-Key', key);
    final response = await request.close().timeout(const Duration(seconds: 10));
    if (response.statusCode != 200) {
      throw FormatException('Сервер ответил HTTP ${response.statusCode}');
    }
    final data = <int>[];
    await for (final block in response.timeout(const Duration(seconds: 10))) {
      if (data.length + block.length > limit) {
        throw const FormatException('Ответ слишком большой');
      }
      data.addAll(block);
    }
    return utf8.decode(data);
  } finally {
    http.close(force: true);
  }
}

// Statuses describe observed facts, not an end-to-end playback guarantee.
String serverHeadline(Map state) {
  if (state['ready'] == true) return 'Сервер доступен';
  if (state['active'] == true) return 'Сервер: нет связи';
  return 'Сервер выключен';
}

/// A reachable API is not the same thing as a configured viewing route.
String mediaSetupSummary(Map state, Json config) {
  if (state['ready'] != true) return 'Кинотеатр: сервер не доступен';
  final enabled = state['indexersEnabled'] as int? ?? -1;
  final search = config['managedParser'] != true ? 'поиск выключен' :
      state['parserReady'] != true ? 'поиск не готов' :
      enabled < 0 ? 'источники не проверены' :
      enabled == 0 ? 'нет источников поиска' : 'поиск: $enabled источн.';
  final online = state['onlineReady'] == true ? 'онлайн API отвечает' :
      state['onlineProbeBusy'] == true ? 'онлайн запускается' :
      state['wantedOnline'] == true ? 'онлайн не готов' : 'онлайн выключен';
  return '$search · $online';
}

String managedExtensionSummary(Json config, String id, String? ack) {
  final overrides = tvOverrides(config, id);
  final count = (config['plugins'] as List).whereType<Map>()
      .where((p) => pluginEnabledFor(p, overrides)).length;
  final revision = config['rev'];
  if (count == 0) return 'Расширения NODE01: не выбраны';
  final status = ack == '$revision:ok' ? 'профиль подтверждён' :
      ack == '$revision:error' ? 'ошибка применения' :
      ack == '$revision:pending' ? 'ожидает открытия Lampa' : 'не подтверждено';
  return 'Расширения NODE01: выбрано $count · $status';
}

Json healthRow(String name, String level, String detail) => {
  'name': name, 'level': level, 'ok': level == 'ok', 'detail': detail,
};

List<Json> serviceRows(Map state, Json config) {
  final active = state['active'] == true || state['ready'] == true;
  final torrentWanted=state['torrentWanted']!=false;
  final parserWanted = config['managedParser'] == true;
  final parserReady = state['parserReady'] == true && active && parserWanted;
  final onlineWanted = state['wantedOnline'] == true ||
      state['onlineProbeBusy'] == true || state['onlineReady'] == true;
  final indexers = state['indexersEnabled'] as int? ?? -1;
  return [
    healthRow('TorrServer · воспроизведение',
      !active||!torrentWanted ? 'off' : state['torrReady'] == true ? 'ok' : 'warn',
      !torrentWanted?'Выключен владельцем':!active ? 'Остановлен вместе с сервером' :
      state['torrReady'] == true ? 'API отвечает · видео отдельно не проверено' :
      state['torrStatus'] ?? 'Запуск или ошибка · проверьте службу'),
    healthRow('Prowlarr · поиск',
      !parserWanted || !active ? 'off' : parserReady && indexers > 0 ? 'ok' : 'warn',
      !parserWanted ? 'Выключен в настройках' :
      !active ? 'Запустится вместе с сервером' :
      !parserReady ? state['parserStatus'] ?? 'Не готов' :
      indexers < 0 ? 'API отвечает · источники ещё не проверены' :
      indexers == 0 ? 'API отвечает · нет включённых источников' :
      'API отвечает · включено источников: $indexers'),
    healthRow('Lampac · онлайн',
      !active || !onlineWanted ? 'off' : state['onlineReady'] == true ? 'ok' : 'warn',
      !active ? 'Остановлен вместе с сервером' :
      !onlineWanted ? 'Выключен · включите онлайн в NODE01' :
      state['onlineReady'] == true ? 'API отвечает · видео отдельно не проверено' :
      state['onlineProbeStatus'] ?? 'Не готов'),
  ];
}

List<Json> diagnosisRows(Map state, Json config, int linked, int recent) {
  final parserReady = state['ready'] == true && state['parserReady'] == true &&
      config['managedParser'] == true;
  final hasSearch = state['searchStatus']?.toString().isNotEmpty == true;
  final searchOk = parserReady && hasSearch &&
      RegExp(r'передано [1-9][0-9]*').hasMatch(state['searchStatus'].toString());
  return [
    healthRow('Сервер на телефоне',
      state['ready'] == true ? 'ok' : state['active'] == true ? 'warn' : 'off',
      state['ready'] == true ? 'Локальная служба отвечает; связь с ТВ проверяется отдельно' :
      state['status'] ?? 'Сервер не запущен'),
    ...serviceRows(state, config),
    healthRow('Последний поиск',
      !parserReady || !hasSearch ? 'off' : searchOk ? 'ok' : 'warn',
      !parserReady ? 'Поиск сейчас недоступен' :
      hasSearch ? state['searchStatus'].toString() : 'Не запускался'),
    healthRow('Телевизоры', linked == 0 ? 'off' : recent == linked ? 'ok' : 'warn',
      linked == 0 ? 'Нет сохранённых телевизоров' : 'Недавно ответили $recent из $linked'),
    healthRow('Воспроизведение', 'off',
      'Эта проверка не запускает видео. На ТВ откройте «NODE01 · Проверка видео».'),
  ];
}

// Portable profiles carry only plugin references and state, never credentials,
// private hostnames, source bodies, TV IDs, saved keys or previous versions.
bool portableUrl(String url) {
  if (catalog.any((p) => builtin(p)['url'] == url)) return true;
  try {
    final checked = Uri.parse(checkedUrl(url, plugin: true));
    if (checked.scheme != 'https' ||
        checked.host == 'localhost' ||
        !checked.host.contains('.') ||
        InternetAddress.tryParse(checked.host) != null ||
        checked.host.endsWith('.local') ||
        checked.host.endsWith('.lan'))
      return false;
    return true;
  } catch (_) {
    return false;
  }
}

Json portableProfile(Json profile) => {
  'format': 'homecinema-profile-1',
  'managedParser': profile['managedParser'] == true,
  'plugins': [
    for (final p in profile['plugins'])
      if (p['url'] is String && portableUrl(p['url']))
        {'url': p['url'], 'enabled': p['enabled'] != false},
  ],
};
Json parsePortableProfile(String input) {
  if (utf8.encode(input).length > 65536)
    throw const FormatException('Профиль слишком большой');
  final raw = jsonDecode(input);
  if (raw is! Map ||
      raw['format'] != 'homecinema-profile-1' ||
      raw['plugins'] is! List)
    throw const FormatException('Это не профиль HomeCinema');
  final rows = raw['plugins'] as List;
  if (rows.length > 50) throw const FormatException('Слишком много расширений');
  final seen = <String>{};
  final plugins = <Json>[];
  for (final p in rows) {
    if (p is! Map ||
        p['url'] is! String ||
        !portableUrl(p['url']) ||
        !seen.add(p['url']))
      throw const FormatException(
        'Неподдерживаемый или повторяющийся адрес расширения',
      );
    plugins.add({'url': p['url'], 'enabled': p['enabled'] != false});
  }
  return {'managedParser': raw['managedParser'] == true, 'plugins': plugins};
}
