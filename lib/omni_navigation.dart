/// The station is a collection of tools. Navigation is independent of
/// server/TV state, so opening a tab never starts work or changes a profile.
enum OmniTab { cinema, television, files, streams, settings }

enum OmniPage {
  cinema, sources, extensions, catalog,
  televisions, files, streams,
  settings, browser, phoneResources, resourceCharts, resourceModules, diagnostics, appearance, recovery,
  backup, advanced,
}

extension OmniTabInfo on OmniTab {
  OmniPage get root => switch (this) {
    OmniTab.cinema => OmniPage.cinema,
    OmniTab.television => OmniPage.televisions,
    OmniTab.files => OmniPage.files,
    OmniTab.streams => OmniPage.streams,
    OmniTab.settings => OmniPage.settings,
  };

  // Keep the historical TV=0 and server=1 identifiers; remaining codes
  // represent the new top-level groups from this app version onward.
  int get traceCode => switch (this) {
    OmniTab.television => 0,
    OmniTab.cinema => 1,
    OmniTab.files => 2,
    OmniTab.streams => 3,
    OmniTab.settings => 4,
  };
}

extension OmniPageInfo on OmniPage {
  OmniTab get tab => switch (this) {
    OmniPage.cinema || OmniPage.sources || OmniPage.extensions || OmniPage.catalog ||
    OmniPage.phoneResources || OmniPage.resourceCharts || OmniPage.resourceModules
        => OmniTab.cinema,
    OmniPage.televisions => OmniTab.television,
    OmniPage.files => OmniTab.files,
    OmniPage.streams => OmniTab.streams,
    _ => OmniTab.settings,
  };

  String get title => switch (this) {
    OmniPage.cinema => 'Кино',
    OmniPage.sources => 'Источники',
    OmniPage.extensions => 'Расширения',
    OmniPage.catalog => 'Каталог',
    OmniPage.televisions => 'Телевизоры',
    OmniPage.files => 'Файлы',
    OmniPage.streams => 'Трансляции',
    OmniPage.settings => 'Настройки',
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
    OmniPage.sources || OmniPage.extensions || OmniPage.phoneResources => OmniPage.cinema,
    OmniPage.resourceCharts || OmniPage.resourceModules => OmniPage.phoneResources,
    OmniPage.catalog => OmniPage.extensions,
    OmniPage.browser || OmniPage.diagnostics ||
    OmniPage.appearance || OmniPage.recovery || OmniPage.backup ||
    OmniPage.advanced => OmniPage.settings,
    _ => null,
  };

  bool get needsMetrics =>
      this == OmniPage.phoneResources || this == OmniPage.resourceCharts ||
      this == OmniPage.resourceModules || this == OmniPage.advanced;
}

class OmniNavigation {
  // Retain the existing first-run television setup on launch.
  OmniPage current = OmniPage.televisions;
  OmniPage? _returnTo, _returnFrom;
  OmniPage? get backTarget => current==_returnFrom ? _returnTo : current.parent;

  /// A top-level tap always opens its own overview. Settings can therefore
  /// never strand the user on a deep screen when they want to update the app.
  void select(OmniTab tab) {
    current = tab.root;
    _returnTo = null; _returnFrom = null;
  }

  /// Cross-feature shortcuts (e.g. Files → browser setup) can return to the
  /// originating tool without adding a parallel, confusing settings tree.
  void open(OmniPage page, {bool rememberOrigin = false}) {
    if (page == current) return;
    if(rememberOrigin){_returnTo=current;_returnFrom=page;}
    else if(page.parent!=current&&page!=_returnFrom){_returnTo=null;_returnFrom=null;}
    current = page;
  }

  bool back() {
    final target = backTarget;
    if (target == null) return false;
    if(current==_returnFrom){_returnTo=null;_returnFrom=null;}
    current = target;
    return true;
  }
}
