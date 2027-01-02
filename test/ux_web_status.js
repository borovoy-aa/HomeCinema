// Controlled DOM/HTTP fixture for the three bundled production modules. No devices or sockets.
'use strict';
const fs=require('node:fs'),path=require('node:path'),vm=require('node:vm'),a=require('node:assert/strict'),test=require('node:test');
const dir=path.join(__dirname,'../android/app/src/main/assets/panel');
const source=name=>fs.readFileSync(path.join(dir,name),'utf8');
const html=source('index.html'),js=['app.js','cast.js','queue.js'].map(source).join('\n');
const tick=()=>new Promise(setImmediate);
function fixture(status=200,admin=true){
 const els=new Map(),requests=[],timers=new Map();let num=0,calls=0,wait=null;
 const cfg={status,admin,createStatus:200};
 function E(id){
  if(els.has(id))return els.get(id);
  const tag=html.match(new RegExp('<[^>]*\\bid="'+id+'"[^>]*>'))?.[0]||'';
  const n={id,hidden:/\bhidden\b/.test(tag),disabled:/\bdisabled\b/.test(tag),handlers:{},textContent:'',className:'',dataset:{},files:[],value:'',append(){},addEventListener(t,h){this.handlers[t]=h;},setAttribute(){},clientWidth:0,pause(){},load(){},removeAttribute(){}};els.set(id,n);return n;
 }
 const admins=Array.from(html.matchAll(/<[^>]+class="[^"]*\badmin\b[^"]*"[^>]*>/g),([tag],i)=>E(tag.match(/id="([^"]+)"/)?.[1]??'admin'+i));
 const doc={hidden:false,getElementById:E,createElement:t=>E('_'+t),querySelector:E,querySelectorAll:s=>s==='.admin'?admins:[],addEventListener(){}};
 const ctx=vm.createContext({document:doc,window:{addEventListener(){}},setTimeout:(fn,ms)=>{timers.set(++num,{fn,ms});return num;},clearTimeout:id=>timers.delete(id),AbortController,Response,Blob,File:require('node:buffer').File,fetch:async(url,opts)=>{
  const route=url.split('/').pop(),method=opts.method||'GET';requests.push({route,method});
  if(route==='status'){calls++;if(wait)await wait;return new Response(cfg.status===200?JSON.stringify({csrf:'fixture',admin:cfg.admin,gateway:true,torrent:true,parser:true,health:{severity:'ok'},tvs:[],freshTvs:0,linkedTvs:0,history:[{ageSec:60,cpu:4,rssMb:300},{ageSec:12,cpu:8,rssMb:310}]}):'unavailable',{status:cfg.status});}
  a.equal(opts.headers['x-node01-csrf']??opts.headers['X-Node01-CSRF'],'fixture');
  if(route==='queue-request')return new Response(JSON.stringify({id:'queue1',approved:true,items:[{index:0,name:'clip.mp4',bytes:30,status:'ready'}]}));
  if(route==='queue-cancel')return new Response(JSON.stringify({id:'queue1',approved:true,items:[]}));
  if(route==='cast-create')return new Response(JSON.stringify({code:'12345678'}),{status:cfg.createStatus});
  return new Response('{}');
 }});
 vm.runInContext(js,ctx);
 return {E,cfg,timers,requests,run:s=>vm.runInContext(s,ctx),get calls(){return calls;},click:id=>E(id).handlers.click(),hold(){let done;wait=new Promise(resolve=>{done=resolve});return ()=>{wait=null;done()};}};
}
for(const role of [false,true])test('First 503, one manual retry, no anonymous poll: '+role,async()=>{
 const t=fixture(503,role);await tick();a.equal(t.calls,1);a.equal(t.timers.size,0);a.match(html,/id="status-retry"/);a.equal(t.E('status-recovery').hidden,false);a.equal(t.E('pair').hidden,true);
 const resume=t.hold();t.cfg.status=200;const p=t.click('status-retry');t.click('status-retry');a.equal(t.calls,2);resume();await p;await tick();
 a.equal(t.E('status-recovery').hidden,true);a.equal(t.E('dashboard').hidden,false);a.deepEqual([...t.timers.values()].map(x=>x.ms),[15000]);a.equal(t.requests.filter(x=>x.method==='POST').length,0);
});
for(const role of [false,true])test('Stale and recovery do not show earlier health as current: '+role,async()=>{
 const t=fixture(200,role);await tick();t.run("selectPanelView('files')");t.cfg.status=503;await t.run('refresh()');
 a.equal(t.E('connection').textContent,'Нет связи');a.notEqual(t.E('headline').textContent,'Станция в сети');a.notEqual(t.E('gateway').className,'value good');a.notEqual(t.E('guard-state').textContent,'Норма');a.equal(t.E('status-recovery').hidden,false);
 a.equal(t.run('csrf'),'fixture');a.equal(t.run('admin'),role);a.deepEqual([...t.timers.values()].map(x=>x.ms),[15000]);
 t.cfg.status=200;await t.run('refresh()');a.equal(t.E('dashboard').dataset.view,'files');a.equal(t.E('gateway').textContent,'Готов');a.equal(t.E('status-recovery').hidden,true);
 t.cfg.status=401;await t.run('refresh()');a.equal(t.run('csrf'),'');a.equal(t.E('pair').hidden,false);a.equal(t.E('dashboard').hidden,true);a.equal(t.timers.size,0);a.equal(t.requests.filter(x=>x.method==='POST').length,0);
});
test('Stale admin cannot start/join a cast; generic rejection does not claim another stream',async()=>{
 const t=fixture();await tick();t.cfg.status=503;await t.run('refresh()');a.equal(t.E('cast-create').disabled,true);a.equal(t.E('cast-join').disabled,true);await t.click('cast-create');await t.E('cast-join-form').handlers.submit({preventDefault(){}});a.equal(t.requests.filter(x=>x.method==='POST').length,0);
 t.cfg.status=200;await t.run('refresh()');a.equal(t.E('cast-create').disabled,false);t.cfg.createStatus=503;await t.click('cast-create');a.doesNotMatch(t.E('cast-result').textContent,/предыдущую трансляцию/);
});
test('Stale snapshot leaves live receiver intact and local stop available, even after reset',async()=>{
 const t=fixture();await tick();await t.click('cast-create');a.equal(t.E('cast-stop').hidden,false);t.cfg.status=503;await t.run('refresh()');a.equal(t.E('cast-stop').hidden,false);
 a.deepEqual(t.requests.filter(x=>x.method==='POST').map(x=>x.route),['cast-create']);await t.click('cast-stop');a.equal(t.E('cast-stop').hidden,true);a.equal(t.E('cast-create').disabled,true);a.deepEqual(t.requests.filter(x=>x.method==='POST').map(x=>x.route),['cast-create','cast-stop']);
});
test('Task pages do not lead with the monitor hero; reader TV starts with TV information before access hint',()=>{
 a.match(html,/<div[^>]+class="card hero"[^>]*data-views="monitor"/);
 a.ok(html.indexOf('id="tv-overview"')<html.indexOf('class="card tv-reader-note"'));
});

test('Loss of status does not remove explicit cancellation of an approved queue',async()=>{
 const t=fixture();await tick();t.E('queue-files').files=[{name:'clip.mp4',size:30}];await t.E('queue-request').onclick();a.equal(t.E('queue-start').disabled,false);
 t.cfg.status=503;await t.run('refresh()');a.equal(t.E('queue-cancel').disabled,false);a.equal(t.E('queue-start').disabled,true);await t.E('queue-start').onclick();await t.E('queue-cancel').onclick();a.deepEqual(t.requests.filter(x=>x.method==='POST').map(x=>x.route),['queue-request','queue-cancel']);
});
test('Authoritative 401 clears receiver locally; no write with the revoked token',async()=>{
 const t=fixture();await tick();await t.click('cast-create');t.cfg.status=401;await t.run('refresh()');a.equal(t.E('cast-stop').hidden,true);a.equal(t.E('pair').hidden,false);a.deepEqual(t.requests.filter(x=>x.method==='POST').map(x=>x.route),['cast-create']);
});

test('History drawn then hidden is cleared on a stale response, without new requests',async()=>{
 const t=fixture();await tick();const ids=['cpu-chart','rss-chart'],bitmaps=[];
 for(const id of ids){
   const canvas=t.E(id),bitmap={drawn:false,clears:0};bitmaps.push(bitmap);canvas.clientWidth=200;
   const context={scale(){},save(){},setTransform(){},restore(){},beginPath(){},moveTo(){},lineTo(){},arc(){},fill(){bitmap.drawn=true;},stroke(){bitmap.drawn=true;},clearRect(x,y,width,height){a.ok(width>0&&height>0);bitmap.drawn=false;bitmap.clears++;}};
   canvas.getContext=()=>context;
 }
 t.run("selectPanelView('monitor')");
 a.equal(bitmaps.filter(b=>b.drawn).length,2,'Both real chart routines rendered');
 t.run("selectPanelView('files')");ids.forEach(id=>{t.E(id).clientWidth=0;});
 const before=t.calls;t.cfg.status=503;await t.run('refresh()');
 ids.forEach(id=>{t.E(id).clientWidth=200;});t.run("selectPanelView('monitor')");
 a.equal(bitmaps.filter(b=>!b.drawn).length,2,'Both hidden bitmaps cleared before returning');
 a.equal(t.calls,before+1);a.equal(t.requests.filter(x=>x.method==='POST').length,0);
 a.deepEqual([...t.timers.values()].map(x=>x.ms),[15000]);
});
