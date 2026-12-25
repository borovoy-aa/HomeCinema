// Executes the real bundled app.js event handler, with only browser APIs/DOM mocked.
'use strict';
const assert=require('node:assert/strict'),fs=require('node:fs'),vm=require('node:vm');
const nodes=new Map();
function el(id){
  if(!nodes.has(id))nodes.set(id,{hidden:false,disabled:false,textContent:'',handlers:{},
    addEventListener(type,handler){this.handlers[type]=handler;},
    querySelector(){return el('button');}});
  return nodes.get(id);
}
const events={};
const doc={hidden:false,getElementById:el,querySelectorAll:()=>[],
  addEventListener(type,handler){events[type]=handler;}};
let sent=0,mode='status',clock=0;
const expected=8*1024*1024;
const context=vm.createContext({document:doc,window:{},AbortController,ReadableStream,Response,
  setTimeout:()=>1,clearTimeout:()=>{},performance:{now:()=>clock+=100},
  fetch:async(url,opt)=>{
    if(url.endsWith('status'))return new Response('',{status:401});
    assert.ok(url.endsWith('lan-test'));
    assert.equal(opt.method,'POST');assert.equal(opt.body,'{}');
    assert.equal(opt.headers['X-Node01-CSRF'],'fixture');
    assert.equal(opt.cache,'no-store');sent++;
    if(mode==='wait')return new Promise((_,reject)=>opt.signal.addEventListener('abort',()=>reject(Error('aborted')),{once:true}));
    let remaining=mode==='partial'?expected-1:expected;
    const body=new ReadableStream({pull(controller){
      if(remaining===0){controller.close();return;}
      const n=Math.min(32768,remaining);remaining-=n;controller.enqueue(new Uint8Array(n));
    }});
    return new Response(body,{status:200,headers:{'Content-Length':String(expected),'Content-Type':'application/octet-stream','Content-Encoding':'identity'}});
  }
});
vm.runInContext(fs.readFileSync('android/app/src/main/assets/panel/app.js','utf8'),context);
(async()=>{
  await new Promise(resolve=>setImmediate(resolve));
  assert.equal(sent,0,'opening panel must not test');
  const start=async()=>el('lan-start').handlers.click();
  // Initial status says unpaired. Read-only cannot trigger.
  vm.runInContext("admin=false;csrf='fixture';fetching=false;",context);
  await start();assert.equal(sent,0);
  vm.runInContext("admin=true;csrf='fixture';fetching=false;",context);
  el('connection').textContent='Связь есть';el('lan-start').disabled=false;
  mode='full';await start();assert.equal(sent,1);
  assert.match(el('lan-result').textContent,/Мбит\/с.*8 МиБ полностью/);
  mode='partial';await start();assert.equal(sent,2);
  assert.match(el('lan-result').textContent,/Скорость не рассчитана/);
  assert.doesNotMatch(el('lan-result').textContent,/Мбит\/с/);
  mode='wait';const pending=start();assert.equal(sent,3);
  await start();assert.equal(sent,3,'concurrent click starts duplicate');
  el('lan-cancel').handlers.click();await pending;
  assert.match(el('lan-result').textContent,/Тест отменён/);
  assert.doesNotMatch(el('lan-result').textContent,/Мбит\/с/);
  assert.equal(el('lan-cancel').hidden,true);
  console.log('Panel LAN client: actual handler, exact EOF, partial/cancel without speed, no background or read-only request');
})().catch(e=>{console.error(e);process.exitCode=1;});
