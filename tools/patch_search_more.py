"""Exact pinned Lampa adapter + torrent component integration.
Only local NODE01 pages opt in; the normal adapter remains unchanged."""
def patch_search_more(js):
    def replace(old,new):
        nonlocal js
        if js.count(old)!=1:
            raise ValueError("Pinned Lampa continuation patch mismatch: "+old[:100])
        js=js.replace(old,new)
    start=js.index("  function prowlarr() {")
    end=js.index("  } // TorrServer exposes",start)
    adapter=js[start:end]
    old='''    network$2["native"](u, function (json) {
      if (Array.isArray(json)) {
        var checked_at = Date.now();
        oncomplete({
          Results: json.filter(function (e) {'''
    new='''    function node01ProjectRows(json) {
        var checked_at = Date.now();
        return json.filter(function (e) {'''
    if adapter.count(old)!=1: raise ValueError("Pinned adapter map start")
    updated=adapter.replace(old,new)
    old='''          })
        });
      } else {
        onerror(Lang.translate('torrent_parser_request_error')'''
    new='''          });
    }
    if (params.node01More && params.node01More.initial(u, node01ProjectRows, oncomplete, onerror)) return;
    network$2["native"](u, function (json) {
      if (Array.isArray(json)) {
        oncomplete({Results: node01ProjectRows(json)});
      } else {
        onerror(Lang.translate('torrent_parser_request_error')'''
    if updated.count(old)!=1: raise ValueError("Pinned adapter map end")
    updated=updated.replace(old,new)
    marker='Tracker: e.indexer,'
    if updated.count(marker)!=1: raise ValueError("Pinned adapter source identity")
    updated=updated.replace(marker,marker+"\n              Node01IndexerId: e.indexerId,")
    replace(adapter,updated)
    start=js.index("  function component$j(object) {")
    end=js.index("  function component$i(object) {",start)
    original=js[start:end]
    comp=original
    def cr(old,new):
        nonlocal comp
        if comp.count(old)!=1: raise ValueError("Pinned torrent component: "+old[:100])
        comp=comp.replace(old,new)
    cr('''    var filter;
    var results = [];''','''    var filter;
    var node01More = null;
    var results = [];''')
    cr('''      filter = new Filter(object);
      Parser.get(object, function (data) {
        results = data;''','''      filter = new Filter(object);
      if (node01More) node01More.close();
      node01More = window.Node01SearchMore && Storage.field('parser_torrent_type') === 'prowlarr' && Storage.field('parser_use_link') === 'one' ? window.Node01SearchMore.create() : null;
      var currentMore = node01More;
      var searchObject = currentMore ? Object.assign({}, object, {node01More: currentMore}) : object;
      Parser.get(searchObject, function (data) {
        if (currentMore && currentMore !== node01More) return;
        results = data;
        if (currentMore) currentMore.seal(function () {
          if (currentMore !== node01More || !results) return;
          var button = scroll.render().find('.node01-more');
          button.removeClass('selector').text(currentMore.label());
        });''')
    cr('''      total_pages = Math.ceil(filtered.length / 20);

      if (filtered.length) {''','''      total_pages = Math.ceil(filtered.length / 20);
      var component = this, currentMore = node01More;
      if (currentMore && currentMore.relevant()) {
        var detail = currentMore.detail();
        if (detail) scroll.append($('<div class="node01-search-notice"></div>').text(detail));
        var button = $('<div class="simple-button node01-more"><span></span></div>');
        button.find('span').text(currentMore.label());
        if (currentMore.available()) button.addClass('selector').on('hover:enter', function () {
          if (node01More !== currentMore || !results || !currentMore.available()) return;
          if (!currentMore.next(results.Results, function (rows) {
            if (node01More !== currentMore || !results) return;
            results.Results = rows;
            rows.forEach(function (element) {element.general = TitleParser.general(element.Title.toLowerCase());});
            object.page = 1;
            component.reset();
            component.build();
            Layer.update(scroll.render(true));
            last = scroll.render().find('.node01-more.selector')[0] || scroll.render().find('.torrent-item:eq(0)')[0] || false;
            component.start();
          })) return;
          button.removeClass('selector').find('span').text(currentMore.label());
        });
        if(currentMore.label()) scroll.append(button);
      }

      if (filtered.length) {''')
    cr('''        if (results.Results.length) this.listEmpty();else this.empty(Lang.translate('search_nofound'), true);''','''        if (!results.Results.length && currentMore && currentMore.relevant() && currentMore.detail()) {
          scroll.body().removeClass('torrent-list');
          if (!currentMore.available()) {
            var back = $('<div class="simple-button selector node01-back"></div>').text('Назад');
            back.on('hover:enter', function () {component.back();});
            scroll.append(back);
          }
        } else if (results.Results.length || currentMore && currentMore.relevant()) this.listEmpty();
        else this.empty(Lang.translate('search_nofound'), true);''')
    cr('''    this.destroy = function () {
      network.clear();
      Parser.clear();''','''    this.destroy = function () {
      if (node01More) node01More.close();
      node01More = null;
      network.clear();
      Parser.clear();''')
    cr('''    this.pause = function () {
      listener && listener.destroy();''','''    this.pause = function () {
      if (node01More) node01More.close();
      node01More = null;
      scroll.render().find('.node01-more').remove();
      listener && listener.destroy();''')
    replace(original,comp)
    return js
