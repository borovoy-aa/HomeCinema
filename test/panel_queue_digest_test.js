'use strict';
const assert=require('node:assert/strict'),fs=require('node:fs'),vm=require('node:vm'),crypto=require('node:crypto');
const source=fs.readFileSync('android/app/src/main/assets/panel/queue.js','utf8');
const ctx=vm.createContext({$:()=>null,Uint8Array,Uint32Array,DataView,setTimeout});
vm.runInContext(source+'\nthis.Sha=QueueSha256;this.digest=queueDigest;',ctx);
(async()=>{
  for(const length of [0,1,55,56,63,64,65,128,129,512*1024+91,3*1024*1024]){
    const b=crypto.randomBytes(length),sha=new ctx.Sha();
    for(let i=0;i<length;i+=115)sha.update(new Uint8Array(b.subarray(i,i+115)));
    assert.equal(sha.finish(),crypto.createHash('sha256').update(b).digest('hex'));
  }
  const b=crypto.randomBytes(3*1024*1024+7);let read=0,max=0;
  const file={size:b.length,slice(start,end){max=Math.max(max,end-start);read+=end-start;return {arrayBuffer:async()=>Uint8Array.from(b.subarray(start,end)).buffer};}};
  assert.equal(await ctx.digest(file,()=>true,()=>{}),crypto.createHash('sha256').update(b).digest('hex'));
  assert.equal(read,b.length);assert.ok(max<=512*1024);
  await assert.rejects(()=>ctx.digest(file,()=>false,()=>{}));
  console.log('Queue SHA-256: native crypto vectors, bounded slice size, cancellation PASS');
})().catch(e=>{console.error(e);process.exitCode=1;});
