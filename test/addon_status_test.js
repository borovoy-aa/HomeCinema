// Deterministic local fixture for managed add-on load states. No network.
const assert=require('node:assert/strict'), vm=require('node:vm'), fs=require('node:fs');
const source=fs.readFileSync('tv/src/main/assets/bridge.js','utf8');
function fixture(cases){
  let sequence=0, now=0, timers=new Map(), listeners=new Map(), storage=new Map(), removed=0;
  const context={
    Date:{now:()=>now}, performance:{now:()=>now}, location:{origin:'http://localhost'},
    setTimeout(fn,ms){const k=++sequence;timers.set(k,{fn,at:now+ms});return k;},
    clearTimeout(k){timers.delete(k);},
    hcProfile:{rev:7,plugins:cases.map(()=>({}))},
    localStorage:{setItem:(k,v)=>storage.set(k,v),getItem:k=>storage.has(k)?storage.get(k):null},
    addEventListener(k,fn){if(!listeners.has(k))listeners.set(k,[]);listeners.get(k).push(fn);},
    removeEventListener(k,fn){listeners.set(k,(listeners.get(k)||[]).filter(x=>x!==fn));},
    Lampa:{Storage:{},Listener:{follow(){}},Menu:{addButton(){}}}, appready:true,
  };
  const event=(k,e)=>(listeners.get(k)||[]).slice().forEach(fn=>fn(e));
  context.document={
    addEventListener(){},createElement(){
      return {set src(v){this.url='http://localhost'+v;},get src(){return this.url;},remove(){removed++;}};
    },body:{appendChild(node){
      const i=Number(node.src.match(/addon\/(\d+)/)[1]);
      const kind=cases[i];if(kind==='stall')return;
      context.setTimeout(()=>{
        if(kind==='error')event('error',{filename:node.src});
        if(kind==='404')node.onerror();
        else node.onload();
      },1);
    }}
  };
  context.window=context;
  vm.runInNewContext(source,context);
  for(let i=0;i<100&&timers.size;i++){
    const [key,t]=[...timers].sort((a,b)=>a[1].at-b[1].at)[0];
    timers.delete(key);now=t.at;t.fn();
  }
  return {states:JSON.parse(JSON.stringify(context.hcAddonStatus())),result:context.hcResult,removed};
}
assert.deepEqual(fixture(['ok','404','error','stall']),{states:[1,2,2,3],result:'error',removed:1});
assert.deepEqual(fixture(['ok','ok']),{states:[1,1],result:'ok',removed:0});
assert.deepEqual(fixture(Array(9).fill('stall')),{states:Array(9).fill(3),result:'error',removed:6});
console.log('Managed add-on status: loaded, HTTP failure, script exception, bounded timeout and total budget');
