// Runs the bundled browser handler (DOM and HTTPS transport mocked).
'use strict';
const assert=require('node:assert/strict'),fs=require('node:fs'),vm=require('node:vm');
const nodes=new Map();
function el(id){
  if(!nodes.has(id))nodes.set(id,{hidden:false,disabled:false,textContent:'',value:'',files:[],handlers:{},
    addEventListener(type,handler){this.handlers[type]=handler;},querySelector(){return el('button');}});
  return nodes.get(id);
}
const events={};
const doc={hidden:false,getElementById:el,querySelectorAll:()=>[],addEventListener(type,handler){events[type]=handler;}};
let sent=0,mode='ok',file;
const ctx=vm.createContext({document:doc,window:{},AbortController,ReadableStream,Response,
  setTimeout:()=>1,clearTimeout:()=>{},performance:{now:()=>10},
  fetch:async(url,opt)=>{
    if(url.endsWith('status'))return new Response('',{status:401});
    assert.ok(url.endsWith('drop'));assert.equal(opt.method,'POST');
    assert.equal(opt.body,file,'must pass File directly, no full-buffer conversion');
    assert.equal(opt.headers['Content-Type'],'application/octet-stream');
    assert.equal(opt.headers['X-Node01-Drop'],'12345678');assert.equal(opt.headers['X-Node01-CSRF'],'fixture');
    assert.equal(opt.headers['X-Node01-Name'],encodeURIComponent(file.name));
    assert.equal(opt.cache,'no-store');assert.equal(opt.redirect,'error');sent++;
    if(mode==='wait')return new Promise((_,reject)=>opt.signal.addEventListener('abort',()=>reject(Error('cancelled')),{once:true}));
    return new Response(JSON.stringify({received:mode==='partial'?file.size-1:file.size}),{status:200});
  }
});
vm.runInContext(fs.readFileSync('android/app/src/main/assets/panel/app.js','utf8'),ctx);
(async()=>{
  await new Promise(resolve=>setImmediate(resolve));
  assert.equal(sent,0,'opening panel must not upload');
  const start=()=>el('drop-form').handlers.submit({preventDefault(){}});
  const choose=(name='Тест.png',size=2000000)=>{
    file={name,size};el('drop-file').files=[file];el('drop-code').value='12345678';el('drop-send').disabled=false;
  };
  vm.runInContext("admin=false;csrf='fixture';fetching=false;",ctx);
  choose();await start();assert.equal(sent,0);
  vm.runInContext("admin=true;csrf='fixture';fetching=false;",ctx);el('connection').textContent='Связь есть';
  choose('payload.apk');await start();assert.equal(sent,0);
  choose('big.png',64*1024*1024+1);await start();assert.equal(sent,0);
  choose();await start();assert.equal(sent,1);assert.match(el('drop-result').textContent,/Файл принят полностью/);
  assert.equal(el('drop-code').value,'');
  mode='partial';choose();await start();assert.equal(sent,2);assert.match(el('drop-result').textContent,/Приём не подтверждён/);
  mode='wait';choose();const pending=start();assert.equal(sent,3);
  await start();assert.equal(sent,3,'no concurrent upload');
  el('drop-cancel').handlers.click();await pending;
  assert.match(el('drop-result').textContent,/Передача отменена/);
  assert.equal(el('drop-cancel').hidden,true);
  console.log('NODE Drop browser: explicit admin action, no buffer conversion, exact confirmation, cancel and duplicate denial');
})().catch(e=>{console.error(e);process.exitCode=1;});
