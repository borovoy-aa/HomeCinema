'use strict';
const $=id=>document.getElementById(id);
let csrf='', admin=false, timer=null, fetching=false, working=false, last=null;
let pulse=null,pulseBusy=false;
let lanController=null,dropController=null;
let panelView='monitor', snapshotFresh=false;
function selectPanelView(value){
  if(!['monitor','cinema','television','files','streams','settings'].includes(value))return;
  if(panelView==='television'&&value!=='television')releaseRemote('');
  panelView=value;const dashboard=$('dashboard');if(dashboard?.dataset)dashboard.dataset.view=value;
  document.querySelectorAll('[data-panel-view]').forEach(button=>button.setAttribute('aria-pressed',String(button.dataset.panelView===value)));
  if(value==='monitor'&&last)drawCharts(last);
}
function drawCharts(s){
  if(panelView!=='monitor')return;
  const history=Array.isArray(s.history)?s.history:[];
  chart('cpu-chart',history,'cpu','#a4b0ff',100);chart('rss-chart',history,'rssMb','#76dffc',0);
}
const api='/panel/api/';
function say(value){$('message').textContent=value||'';}
function show(active){$('status-recovery').hidden=true;$('role').hidden=!active;if(!active){snapshotFresh=false;releaseRemote('');selectPanelView('monitor');window.nodeCast?.sync(false);window.nodeQueue?.sync(false);cancelLan('session');cancelDrop('session');$('drop-code').value='';$('drop-file').value='';$('lan-result').textContent='Результат появится после полного получения данных.';$('tv-list').textContent='';$('tv-snapshot').textContent='Ожидаем состояние.';pulse=null;$('pulse-events').textContent='';$('pulse-summary').textContent='Нажмите обновить для снимка журнала.';} $('pair').hidden=active;$('dashboard').hidden=!active;$('connection').textContent=active?'Связь есть':'Подключение';}
function status(id,ready,busy=false){const el=$(id);el.textContent=busy?'Подготовка':ready?'Готов':'Не готов';el.className='value '+(busy?'warn':ready?'good':'');}
function number(value,suffix,digits=0){return typeof value==='number'&&Number.isFinite(value)&&value>=0?value.toFixed(digits)+' '+suffix:'—';}
function chart(id,points,key,color,maxValue){
  const canvas=$(id);if(!canvas||canvas.clientWidth<2)return;
  const width=canvas.clientWidth,height=112,dpr=Math.min(2,window.devicePixelRatio||1);
  canvas.width=Math.round(width*dpr);canvas.height=Math.round(height*dpr);
  const ctx=canvas.getContext('2d');ctx.scale(dpr,dpr);ctx.clearRect(0,0,width,height);
  ctx.strokeStyle='#29334b';ctx.lineWidth=1;
  for(let i=0;i<=4;i++){const y=4+(height-8)*i/4;ctx.beginPath();ctx.moveTo(0,y);ctx.lineTo(width,y);ctx.stroke();}
  const maxAge=Math.max(60,...points.map(p=>typeof p.ageSec==='number'?p.ageSec:0));
  const valid=points.filter(p=>typeof p[key]==='number'&&Number.isFinite(p[key])&&p[key]>=0);
  const limit=maxValue||Math.max(256,...valid.map(p=>p[key]*1.15));
  if(!valid.length){ctx.fillStyle='#a1abc8';ctx.font='12px system-ui';ctx.fillText('Нет замеров',8,22);return;}
  ctx.strokeStyle=color;ctx.fillStyle=color;ctx.lineWidth=2;ctx.beginPath();let active=false,lastAge=null;
  for(const point of points){
    if(typeof point[key]!=='number'||!Number.isFinite(point[key])||point[key]<0||!Number.isFinite(point.ageSec)){active=false;continue;}
    const x=Math.max(0,width-2-point.ageSec/maxAge*(width-4));
    const y=height-4-Math.min(limit,Math.max(0,point[key]))/limit*(height-8);
    if(active&&lastAge!==null&&Math.abs(lastAge-point.ageSec)<=100)ctx.lineTo(x,y);else ctx.moveTo(x,y);active=true;lastAge=point.ageSec;
  }
  ctx.stroke();
  if(valid.length===1){
    const p=valid[0],x=Math.max(0,width-2-p.ageSec/maxAge*(width-4)),y=height-4-Math.min(limit,p[key])/limit*(height-8);
    ctx.beginPath();ctx.arc(x,y,3,0,Math.PI*2);ctx.fill();
  }
}
function visible(command,show){document.querySelector('[data-command="'+command+'"]').hidden=!show;}
function draw(s){
  snapshotFresh=true;csrf=s.csrf;admin=s.admin===true;last=s;show(true);window.nodeQueue?.sync(admin);
  if($('dashboard')?.dataset)$('dashboard').dataset.role=admin?'admin':'reader';
  $('role').textContent=admin?'Управление':'Только просмотр';
  $('headline').textContent=s.gateway?'Станция в сети':'Ожидаем сервисы';
  $('health').textContent='ТВ недавно ответили: '+s.freshTvs+' / '+s.linkedTvs;
  status('gateway',s.gateway);status('torrent',s.torrent);if(s.torrentWanted===false)$('torrent').textContent='Выключен';status('parser',s.parser);status('online',s.online,s.onlineBusy&&!s.online);
  $('torrent-detail').textContent=s.torrentDetail||'Воспроизведение';$('parser-detail').textContent=s.parserDetail||'Поиск';$('online-detail').textContent=s.onlineDetail||'Онлайн';
  const tvs=Array.isArray(s.tvs)?s.tvs:[];
  const list=$('tv-list');list.textContent='';
  $('tv-snapshot').textContent=tvs.length?'Сохранено: '+tvs.length+(tvs.length>1&&!tvs.some(tv=>tv.selected===true)?' · Выберите нужный ТВ в NODE01 на телефоне':' · ответы и профиль проверяются независимо'):'Телевизоры пока не добавлены. Добавьте ТВ на телефоне.';
  if(!tvs.length){const empty=document.createElement('p');empty.textContent='Нет сохранённых ТВ';list.append(empty);}
  for(const tv of tvs){
    const row=document.createElement('div');row.className='tv-row';
    const name=document.createElement('strong');name.textContent=tv.name;
    const state=document.createElement('span');
    const connection={recent:'Ответил недавно',stale:'Ответ устарел',unknown:'Ответ ещё не получен',unlinked:'Не привязан',unavailable:'Шлюз недоступен'};
    state.textContent=connection[tv.connection]||(tv.recent?'Ответил недавно':tv.linked?'Нет свежего ответа':'Не привязан');
    state.className='tv-status '+(tv.connection==='recent'?'tv-ok':'tv-muted');
    row.append(name,state);
    if(tv.selected===true){const selected=document.createElement('small');selected.className='tv-selected';selected.textContent='Выбран в приложении';row.append(selected);}
    const facts=document.createElement('dl');facts.className='tv-facts';
    const fact=(label,value)=>{const term=document.createElement('dt');term.textContent=label;const written=document.createElement('dd');written.textContent=value;facts.append(term,written);};
    fact('Последний ответ',typeof tv.seenAgeSec==='number'?tv.seenAgeSec+' с назад':'Нет данных');
    fact('Код клиента',typeof tv.clientCode==='number'?String(tv.clientCode)+(tv.recent?' · сообщил ТВ':' · прошлый ответ'):'Не сообщён');
    const profiles={confirmed:'Подтверждён',pending:'Ожидает применения',error:'Ошибка применения',stale:'Последний ответ о профиле устарел',unknown:'Нет подтверждения'};
    fact('Профиль',profiles[tv.profileState]||profiles.unknown);
    if(typeof tv.expectedRevision==='number')fact('Ожидаемая редакция','№ '+tv.expectedRevision);
    if(typeof tv.lastAckRevision==='number')fact('Последний ответ о профиле','№ '+tv.lastAckRevision+(typeof tv.lastAckAgeSec==='number'?' · '+tv.lastAckAgeSec+' с назад':''));
    row.append(facts);
    if(typeof tv.lanMbps==='number'){const speed=document.createElement('small');speed.textContent='Последний LAN-тест телефон → ТВ: '+number(tv.lanMbps,'Мбит/с',1);row.append(speed);}
    const box=tv.toolbox||{};
    if(typeof box.ageSec==='number'){
      const passport=document.createElement('small');passport.textContent='Паспорт: '+[box.brand,box.model,box.android?'Android '+box.android:''].filter(Boolean).join(' · ');
      const kb=v=>typeof v==='number'&&v>=0?Math.round(v/1024)+' МБ':'—';
      const resources=document.createElement('small');resources.textContent='RAM доступно '+kb(box.ramAvailableKb)+' / '+kb(box.ramTotalKb)+' · диск свободно '+kb(box.diskAvailableKb)+' / '+kb(box.diskTotalKb);
      const detail=document.createElement('small');detail.textContent='Замер '+box.ageSec+' с назад · '+(box.backend==='rust'?'Rust':'Java (резерв)')+' · обновить на телефоне';
      row.append(passport,resources,detail);
    }
    list.append(row);
  }
  const fresh=Number.isFinite(s.sampleAgeSec)&&s.sampleAgeSec>=0&&s.sampleAgeSec<=120;
  $('sample').textContent=fresh?'Фоновый замер '+s.sampleAgeSec+' с назад':'Нет свежего замера; текущие значения неизвестны.';
  const m=fresh?s:{};
  $('cpu').textContent=number(m.cpu,'%',1);$('ram').textContent=typeof m.ramFreeMb==='number'&&typeof m.ramTotalMb==='number'?Math.round(m.ramFreeMb)+' / '+Math.round(m.ramTotalMb)+' МБ':'—';
  $('rss').textContent=number(m.rssMb,'МБ');$('disk').textContent=number(m.freeMb,'МБ');$('temp').textContent=number(m.batteryTemp,'°C',1);$('battery').textContent=number(m.batteryPercent,'%');
  document.querySelectorAll('.admin').forEach(b=>{b.hidden=!admin;b.disabled=working;});
  $('start-online').hidden=!admin||s.online||s.onlineBusy;
  $('stop-online').hidden=!admin||(!s.online&&!s.onlineBusy&&!s.onlineWanted);
  document.querySelector('[data-command="RETRY_TORRENT"]').hidden=!admin||s.torrent||s.torrentWanted===false;
  document.querySelector('[data-command="RETRY_PARSER"]').hidden=!admin||s.parser||!s.parserWanted;
  visible('RESTART_ONLINE',admin&&s.online);
  visible('RESTART_PARSER',admin&&s.parser);
  visible('RESTART_TORRENT',admin&&s.torrent);
  $('settings').hidden=!admin;
  $('lan-card').hidden=!admin;
  $('drop-card').hidden=!admin;window.nodeCast?.sync(admin);
  $('drop-capacity').textContent=admin&&Number.isSafeInteger(s.dropCapacity)?
    'Доступно: '+dropSize(s.dropCapacity)+' ('+s.dropCapacity+' байт)'+(Number.isSafeInteger(s.dropLimit)&&s.dropLimit>0?' · Разрешено: '+dropSize(s.dropLimit)+' ('+s.dropLimit+' байт)':''):'Размер будет проверен на телефоне перед отправкой.';
  if(!admin){cancelLan('session');cancelDrop('session');$('drop-code').value='';$('drop-file').value='';}
  $('drop-send').disabled=!admin||working||!!lanController||!!dropController;
  $('lan-start').disabled=!!lanController||working;
  $('pulse-refresh').disabled=pulseBusy;
  $('pulse-card').hidden=!admin;if(!admin){pulse=null;$('pulse-events').textContent='';$('pulse-summary').textContent='Нажмите обновить для снимка журнала.';}
  $('boot-mode').textContent=s.autoBoot?'Включён':'Выключен';
  $('metrics-mode').textContent=s.nativeMetrics?'Rust (с резервом Java)':'Java';
  $('torrent-mode').textContent=s.nativeTorrent?'Rust (с резервом Java)':'Java';
  visible('AUTOBOOT_ON',admin&&!s.autoBoot);visible('AUTOBOOT_OFF',admin&&s.autoBoot);
  visible('METRICS_RUST_ON',admin&&!s.nativeMetrics);visible('METRICS_RUST_OFF',admin&&s.nativeMetrics);
  visible('TORRENT_RUST_ON',admin&&!s.nativeTorrent);visible('TORRENT_RUST_OFF',admin&&s.nativeTorrent);
  const guard=s.health||{}, critical=guard.critical|0, warning=guard.warning|0;
  const labels={critical:'Критическая нагрузка',warning:'Есть предупреждения',ok:'Норма',partial:'Норма по доступным датчикам',unknown:'Нет свежего замера'};
  $('guard-state').textContent=labels[guard.severity]||labels.unknown;
  $('guard-state').className=critical?'guard-critical':warning?'guard-warning':'';
  const causes=[[1,'Температура батареи'],[2,'Тепловое состояние Android'],[4,'Свободная RAM'],[8,'Свободное место'],[16,'Низкий заряд'],[32,'CPU NODE01']];
  $('guard-reasons').textContent=causes.filter(x=>(critical|warning)&x[0]).map(x=>((critical&x[0])?'Критично: ':'Внимание: ')+x[1]).join(' · ');
  $('guard-details').textContent=(guard.backend==='rust'?'Rust':guard.backend==='java'?'Java (резерв)':'Нет данных')+(guard.known>0&&guard.known!==63?' · Часть датчиков недоступна':'');
  $('guard-deferred').hidden=guard.deferred!==true;
  $('guard-mode').textContent=guard.enabled?'Защита включена':'Только предупреждения';
  visible('HEALTH_ON',admin&&!guard.enabled);visible('HEALTH_OFF',admin&&guard.enabled);
  if(guard.deferred===true)document.querySelectorAll('[data-command="START_ONLINE"],[data-command^="RETRY_"],[data-command^="RESTART_"]').forEach(b=>b.disabled=true);
  $('cpu-last').textContent=number(m.cpu,'%',1);$('rss-last').textContent=number(m.rssMb,'МБ');
  syncRemote(s);
  drawCharts(s);

}
async function post(path,body,auth=true){
  const headers={'Content-Type':'application/json'};
  if(auth)headers['X-Node01-CSRF']=csrf;
  return fetch(api+path,{method:'POST',headers,credentials:'same-origin',cache:'no-store',body:JSON.stringify(body)});
}
function schedule(){
  if(timer!==null)clearTimeout(timer);timer=null;
  if(csrf&&!document.hidden&&!lanController&&!dropController)timer=setTimeout(refresh,15000);
}
async function refresh(){
  if(fetching||document.hidden||lanController||dropController)return;
  fetching=true;$('status-retry').disabled=true;
  try{
    const response=await fetch(api+'status',{credentials:'same-origin',cache:'no-store'});
    if(response.status===401){csrf='';admin=false;last=null;show(false);return;}
    if(!response.ok)throw Error('Недоступно');
    draw(await response.json());say('');
  }catch(e){markSnapshotUnavailable();}
  finally{fetching=false;$('status-retry').disabled=false;schedule();}
}
function markSnapshotUnavailable(){
  snapshotFresh=false;last=null;
  $('connection').textContent='Нет связи';$('status-recovery').hidden=false;
  // Losing a snapshot is not a logout. Keep active transfers and their stop controls.
  if(!csrf){$('pair').hidden=true;return;}
  remoteOffer=null;releaseRemote('Нет связи с телефоном. Проверьте подключение.');
  $('headline').textContent='Состояние станции неизвестно';$('health').textContent='Нет свежего ответа от телефона.';
  for(const id of ['gateway','torrent','parser','online']){const el=$(id);el.className='value';el.textContent='Неизвестно';}
  for(const id of ['torrent-detail','parser-detail','online-detail','guard-reasons','guard-details'])$(id).textContent='';
  $('guard-state').className='';$('guard-state').textContent='Нет свежего замера';$('guard-deferred').hidden=true;
  $('sample').textContent='Текущие показатели неизвестны.';
  for(const id of ['cpu','ram','rss','disk','temp','battery','cpu-last','rss-last','boot-mode','metrics-mode','torrent-mode','guard-mode','drop-capacity'])$(id).textContent='—';
  // A hidden canvas still has a bitmap. Clear in physical pixel coordinates.
  for(const id of ['cpu-chart','rss-chart']){
    const el=$(id),ctx=el?.getContext?.('2d');if(!ctx)continue;
    ctx.save();ctx.setTransform(1,0,0,1,0,0);ctx.clearRect(0,0,el.width,el.height);ctx.restore();
  }
  $('tv-list').textContent='';$('tv-snapshot').textContent='Снимок устарел: текущая связь и профиль неизвестны.';
  document.querySelectorAll('.admin').forEach(b=>b.disabled=true);
  for(const id of ['lan-start','drop-send','pulse-refresh'])$(id).disabled=true;
  window.nodeCast?.sync(admin);window.nodeQueue?.sync(admin);
  say('Новые действия будут доступны после восстановления связи.');

}
document.querySelectorAll('[data-panel-view]').forEach(button=>button.addEventListener('click',()=>selectPanelView(button.dataset.panelView)));
$('pairform').addEventListener('submit',async e=>{
  e.preventDefault();if(working)return;working=true;
  const b=e.currentTarget.querySelector('button');b.disabled=true;
  try{
    const response=await post('pair',{code:$('code').value},false);
    if(!response.ok){say(await response.text());return;}
    $('code').value='';await refresh();
  }catch(e){say('Проверьте локальное HTTPS-соединение.');}
  finally{working=false;b.disabled=false;if(last&&snapshotFresh)draw(last);}
});
document.querySelectorAll('[data-command]').forEach(button=>button.addEventListener('click',async()=>{
  if(!snapshotFresh||!csrf||!admin||working||button.disabled)return;
  if(button.dataset.command==='STOP_ONLINE'&&!confirm('Остановить онлайн-модуль? Это может прервать воспроизведение.'))return;
  if((button.dataset.command==='RETRY_TORRENT'||button.dataset.command.startsWith('RESTART_'))&&!confirm('Перезапустить выбранный модуль? Текущий поток или поиск могут быть прерваны.'))return;
  if(button.dataset.command==='HEALTH_ON'&&!confirm('При критических ресурсах новые запуски будут отложены. Включить защиту?'))return;
  if(button.dataset.command.startsWith('AUTOBOOT_')&&!confirm('Изменить автозапуск NODE01 после перезагрузки телефона?'))return;
  working=true;document.querySelectorAll('.admin').forEach(b=>b.disabled=true);
  try{
    const response=await post('command',{command:button.dataset.command});
    if(!response.ok){say(await response.text());return;}
    say('Команда принята. Проверяем состояние…');
    await refresh();
  }catch(e){say('Команда не подтверждена. Проверьте состояние.');}
  finally{working=false;if(last&&snapshotFresh)draw(last);}
}));
function drawPulse(){
  const list=$('pulse-events');list.textContent='';
  if(!pulse)return;
  if(!pulse.available){$('pulse-summary').textContent=pulse.reason||'Нет отчёта';return;}
  const date=new Date(pulse.at);
  $('pulse-summary').textContent='Снимок '+date.toLocaleTimeString('ru-RU')+' · до 60 мин · Rust · событий '+pulse.observations+' · внимание '+pulse.warnings+' · ошибок '+pulse.errors+(pulse.sourceCut||pulse.rowsCut?' · ограниченный хвост журнала':'');
  const filter=$('pulse-filter').value;
  const events=(Array.isArray(pulse.events)?pulse.events:[]).filter(e=>filter==='all'||(filter==='issues'?e.level>0:e.category===filter)).slice(0,80);
  if(!events.length){const empty=document.createElement('p');empty.textContent='Нет подходящих наблюдений; это не подтверждает отсутствие проблем.';list.append(empty);}
  for(const event of events){
    const item=document.createElement('div');item.className='pulse-row '+(event.level===2?'pulse-error':event.level===1?'pulse-warning':'');
    const meta=document.createElement('small');meta.textContent=new Date(event.at).toLocaleTimeString('ru-RU')+' · '+(event.slot===0?'Телефон':'ТВ №'+event.slot+' · получено');
    const title=document.createElement('strong');title.textContent=event.title;
    const detail=document.createElement('p');detail.textContent=event.detail;
    item.append(meta,title,detail);list.append(item);
  }
}
$('pulse-refresh').addEventListener('click',async()=>{
  if(!snapshotFresh||!admin||!csrf||pulseBusy||dropController)return;
  pulseBusy=true;$('pulse-refresh').disabled=true;const session=csrf;
  $('pulse-summary').textContent='Читаем локальный журнал…';
  try{
    const response=await fetch(api+'pulse',{credentials:'same-origin',cache:'no-store'});
    if(!response.ok)throw Error('Unavailable');
    const result=await response.json();if(!admin||csrf!==session)return;
    pulse=result;drawPulse();
  }catch(e){if(admin&&csrf===session){pulse=null;$('pulse-events').textContent='';$('pulse-summary').textContent='Не удалось получить снимок журнала.';}}
  finally{pulseBusy=false;$('pulse-refresh').disabled=!snapshotFresh;}
});
// Browser throughputs are calculated only from bytes actually consumed to EOF.
const LAN_BYTES=8*1024*1024;
function cancelLan(reason){
  if(lanController){lanController.reason=reason;lanController.abort();}
}
$('lan-cancel').addEventListener('click',()=>cancelLan('user'));
$('lan-start').addEventListener('click',async()=>{
  if(!admin||!csrf||working||fetching||lanController||dropController||document.hidden||$('lan-start').disabled)return;
  if(typeof AbortController==='undefined'||typeof ReadableStream==='undefined'){
    $('lan-result').textContent='Этот браузер не поддерживает потоковый тест.';return;
  }
  const session=csrf,controller=new AbortController();
  lanController=controller;let reader=null,total=0,complete=false;
  $('lan-start').disabled=true;$('drop-send').disabled=true;$('lan-cancel').hidden=false;
  $('lan-result').textContent='Принимаем тестовые данные…';
  schedule();
  const started=performance.now();
  const deadline=setTimeout(()=>cancelLan('timeout'),18000);
  try{
    const response=await fetch(api+'lan-test',{method:'POST',headers:{'Content-Type':'application/json','X-Node01-CSRF':session},credentials:'same-origin',cache:'no-store',redirect:'error',signal:controller.signal,body:'{}'});
    if(response.status===503)throw Error('busy');
    if(!response.ok)throw Error('http');
    const encoding=response.headers.get('Content-Encoding');
    if(Number(response.headers.get('Content-Length'))!==LAN_BYTES||response.headers.get('Content-Type')?.split(';')[0]!=='application/octet-stream'||(encoding&&encoding!=='identity')||!response.body)throw Error('format');
    reader=response.body.getReader();
    for(;;){
      const chunk=await reader.read();
      if(chunk.done)break;
      total+=chunk.value.byteLength;
      if(total>LAN_BYTES)throw Error('oversize');
    }
    const elapsed=performance.now()-started;
    if(total!==LAN_BYTES||controller.signal.aborted||!admin||session!==csrf||!Number.isFinite(elapsed)||elapsed<=0)throw Error('incomplete');
    complete=true;
    const speed=total*8/(elapsed*1000);
    $('lan-result').textContent=speed.toFixed(1)+' Мбит/с · '+(total/1048576).toFixed(0)+' МиБ полностью за '+(elapsed/1000).toFixed(2)+' с (включая HTTPS/ответ). Замер только в домашней сети.';
  }catch(e){
    if(admin&&csrf===session){
      const reason=controller.reason;
      $('lan-result').textContent=reason==='user'||reason==='hidden'?'Тест отменён. Скорость не рассчитана.':reason==='timeout'?'Время теста истекло. Скорость не рассчитана.':e.message==='busy'?'LAN-тест уже занят или действует пауза. Повторите позже.':'Тест не завершён: получено '+total+' байт. Скорость не рассчитана.';
    }
  }finally{
    clearTimeout(deadline);
    if(!complete){controller.abort();if(reader)try{await reader.cancel();}catch(_){}}
    if(lanController===controller)lanController=null;
    $('lan-cancel').hidden=true;
    $('lan-start').disabled=!admin||!csrf||working||$('connection').textContent!=='Связь есть';
    $('drop-send').disabled=!admin||!csrf||working||$('connection').textContent!=='Связь есть';
    schedule();
  }
});
// Small preflight authorizes exact file/size before sending the File directly.
// XHR exposes browser-sent bytes without an ArrayBuffer or Base64 conversion.
// CSP connect-src 'self' keeps network requests on this local panel.
const DROP_MAX=8*1024*1024*1024,DROP_MAX_MS=2*60*60*1000;
function dropSize(n){return n>=1073741824?(n/1073741824).toFixed(2)+' ГиБ':(n/1048576).toFixed(1)+' МиБ';}
function cancelDrop(reason){if(dropController){dropController.reason=reason;dropController.abort();}}
$('drop-cancel').addEventListener('click',()=>cancelDrop('user'));
function uploadDrop(ticket,file,session,controller,timeoutMs){
  return new Promise((resolve,reject)=>{
    if(controller.signal.aborted){reject(Error('cancelled'));return;}
    const req=new XMLHttpRequest();controller.xhr=req;
    req.open('POST',api+'drop');
    req.responseType='json';req.timeout=timeoutMs+10000;
    req.setRequestHeader('Content-Type','application/octet-stream');
    req.setRequestHeader('X-Node01-CSRF',session);req.setRequestHeader('X-Node01-Drop',ticket);
    req.upload.onprogress=e=>{
      if(dropController!==controller||controller.signal.aborted)return;
      const sent=Math.max(0,Math.min(file.size,e.loaded));
      $('drop-progress').value=sent/file.size;
      $('drop-result').textContent='Отправлено '+dropSize(sent)+' / '+dropSize(file.size)+' · ожидаем подтверждение телефона';
    };
    req.onload=()=>{
      if(req.status!==200||!req.response||req.response.received!==file.size){reject(Error('unconfirmed'));return;}
      resolve(req.response);
    };
    req.onerror=()=>reject(Error('network'));req.ontimeout=()=>reject(Error('timeout'));req.onabort=()=>reject(Error('cancelled'));
    req.send(file);
  });
}
$('drop-form').addEventListener('submit',async e=>{
  e.preventDefault();
  if(!admin||!csrf||working||fetching||lanController||dropController||document.hidden||$('drop-send').disabled)return;
  const code=$('drop-code').value||'',file=$('drop-file').files?.[0];
  if(!/^[0-9]{8}$/.test(code)||!file||!Number.isSafeInteger(file.size)||file.size<16||file.size>DROP_MAX||!/^.+\.(png|jpe?g|pdf|mp4|mov|mkv|webm)$/i.test(file.name)){
    $('drop-result').textContent='Проверьте код, тип и размер файла (до 8 ГиБ по свободному месту).';return;
  }
  if(typeof AbortController==='undefined'||typeof XMLHttpRequest==='undefined'){
    $('drop-result').textContent='Этот браузер не поддерживает контролируемую передачу.';return;
  }
  const session=csrf,prep=new AbortController(),controller={signal:prep.signal,xhr:null,reason:'',abort(){prep.abort();if(this.xhr)this.xhr.abort();}};
  dropController=controller;working=true;
  $('drop-code').value='';$('drop-file').value='';$('drop-send').disabled=true;$('lan-start').disabled=true;
  $('drop-code').disabled=true;$('drop-file').disabled=true;document.querySelectorAll('.admin').forEach(b=>b.disabled=true);
  $('drop-progress').hidden=false;$('drop-progress').value=0;$('drop-cancel').hidden=false;
  $('drop-result').textContent='Проверяем разрешение и место на телефоне…';schedule();
  const timer=setTimeout(()=>cancelDrop('timeout'),15000);
  let prepared=false;
  try{
    const response=await fetch(api+'drop/prepare',{method:'POST',headers:{'Content-Type':'application/json','X-Node01-CSRF':session,
      'X-Node01-Drop':code,'X-Node01-Name':encodeURIComponent(file.name),'X-Node01-Size':String(file.size)},
      credentials:'same-origin',cache:'no-store',redirect:'error',signal:controller.signal,body:'{}'});
    if(!response.ok){
      // Server errors are short, same-origin messages. Do not show arbitrary body markup.
      const detail=(await response.text()).slice(0,180);
      $('drop-result').textContent=detail||'Телефон не разрешил передачу.';
      return;
    }
    const plan=await response.json();
    if(!/^[A-Za-z0-9_-]{43}$/.test(plan.ticket)||!Number.isSafeInteger(plan.timeoutMs)||plan.timeoutMs<=0||plan.timeoutMs>DROP_MAX_MS||controller.signal.aborted||!admin||csrf!==session)
      throw Error('unconfirmed');
    clearTimeout(timer);prepared=true;
    $('drop-result').textContent='Разрешение подтверждено · отправляем '+dropSize(file.size)+'…';
    await uploadDrop(plan.ticket,file,session,controller,plan.timeoutMs);
    if(controller.signal.aborted||!admin||csrf!==session)throw Error('unconfirmed');
    $('drop-progress').value=1;
    $('drop-result').textContent='Файл принят полностью. Откройте NODE Drop на телефоне для передачи или удаления.';
  }catch(error){
    if(admin&&csrf===session)$('drop-result').textContent=controller.signal.aborted?'Передача отменена. Если файл уже успел сохраниться, он будет виден на телефоне.':prepared?'Приём не подтверждён. Проверьте состояние NODE Drop на телефоне; для повтора создайте новый код.':'Подготовка не подтверждена. Проверьте связь и разрешение на телефоне.';
  }finally{
    clearTimeout(timer);if(dropController===controller)dropController=null;
    working=false;$('drop-cancel').hidden=true;$('drop-progress').hidden=true;$('drop-code').disabled=false;$('drop-file').disabled=false;
    if(last&&snapshotFresh)draw(last);
    const available=admin&&!!csrf&&snapshotFresh;
    $('drop-send').disabled=!available;$('lan-start').disabled=!available;schedule();
  }
});
$('pulse-filter').addEventListener('change',drawPulse);
$('status-retry').addEventListener('click',refresh);
$('refresh').addEventListener('click',refresh);
$('logs').addEventListener('click',()=>{if(admin&&csrf&&!$('logs').disabled)window.location.assign(api+'logs');});
$('logout').addEventListener('click',async()=>{
  if(!csrf||working)return;
  releaseRemote('');cancelLan('session');cancelDrop('session');
  try{const response=await post('logout',{});if(!response.ok){say(await response.text());return;}csrf='';admin=false;last=null;show(false);schedule();say('Доступ отозван.');}
  catch(e){say('Не удалось подтвердить выход.');}
});
document.addEventListener('visibilitychange',()=>{if(document.hidden){releaseRemote('Пульт закрыт в фоне.');cancelLan('hidden');schedule();}else refresh();});

