'use strict';
// Exercise the production bridge with controlled video events. Real decoded
// HLS playback is separately required in playback_smoke.py.
const fs=require('fs'),vm=require('vm'),assert=require('assert');
const listeners={},results=[];
let data,frame,video;
const context={
  URL,Date,performance:{now(){return 1;}},
  location:{href:'http://localhost/index.html',origin:'http://localhost'},
  document:{contains(v){return v===video;},addEventListener(name,fn){listeners[name]=fn;}},
  addEventListener(){},setTimeout(){return 1;},clearTimeout(){},
  localStorage:{getItem(){return 'ru';},setItem(){}},
  hcProfile:{diagnosticMedia:true},
  Lampa:{Player:{play(d){data=d;}},PlayerVideo:{video(){return video;}}},
  Node01Diagnostics:{videoResult(...v){results.push(v);}}
};
context.window=context;vm.createContext(context);
vm.runInContext(fs.readFileSync('tv/src/main/assets/bridge.js','utf8'),context);
function begin(sequence,h=360){
  context.hcStartDiagnosticVideo(h,sequence);
  context.hcPlaybackRoute(2,data.url,'hls',data);
  video={tagName:'VIDEO',videoHeight:h,videoWidth:h*16/9,readyState:2,paused:false,seeking:false,currentTime:0,
    requestVideoFrameCallback(cb){frame=cb;return 1;},cancelVideoFrameCallback(){}};
}
function send(kind){listeners[kind]({target:video});}
begin(1);send('playing');assert.deepEqual(results,[]);
frame(0,{mediaTime:0,presentedFrames:1});assert.deepEqual(results,[]);
frame(1,{mediaTime:0,presentedFrames:2});assert.deepEqual(results,[]); // same media time not advancing
frame(2,{mediaTime:.09,presentedFrames:3});assert.deepEqual(results,[[1,1,3]]);
begin(2,1080);delete video.requestVideoFrameCallback;
let count=12;video.getVideoPlaybackQuality=()=>({totalVideoFrames:count,droppedVideoFrames:2});
send('playing');video.currentTime=.4;send('timeupdate');assert.equal(results.length,1);
count=15;send('timeupdate');assert.deepEqual(results.at(-1),[2,2,3]);
begin(3);send('playing');context.hcPlaybackRoute(1,'https://example.invalid/private','direct',{});
assert.deepEqual(results.at(-1),[3,5,0]);const length=results.length;frame(1,{mediaTime:1,presentedFrames:9});assert.equal(results.length,length);
begin(4);video.videoHeight=1080;send('playing');assert.equal(results.length,length);
context.hcStopDiagnosticVideo(4);
begin(5);send('playing');send('seeking');assert.deepEqual(results.at(-1),[5,4,0]);
console.log('Local playback bridge: no playing-only or clock-only result, distinct frames, decoded fallback, wrong route/quality, cancel and seek checks passed');
