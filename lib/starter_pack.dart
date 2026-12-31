// NODE01's local starter modules (derived from the owner's earlier Mi 8 workflow).
// No media URLs, credentials, network polling or background observers.
const smartSearchScript = r'''(function(){
'use strict';
var L=window.Lampa;
if(!L||!L.Parser||typeof L.Parser.get!=='function'||window.node01SmartSearch)return;
var P=L.Parser, get=P.get,clear=P.clear,epoch=0;
window.node01SmartSearch=true;
if(typeof clear==='function')P.clear=function(){epoch++;return clear.apply(this,arguments);};
function normal(v){return String(v||'').trim().toLowerCase();}
function alternate(p){
  if(!p.movie||p.clarification||p.global||p.from_search)return '';
  var m=p.movie,a=String(m.original_title||m.original_name||'').trim(),b=String(m.title||m.name||'').trim(),q=String(p.search||'').trim();
  if(!a||!b||normal(a)===normal(b))return '';
  var pair=[a,b].sort(function(x,y){return y.length-x.length;});
  for(var i=0;i<2;i++){
    var title=pair[i],tail=q.slice(title.length);
    if(normal(q.slice(0,title.length))===normal(title)&&/^(?:\s+(?:\(?\d{4}\)?|s\d{1,3}|(?:сезон|season)\s*\d{1,3}|\d{1,3}\s+сезон))*$/i.test(tail))return pair[1-i]+tail;
  }
  return '';
}
function id(row){
  var hash=String(row.InfoHash||row.infoHash||''),url=String(row.MagnetUri||row.Link||row.downloadUrl||'');
  var m=url.match(/[?&]xt=urn(?::|%3a)btih(?::|%3a)([a-z0-9]+)(?:&|$)/i);
  if(!hash&&m)hash=m[1];
  return /^(?:[a-f0-9]{40}|[a-z2-7]{32})$/i.test(hash)?'h:'+hash.toLowerCase():url?'u:'+url:'';
}
function seeds(row){var n=row.Seeders==null?row.seeders:row.Seeders;return n==null||n===''||!isFinite(Number(n))?-1:Number(n);}
function merge(rows){
  var shared=window.Node01SearchMore;
  if(shared&&typeof shared.merge==='function'){
    var compatible=shared.merge([],rows),live=compatible.filter(function(row){return seeds(row)!==0;});
    return live.length?live:compatible;
  }
  var out=[],seen=Object.create(null);
  rows.forEach(function(row){
    if(!row||typeof row!=='object')return;
    var url=String(row.MagnetUri||row.Link||row.downloadUrl||'');
    var key=JSON.stringify([row.Node01IndexerId||row.Tracker||'',id(row),url]);
    if(!url&&!id(row)){out.push(row);return;}
    if(!key){out.push(row);return;}
    if(seen[key]===undefined){seen[key]=out.length;out.push(row);}
    else if(seeds(row)>seeds(out[seen[key]]))out[seen[key]]=row;
  });
  var filtered=out.filter(function(row){return seeds(row)!==0;});
  return filtered.length?filtered:out;
}
P.get=function(p,ok,fail){
  if(!p||!p.movie||!p.search||typeof ok!=='function'||p.from_search||!L.Storage||L.Storage.get('parser_torrent_type')!=='prowlarr')return get.apply(this,arguments);
  var alt=alternate(p),self=this,version=epoch,remain=alt?2:1,done=false,results=[],errors=[],timer;
  function finish(){
    if(done)return;done=true;clearTimeout(timer);
    if(version!==epoch)return;
    var best=results[0]||results[1];
    if(!best){if(typeof fail==='function')fail(errors[0]||errors[1]||'Поиск не ответил');return;}
    var list=[];results.forEach(function(x){if(x)list=list.concat(x.Results);});
    var merged=Object.assign({},best,{Results:merge(list)});
    ok(merged);
  }
  function run(query,slot){
    var received=false;
    function settle(data,error){
      if(received||done)return;received=true;
      if(data&&Array.isArray(data.Results))results[slot]=data;else errors[slot]=error;
      if(--remain===0)finish();
    }
    try{get.call(self,query,function(x){settle(x);},function(e){settle(null,e);});}
    catch(e){settle(null,'Ошибка поиска');}
  }
  timer=setTimeout(finish,26000);
  run(p,0);
  if(alt&&!done)run(Object.assign({},p,{search:alt}),1);
};
})();''';