// Browser remote: explicit lease, no key repeat, no optimistic command success.
// The keypad is never recreated by the ordinary 15s dashboard refresh.
let remoteOffer=null,remoteLease=null,remoteGeneration=0,remotePending=false,remoteLabel='',remoteHelp='Ожидаем состояние телевизоров.';
const remoteKeys=Array.from(document.querySelectorAll('[data-key]'));
function remotePaint(){
  const connected=admin&&!!csrf&&snapshotFresh;
  $('remote-card').hidden=!admin;
  $('remote-pad').hidden=!remoteLease;
  $('remote-close').hidden=!remoteLease;
  $('remote-setup').hidden=!!remoteLease;
  $('remote-open').disabled=!connected||!remoteOffer||remotePending;
  $('remote-open').hidden=!remoteOffer;
  $('remote-refresh').hidden=!!remoteOffer;
  $('remote-help').textContent=remoteOffer?'Управление выбранным на телефоне телевизором.':remoteHelp;
  $('remote-tv').textContent=connected?(remoteLease?.name||remoteOffer?.name||(remoteLabel?'Выбран: '+remoteLabel:'Телевизор не выбран')):'Текущий ТВ неизвестен';
  remoteKeys.forEach(b=>b.disabled=!connected||!remoteLease||remotePending);
}
function remoteCloseRequest(lease,access){
  if(!lease||!access||!admin||access!==csrf)return;
  // Best effort release; server independently expires leases and revokes browser access.
  fetch(api+'remote-close',{method:'POST',headers:{'Content-Type':'application/json','X-Node01-CSRF':access},credentials:'same-origin',cache:'no-store',redirect:'error',keepalive:true,body:JSON.stringify({session:lease.session})}).catch(()=>{});
}
function releaseRemote(reason){
  const old=remoteLease;remoteLease=null;remotePending=false;remoteGeneration++;
  remoteCloseRequest(old,csrf);
  if(reason)$('remote-result').textContent=reason;
  remotePaint();
}
function syncRemote(s){
  const offer=admin&&s.remote?.ready===true&&typeof s.remote.revision==='string'&&typeof s.remote.name==='string'?s.remote:null;
  if(remoteOffer?.revision!==offer?.revision&&(remoteLease||remotePending))releaseRemote('Выбранный ТВ или связь изменились. Откройте пульт заново.');
  remoteOffer=offer;
  const tvs=Array.isArray(s.tvs)?s.tvs:[],selected=tvs.find(tv=>tv.selected===true);
  remoteLabel=typeof selected?.name==='string'?selected.name:'';
  remoteHelp=!tvs.length?'Добавьте телевизор в NODE01 на телефоне.':!selected?'Выберите ТВ в NODE01 на телефоне.':!selected.linked?'Подключите выбранный ТВ в приложении NODE01.':'Откройте NODE01 на выбранном ТВ и проверьте связь.';
  remotePaint();
}
async function remoteRequest(path,body,access){
  const controller=new AbortController(),deadline=setTimeout(()=>controller.abort(),11000);
  try{
    const response=await fetch(api+path,{method:'POST',headers:{'Content-Type':'application/json','X-Node01-CSRF':access},credentials:'same-origin',cache:'no-store',redirect:'error',signal:controller.signal,body:JSON.stringify(body)});
    let data={};try{data=await response.json();}catch(_){}
    if(!response.ok){const error=Error(typeof data.reason==='string'?data.reason.slice(0,180):'Команда не подтверждена.');error.status=response.status;throw error;}
    return data;
  }finally{clearTimeout(deadline);}
}
$('remote-refresh').addEventListener('click',refresh);
$('remote-open').addEventListener('click',async()=>{
  if(!admin||!csrf||!remoteOffer||remoteLease||remotePending||panelView!=='television'||document.hidden||$('remote-open').disabled)return;
  const offer=remoteOffer,access=csrf,generation=++remoteGeneration;
  remotePending=true;remotePaint();$('remote-result').textContent='Открываем пульт…';
  try{
    const data=await remoteRequest('remote-open',{revision:offer.revision},access);
    if(!/^[0-9a-f-]{36}$/.test(data.session)||data.next!==1||data.name!==offer.name)throw Error('Телевизор не подтверждён.');
    if(generation!==remoteGeneration||csrf!==access||!admin||panelView!=='television'||document.hidden){remoteCloseRequest(data,access);return;}
    remoteLease={session:data.session,name:data.name,next:1};
    $('remote-result').textContent='Первая кнопка подключит ADB. Повтор автоматически не отправляется.';
  }catch(e){if(generation===remoteGeneration){$('remote-result').textContent=e.message||'Пульт не открыт.';if(e.status===409){remoteOffer=null;remoteHelp='Выбор или связь изменились. Проверьте связь.';}}}
  finally{if(generation===remoteGeneration){remotePending=false;remotePaint();}}
});
$('remote-close').addEventListener('click',()=>releaseRemote('Пульт закрыт.'));
remoteKeys.forEach(button=>button.addEventListener('click',async()=>{
  if(!remoteLease||remotePending||button.disabled||!admin||!csrf||panelView!=='television'||document.hidden)return;
  const lease=remoteLease,access=csrf,generation=remoteGeneration,sequence=lease.next;
  remotePending=true;remotePaint();
  $('remote-result').textContent='Отправляем команду…';
  try{
    const data=await remoteRequest('remote-key',{session:lease.session,seq:sequence,key:button.dataset.key},access);
    if(data.sent!==true||data.next!==sequence+1)throw Error('Ответ не подтверждён.');
    if(generation!==remoteGeneration||csrf!==access||remoteLease!==lease)return;
    lease.next=data.next;
    $('remote-result').textContent='Команда принята ТВ'+(Number.isFinite(data.elapsedMs)&&data.elapsedMs>=0?' · '+Math.round(data.elapsedMs)+' мс':'')+'. Действие на экране не измеряется.';
  }catch(e){
    if(generation===remoteGeneration){releaseRemote('Команда не подтверждена. Повтор не отправлен. Откройте пульт снова.');}
  }finally{if(generation===remoteGeneration){remotePending=false;remotePaint();}}
}));
refresh();
