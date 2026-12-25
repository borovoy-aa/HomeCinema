// Runs bundled browser handler; no full-size file allocated, real File object passed to transport.
'use strict';
const assert=require('node:assert/strict'),fs=require('node:fs'),vm=require('node:vm');
const nodes=new Map();
function el(id){
  if(!nodes.has(id))nodes.set(id,{hidden:false,disabled:false,textContent:'',value:'',files:[],handlers:{},
    addEventListener(type,handler){this.handlers[type]=handler;},querySelector(){return el('button');}});
  return nodes.get(id);
}
const doc={hidden:false,getElementById:el,querySelectorAll:()=>[],addEventListener(){}};
let sent=0,preflights=0,mode='ok',file;
const token='x'.repeat(43);
class XHR{
  constructor(){this.upload={};this.headers={};}
  open(method,path){assert.equal(method,'POST');assert.ok(path.endsWith('/drop'));}
  setRequestHeader(k,v){this.headers[k]=v;}
  send(body){
    assert.equal(body,file,'File must be passed directly, no buffer conversion');
    assert.equal(this.headers['Content-Type'],'application/octet-stream');
    assert.equal(this.headers['X-Node01-Drop'],token);assert.equal(this.headers['X-Node01-CSRF'],'fixture');
    assert.equal(this.timeout,7210000);sent++;
    this.upload.onprogress({loaded:body.size/2});
    if(mode==='wait')return;
    this.status=200;this.response={received:mode==='partial'?body.size-1:body.size};
    this.onload();
  }
  abort(){this.onabort?.();}
}
const ctx=vm.createContext({document:doc,window:{},AbortController,XMLHttpRequest:XHR,ReadableStream,Response,
  setTimeout:()=>1,clearTimeout:()=>{},performance:{now:()=>10},
  fetch:async(url,opt)=>{
    if(url.endsWith('status'))return new Response('',{status:401});
    assert.ok(url.endsWith('drop/prepare'));assert.equal(opt.body,'{}');assert.equal(opt.method,'POST');
    assert.equal(opt.headers['Content-Type'],'application/json');
    assert.equal(opt.headers['X-Node01-Drop'],'12345678');assert.equal(opt.headers['X-Node01-CSRF'],'fixture');
    assert.equal(opt.headers['X-Node01-Name'],encodeURIComponent(file.name));
    assert.equal(opt.headers['X-Node01-Size'],String(file.size));assert.equal(opt.redirect,'error');preflights++;
    if(mode==='denied')return new Response('Лимит телефона',{status:400});
    return new Response(JSON.stringify({ticket:token,timeoutMs:7200000}),{status:200});
  }
});
vm.runInContext(fs.readFileSync('android/app/src/main/assets/panel/app.js','utf8'),ctx);
(async()=>{
  await new Promise(resolve=>setImmediate(resolve));
  assert.equal(sent,0);assert.equal(preflights,0);
  const start=()=>el('drop-form').handlers.submit({preventDefault(){}});
  const choose=(name='Тест.png',size=3*1024*1024*1024)=>{
    file={name,size};el('drop-file').files=[file];el('drop-code').value='12345678';el('drop-send').disabled=false;
  };
  vm.runInContext("admin=false;csrf='fixture';fetching=false;",ctx);
  choose();await start();assert.equal(sent,0);
  vm.runInContext("admin=true;csrf='fixture';fetching=false;",ctx);el('connection').textContent='Связь есть';
  choose('payload.apk');await start();assert.equal(sent,0);
  choose('big.png',8*1024*1024*1024+1);await start();assert.equal(sent,0);assert.equal(preflights,0);
  mode='denied';choose();await start();assert.equal(preflights,1);assert.equal(sent,0);assert.match(el('drop-result').textContent,/Лимит телефона/);
  mode='ok';choose();await start();assert.equal(sent,1);assert.match(el('drop-result').textContent,/Файл принят полностью/);
  assert.equal(el('drop-code').value,'');
  mode='partial';choose();await start();assert.equal(sent,2);assert.match(el('drop-result').textContent,/Приём не подтверждён/);
  mode='wait';choose();const pending=start();
  await new Promise(resolve=>setImmediate(resolve));assert.equal(sent,3);
  assert.match(el('drop-result').textContent,/Отправлено 1.50 ГиБ/);
  await start();assert.equal(sent,3,'no concurrent upload');
  el('drop-cancel').handlers.click();await pending;
  assert.match(el('drop-result').textContent,/Передача отменена/);assert.equal(el('drop-cancel').hidden,true);
  console.log('NODE Drop browser large: >2 GiB without allocation, preflight denial before data, progress, exact confirmation, cancel and duplicate denial');
})().catch(e=>{console.error(e);process.exitCode=1;});