const cinemaInfoScript = r'''(function(){
'use strict';
var L=window.Lampa,d=document;
if(!L||!L.Listener||window.node01CinemaInfo)return;
window.node01CinemaInfo=true;
function node(x){return x&&(x.nodeType?x:x[0]);}
function badge(text,kind){var b=d.createElement('span');b.className='node01-badge '+(kind||'');b.textContent=text;return b;}
var css=d.createElement('style');
css.textContent='.node01-badge{display:inline-block;vertical-align:middle;border-radius:.35em;white-space:nowrap;font-size:.76em;font-weight:700;background:#c0b1ff;color:#17122c;margin:0 .35em .12em 0;padding:.06em .42em}.node01-badge.alt{background:#a7dced;color:#132b36}.node01-badge.warn{background:#f7c491;color:#301d13}.node01-badge.clock{margin-left:.45em}.card.focus .card__view,.torrent-item.focus,.full-start__button.focus{outline:.14em solid #baabff!important;outline-offset:.08em}.torrent-item__size{font-weight:700}';
(d.head||d.documentElement).appendChild(css);
L.Listener.follow('torrent',function(e){
  if(e.type!=='render')return;
  try{
    var row=node(e.item),x=e.element||{};if(!row||!row.querySelector)return;
    var title=row.querySelector('.torrent-item__title'),seed=row.querySelector('.torrent-item__seeds span'),rate=row.querySelector('.bitrate');
    if(rate&&/NaN|Infinity/i.test(rate.textContent))rate.style.display='none';
    var n=x.Seeders==null?x.seeders:x.Seeders;
    if(seed&&n!=null&&n!==''&&isFinite(Number(n)))seed.style.cssText+=';border-radius:.3em;padding:.04em .36em;font-weight:700;color:#192337!important;background:'+(Number(n)>=20?'#a5e4c0':Number(n)>=5?'#a9d8ff':Number(n)>0?'#f6d99b':'#f8b5ae')+'!important';
    if(!title)return;
    Array.prototype.forEach.call(title.querySelectorAll('.node01-badge'),function(b){b.remove();});
    var name=String(x.Title||title.textContent).toUpperCase(),info=row.querySelector('.torrent-item__ffprobe'),has=info?info.textContent.toUpperCase():'';
    var frag=d.createDocumentFragment();
    function add(s,k){frag.appendChild(badge(s,k));}
    if(!/4K|2160|1080|720|UHD|FHD/.test(has)){
      if(/\b1080[PI]?\b/.test(name))add('FHD');
      else if(/\b720[PI]?\b/.test(name))add('HD');
      else if(/\b(?:2160[PI]?|4K|UHD)\b|3840[XХ×]2160/.test(name))add('4K');
    }
    if(!/DOLBY VISION|DOVI|\bDV\b/.test(has)&&/DOLBY[ ._-]*VISION|\b(?:DOVI|DV)\b/.test(name))add('DV','alt');
    if(!/HDR/.test(has)&&/\bHDR(?:10\+?|ip)?\b/i.test(name)&&!/\bHDRIP\b/.test(name))add(/HDR10\+/.test(name)?'HDR10+':'HDR');
    if(!/ATMOS/.test(has)&&/\bATMOS\b/.test(name))add('Atmos','alt');
    if(/\b(?:CAMRIP|HDCAM|CAM|TELESYNC|HDTS)\b/.test(name))add('Экранка','warn');
    title.insertBefore(frag,title.firstChild);
  }catch(e){}
});
L.Listener.follow('full',function(e){
  if(e.type!=='complite'&&e.type!=='complete')return;
  try{
    var movie=e.data&&e.data.movie,box=node(e.body)||d;
    if(!movie||!box.querySelector)return;
    var mins=Number(movie.runtime);if(!isFinite(mins)||mins<=0||mins>1000)return;
    var line=box.querySelector('.full-start-new__rate-line,.full-start-new__details,.full-start__details,.full-start__info');
    if(!line)return;
    Array.prototype.forEach.call(line.querySelectorAll('.node01-badge.clock'),function(b){b.remove();});
    var until=new Date(Date.now()+mins*60000);
    line.appendChild(badge('До '+('0'+until.getHours()).slice(-2)+':'+('0'+until.getMinutes()).slice(-2),'clock'));
  }catch(e){}
});
})();''';

class StarterAddon {
  final String name, url, sha256, kind;
  const StarterAddon(this.name, this.url, this.sha256, this.kind);
}

