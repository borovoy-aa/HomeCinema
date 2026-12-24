import 'dart:convert';
import 'dart:io';
import 'dart:math';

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
  if (ack == '$rev:ok') return 'Последний применённый профиль · № $rev';
  if (ack == '$rev:error') return 'Ошибка в Lampa · проверьте расширения';
  if (ack == '$rev:pending') return 'Применятся при открытии Lampa';
  return 'Нет подтверждения · № $rev';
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
];
Json builtin(Map<String, String> p) => {
  'name': p['name'],
  'url': 'built:${p['name']}',
  'source':
      "(()=>{const s=document.createElement('style');s.textContent=${jsonEncode(p['css'])};document.head.appendChild(s)})();",
};
Json amended(Json current, Json changes) {
  final next = {...current, ...changes, 'rev': current['rev'] + 1};
  final urls = <String>{};
  for (final p in next['plugins']) {
    if (!urls.add(p['url'])) throw const FormatException('Уже добавлено');
  }
  if (urls.any((e) => e.endsWith('/online.js')) &&
      urls.any((e) => e.endsWith('/mi8-live.js'))) {
    throw const FormatException('Оставьте один вариант онлайн-модуля');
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
