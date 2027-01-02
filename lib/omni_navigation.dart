/// Stable semantic routes; tab indices are presentation only. Navigation never
/// starts a server, changes a profile or sends a TV command.
enum OmniTab { home, cinema, television, streams, settings }

enum OmniPage {
  // Preserve historical diagnostic detail IDs by appending new pages.
  cinema, sources, extensions, catalog,
  televisions, files, streams,
  settings, browser, phoneResources, resourceCharts, resourceModules, diagnostics, appearance, recovery,
  backup, advanced,
  home, station,
}

extension OmniTabInfo on OmniTab {
  OmniPage get root => switch (this) {
    OmniTab.home => OmniPage.cinema,
    OmniTab.cinema => OmniPage.cinema,
    OmniTab.television => OmniPage.televisions,
    OmniTab.streams => OmniPage.streams,
    OmniTab.settings => OmniPage.settings,
  };

  int get traceCode => switch (this) {
    OmniTab.television => 0,
    OmniTab.cinema => 1,
    OmniTab.streams => 3,
    OmniTab.settings => 4,
    OmniTab.home => 5,
  };
}

extension OmniPageInfo on OmniPage {
  OmniTab get tab => switch (this) {
    OmniPage.home => OmniTab.cinema,
    OmniPage.cinema || OmniPage.sources || OmniPage.extensions || OmniPage.catalog => OmniTab.cinema,
    OmniPage.televisions => OmniTab.television,
    OmniPage.files || OmniPage.streams => OmniTab.streams,
    _ => OmniTab.settings,
  };

  String get stableKey => name;
  int get traceCode => this==OmniPage.files?2:tab.traceCode;

  String get title => switch (this) {
    OmniPage.home => 'Главная',
    OmniPage.cinema => 'Кино',
    OmniPage.sources => 'Источники',
    OmniPage.extensions => 'Расширения',
    OmniPage.catalog => 'Каталог',
    OmniPage.televisions => 'ТВ',
    OmniPage.files => 'Файлы',
    OmniPage.streams => 'Медиа',
    OmniPage.settings => 'Настройки',
    OmniPage.station => 'Сервер',
    OmniPage.browser => 'Подключение браузера',
    OmniPage.phoneResources => 'Монитор станции',
    OmniPage.resourceCharts => 'Графики нагрузки',
    OmniPage.resourceModules => 'Модули сервера',
    OmniPage.diagnostics => 'Диагностика',
    OmniPage.appearance => 'Оформление и экран',
    OmniPage.recovery => 'Восстановление',
    OmniPage.backup => 'Резервные копии',
    OmniPage.advanced => 'Дополнительно',
  };

  OmniPage? get parent => switch (this) {
    OmniPage.sources || OmniPage.extensions => OmniPage.cinema,
    OmniPage.files => OmniPage.streams,
    OmniPage.resourceCharts || OmniPage.resourceModules => OmniPage.phoneResources,
    OmniPage.catalog => OmniPage.extensions,
    OmniPage.station || OmniPage.phoneResources || OmniPage.browser || OmniPage.diagnostics ||
    OmniPage.appearance || OmniPage.recovery || OmniPage.backup ||
    OmniPage.advanced => OmniPage.settings,
    _ => null,
  };

  bool get needsMetrics =>
      this == OmniPage.phoneResources || this == OmniPage.resourceCharts ||
      this == OmniPage.resourceModules || this == OmniPage.advanced;
}

/// Older installations/links use semantic labels, not an old tab index.
OmniPage? omniPageForKey(Object? raw) {
  if(raw is! String)return null;
  final key=raw.startsWith('omni:')?raw.substring(5):raw;
  final migrated=switch(key){
    'television'||'tv'||'devices'=>'televisions',
    'home'||'server'||'overview'=>'cinema',
    'resources'||'monitor'=>'phoneResources',
    'options'=>'settings',
    'flow'||'cast'=>'streams',
    _=>key,
  };
  for(final page in OmniPage.values){
    if(page.stableKey==migrated)return page;
  }
  return null;
}

class OmniNavigation {
  OmniPage current = OmniPage.cinema;
  final List<OmniPage> _path = [];
  final Map<OmniTab,List<OmniPage>> _parked={};
  final Map<OmniPage,double> _offsets={};
  double scrollFor(OmniPage page)=>_offsets[page]??0;
  bool recordScroll(OmniPage page,double value){
    if(!value.isFinite||value<0||value>100000||((value-scrollFor(page)).abs()<2))return false;
    _offsets[page]=value;return true;
  }
  OmniPage? get backTarget => _path.isEmpty ? current.parent : _path.last;

  void select(OmniTab tab) {
    if(tab==OmniTab.home){tab=OmniTab.cinema;}
    if(tab==OmniTab.cinema){
      if(current.tab!=tab){_parked[current.tab]=[..._path,current];}
      _path.clear();_parked.remove(tab);current=OmniPage.cinema;return;
    }
    if(current.tab==tab){
      current=tab.root;_path.clear();_parked.remove(tab);return;
    }
    _parked[current.tab]=[..._path,current];
    _path.clear();
    final saved=_parked.remove(tab);
    if(saved==null||saved.isEmpty){current=tab.root;return;}
    current=saved.last;_path.addAll(saved.take(saved.length-1));
  }

  void open(OmniPage page, {bool rememberOrigin = false}) {
    if(page==OmniPage.home){page=OmniPage.cinema;}
    if (page == current) return;
    final previous = _path.indexOf(page);
    if (previous >= 0) {
      _path.removeRange(previous, _path.length);
    } else if (rememberOrigin || page.parent == current) {
      _path.add(current);
    } else {
      _path.clear();
    }
    current = page;
  }

  bool back() {
    final target = backTarget;
    if (target == null) return false;
    if (_path.isNotEmpty) _path.removeLast();
    current = target;
    return true;
  }

  Map<String,Object> snapshot()=>{'page':current.stableKey,'path':_path.map((p)=>p.stableKey).toList(),
    'offsets':{for(final e in _offsets.entries)e.key.stableKey:e.value}};
  void restore(Object? saved){
    _path.clear();_parked.clear();_offsets.clear();
    final target=omniPageForKey(saved is Map?saved['page']:saved);
    current=target??OmniPage.cinema;
    if(saved is! Map)return;
    final offsets=saved['offsets'];
    if(offsets is Map&&offsets.length<=OmniPage.values.length){
      for(final e in offsets.entries){
        final page=omniPageForKey(e.key),value=e.value;
        // Old Home/Cinema had different content; never hide the new search
        // form under an obsolete scroll offset. Other screens retain theirs.
        if(page!=null&&page!=OmniPage.cinema&&value is num&&value.isFinite&&value>=0&&value<=100000){_offsets[page]=value.toDouble();}
      }
    }
    if(saved['path'] is! List)return;
    final raw=saved['path'] as List;
    if(raw.length>OmniPage.values.length)return;
    final path=<OmniPage>[];
    for(final key in raw){
      final page=omniPageForKey(key);
      if(page==null)return;
      if(page==OmniPage.cinema&&(page==current||path.contains(page))){continue;}
      if(page==current||path.contains(page))return;
      path.add(page);
    }
    _path.addAll(path);
  }
}
