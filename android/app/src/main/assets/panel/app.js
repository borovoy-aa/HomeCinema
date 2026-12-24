'use strict';
const $=id=>document.getElementById(id);
let csrf='', admin=false, timer=null, fetching=false, working=false, last=null;
const api='/panel/api/';
function say(value){$('message').textContent=value||'';}
function show(active){$('pair').hidden=active;$('dashboard').hidden=!active;$('connection').textContent=active?'Связь есть':'Подключение';}
function status(id,ready,busy=false){const el=$(id);el.textContent=busy?'Подготовка':ready?'Готов':'Не готов';el.className='value '+(busy?'warn':ready?'good':'');}
function number(value,suffix,digits=0){return typeof value==='number'&&Number.isFinite(value)?value.toFixed(digits)+' '+suffix:'—';}
function draw(s){
  csrf=s.csrf;admin=s.admin===true;last=s;show(true);
  $('role').textContent=admin?'Управление':'Только просмотр';
  $('headline').textContent=s.gateway?'Станция в сети':'Ожидаем сервисы';
  $('health').textContent='ТВ недавно ответили: '+s.freshTvs+' / '+s.linkedTvs;
  status('gateway',s.gateway);status('torrent',s.torrent);status('parser',s.parser);status('online',s.online,s.onlineBusy&&!s.online);
  const tvs=Array.isArray(s.tvs)?s.tvs:[];
  const list=$('tv-list');list.textContent='';
  if(!tvs.length){const empty=document.createElement('p');empty.textContent='Нет сохранённых ТВ';list.append(empty);}
  for(const tv of tvs){
    const row=document.createElement('div');row.className='tv-row';
    const name=document.createElement('strong');name.textContent=tv.name;
    const state=document.createElement('span');state.textContent=tv.recent?'Ответил недавно':tv.linked?'Нет свежего ответа':'Не привязан';
    row.append(name,state);
    if(typeof tv.lanMbps==='number'){const speed=document.createElement('small');speed.textContent='Последний тест: '+number(tv.lanMbps,'Мбит/с',1);row.append(speed);}
    list.append(row);
  }
  $('sample').textContent=typeof s.sampleAgeSec==='number'?'Последний фоновый замер '+s.sampleAgeSec+' с назад':'Нет свежего измерения';
  $('cpu').textContent=number(s.cpu,'%');$('ram').textContent=typeof s.ramFreeMb==='number'&&typeof s.ramTotalMb==='number'?Math.round(s.ramFreeMb)+' / '+Math.round(s.ramTotalMb)+' МБ':'—';
  $('rss').textContent=number(s.rssMb,'МБ');$('disk').textContent=number(s.freeMb,'МБ');$('temp').textContent=number(s.batteryTemp,'°C',1);$('battery').textContent=number(s.batteryPercent,'%');
  document.querySelectorAll('.admin').forEach(b=>{b.hidden=!admin;b.disabled=working;});
  $('start-online').hidden=!admin||s.online||s.onlineBusy;
  $('stop-online').hidden=!admin||(!s.online&&!s.onlineBusy&&!s.onlineWanted);
  document.querySelector('[data-command="RETRY_TORRENT"]').hidden=!admin||s.torrent;
  document.querySelector('[data-command="RETRY_PARSER"]').hidden=!admin||s.parser||!s.parserWanted;
}
async function post(path,body,auth=true){
  const headers={'Content-Type':'application/json'};
  if(auth)headers['X-Node01-CSRF']=csrf;
  return fetch(api+path,{method:'POST',headers,credentials:'same-origin',cache:'no-store',body:JSON.stringify(body)});
}
function schedule(){
  if(timer!==null)clearTimeout(timer);timer=null;
  if(csrf&&!document.hidden)timer=setTimeout(refresh,15000);
}
async function refresh(){
  if(fetching||document.hidden)return;
  fetching=true;
  try{
    const response=await fetch(api+'status',{credentials:'same-origin',cache:'no-store'});
    if(response.status===401){csrf='';admin=false;last=null;show(false);return;}
    if(!response.ok)throw Error('Недоступно');
    draw(await response.json());say('');
  }catch(e){$('connection').textContent='Нет связи';say('Не удалось обновить состояние. Последние показатели не являются текущими.');document.querySelectorAll('.admin').forEach(b=>b.disabled=true);}
  finally{fetching=false;schedule();}
}
$('pairform').addEventListener('submit',async e=>{
  e.preventDefault();if(working)return;working=true;
  const b=e.currentTarget.querySelector('button');b.disabled=true;
  try{
    const response=await post('pair',{code:$('code').value},false);
    if(!response.ok){say(await response.text());return;}
    $('code').value='';await refresh();
  }catch(e){say('Проверьте локальное HTTPS-соединение.');}
  finally{working=false;b.disabled=false;if(last&&$('connection').textContent==='Связь есть')draw(last);}
});
document.querySelectorAll('[data-command]').forEach(button=>button.addEventListener('click',async()=>{
  if(!csrf||!admin||working||button.disabled)return;
  if(button.dataset.command==='STOP_ONLINE'&&!confirm('Остановить онлайн-модуль? Это может прервать воспроизведение.'))return;
  if(button.dataset.command==='RETRY_TORRENT'&&!confirm('Повторить запуск TorrServer? Текущий поток может быть прерван.'))return;
  working=true;document.querySelectorAll('.admin').forEach(b=>b.disabled=true);
  try{
    const response=await post('command',{command:button.dataset.command});
    if(!response.ok){say(await response.text());return;}
    say('Команда принята. Проверяем состояние…');
    await refresh();
  }catch(e){say('Команда не подтверждена. Проверьте состояние.');}
  finally{working=false;if(last&&$('connection').textContent==='Связь есть')draw(last);}
}));
$('refresh').addEventListener('click',refresh);
$('logout').addEventListener('click',async()=>{
  if(!csrf||working)return;
  try{const response=await post('logout',{});if(!response.ok){say(await response.text());return;}csrf='';admin=false;last=null;show(false);schedule();say('Доступ отозван.');}
  catch(e){say('Не удалось подтвердить выход.');}
});
document.addEventListener('visibilitychange',()=>{if(document.hidden)schedule();else refresh();});
refresh();