const communityStarter = [
  StarterAddon('Full Hero', 'https://raw.githubusercontent.com/Igorek1986/lampa-plugins/b57d35018c825ac0a7520acae29ac3f30cfadcfe/full_hero.full.js', '1b7b9d9a4e681f9ecf20377a7076ea2e6427a313c671f7b445a1b7df156b9748', 'hero'),
  StarterAddon('Стильный интерфейс', 'https://raw.githubusercontent.com/Igorek1986/lampa-plugins/b57d35018c825ac0a7520acae29ac3f30cfadcfe/int.full.js', '75943370cce542020b0b0644c232f6c836babb28be7e8b5d506523cbde212d00', 'style'),
  StarterAddon('Status Serials', 'https://raw.githubusercontent.com/Igorek1986/lampa-plugins/b57d35018c825ac0a7520acae29ac3f30cfadcfe/status.full.js', '786122c7d81e581c2019de7154b3cd7353c266e8fcfd3c80d8f355d63b630647', 'status'),
  StarterAddon('Collections', 'https://raw.githubusercontent.com/lampaplugins/store/844964db22e3d8b3c4f89c61b1b35cdf8ed1a563/p.js', 'bd5b35af4cde0408871c13eff3ec3d91b7828b62541dcf7dfadbd333e4029bf6', 'collections'),
];

// Match only the known add-ons, including the original .js and lite variants.
bool sameStarterAddon(String url, StarterAddon addon) {
  final uri = Uri.tryParse(url);
  final path = uri?.path.toLowerCase() ?? '';
  final host = uri?.host.toLowerCase() ?? '';
  if (addon.kind == 'collections') {
    if (host != 'lampaplugins.github.io' &&
        !(host == 'raw.githubusercontent.com' && path.startsWith('/lampaplugins/store/'))) return false;
  } else if (host != 'igorek1986.github.io' &&
      !(host == 'raw.githubusercontent.com' && path.startsWith('/igorek1986/lampa-plugins/'))) return false;
  switch (addon.kind) {
    case 'hero': return RegExp(r'/full_hero(?:\.full|\.lite)?\.js$').hasMatch(path);
    case 'style': return RegExp(r'/int(?:\.full|\.lite)?\.js$').hasMatch(path);
    case 'status': return RegExp(r'/status(?:\.full|\.lite)?\.js$').hasMatch(path);
    case 'collections': return RegExp(r'/(?:collections|p)\.js$').hasMatch(path);
  }
  return false;
}

// Applied only after verifying the exact source digest. Do not force Lampa size
// or background, use w780 by default and don't retain detached cards.
String prepareCommunity(String code, StarterAddon addon) {
  if (addon.kind == 'style') {
    code = code.replaceAll(RegExp(r'^\s*Lampa\.Storage\.set\("(?:interface_size|background)",[^\n]*\);\s*$', multiLine: true), '')
        .replaceAll('var DEBUG = true;', 'var DEBUG = false;')
        .replaceAll('Lampa.Storage.get("wide_post")', 'Lampa.Storage.get("wide_post", "false")')
        .replaceAll('"background_resolution", "original"', '"background_resolution", "w780"')
        .replaceAll('"hide_captions", "true"', '"hide_captions", "false"')
        .replaceAll('"hide_captions", true', '"hide_captions", false');
    code = code.replaceAllMapped(RegExp(r'name: "background_resolution"[^\n]*default: "original"'), (m)=>m[0]!.replaceFirst('default: "original"', 'default: "w780"'));
    code = code.replaceAllMapped(RegExp(r'name: "hide_captions"[^\n]*default: true'), (m)=>m[0]!.replaceFirst('default: true','default: false'));
    final start = code.indexOf('function setDefaultSettings()');
    if (start < 0) throw const FormatException('Unexpected style version');
    final head = code.substring(0,start);
    final tail = code.substring(start).replaceAllMapped(RegExp(r'Lampa\.Storage\.set\(("[a-z_]+"), '),
        (m)=>'if (window.localStorage.getItem(${m[1]}) === null) Lampa.Storage.set(${m[1]}, ');
    code = head+tail;
  }
  if (addon.kind == 'status') {
    code = code.replaceFirst('var processedCards = [];', '')
      .replaceFirst('if (processedCards.indexOf(cardElement) !== -1) return;', '')
      .replaceFirst('processedCards.push(cardElement);', 'if (!data.id || cardElement.__node01StatusId === data.id) return; cardElement.__node01StatusId = data.id;')
      .replaceFirst('var existingStatus =', 'container.__node01SeriesId = data.id; var existingStatus =')
      .replaceFirst('if (status) addStatusBadge', 'if (status && container.__node01SeriesId === data.id) addStatusBadge')
      .replaceFirst(RegExp(r'Lampa\.Manifest\.plugins = \{[^}]*\};', multiLine:true), '');
  }
  return code;
}
