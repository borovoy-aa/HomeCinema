'use strict';
// This process sees only generated localhost fixture results; do not use with a real user's rows.
const assert=require('node:assert/strict'),fs=require('node:fs'),vm=require('node:vm');
let searches=0,continuations=0,rows,late;
const w={node01SearchMoreReady:true,crypto:require('node:crypto').webcrypto,AbortController,
 location:{origin:'http://localhost',href:'http://localhost/index.html'},setTimeout,clearTimeout,
 fetch:async(path)=>{
  if(path==='/hc-search-clear')return {ok:true};
  if(path==='/api/v1/search'){searches++;return {ok:true,json:async()=>({rows,more:'a'.repeat(32)})};}
  assert.equal(path,'/hc-search-more');continuations++;
  return {ok:true,json:async()=>({rows:[late],more:''})};
 }};vm.runInNewContext(fs.readFileSync('tv/src/main/assets/search_more.js','utf8'),{window:w,URL,Map,Array,Uint8Array});
const source=JSON.parse(fs.readFileSync(0,'utf8'));
rows=source.map(s=>({Title:s.title,MagnetUri:s.downloadUrl,Tracker:s.indexer||'',Node01IndexerId:s.indexerId,Seeders:s.seeders,Size:s.size}));
const chosen=rows.find(x=>x.MagnetUri.includes('&tr='));assert(chosen);
late={...chosen,MagnetUri:chosen.MagnetUri.split('&tr=')[0],Seeders:25};
(async()=>{
 const api=w.Node01SearchMore.create();
 try{
  const initial=await new Promise((ok,fail)=>api.initial('/api/v1/search',x=>x,ok,fail));
  api.seal(()=>{});const merged=await new Promise(ok=>api.next(initial.Results,ok));
  assert.equal(searches,1);assert.equal(continuations,1);
  assert(merged.some(x=>x.MagnetUri===chosen.MagnetUri&&x.Seeders===25));
  process.stdout.write(JSON.stringify(merged.map(x=>({protocol:'torrent',title:x.Title,downloadUrl:x.MagnetUri,seeders:x.Seeders,size:x.Size,indexer:x.Tracker,indexerId:x.Node01IndexerId}))));
 }finally{api.close();}
})().catch(err=>{console.error('Fixture selection failed:',err.name);process.exitCode=1;});
