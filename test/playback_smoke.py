"""Play only synthesized silent test patterns in bundled Lampa; never use media sites."""
from collections import Counter
import json
import mimetypes
import os
from pathlib import Path
import subprocess
import tempfile
import time
import zipfile
from urllib.parse import urlparse

from playwright.sync_api import sync_playwright

source_mode=os.environ.get("HC_LAMPA_SOURCE")=="1"
apk=None if source_mode else zipfile.ZipFile("tv/build/outputs/apk/release/tv-release.apk")
profile=dict(rev=99, parser="", torr="", plugins=[], online=False, diagnosticMedia=True)

def asset(path):
    if source_mode:
        return (Path("tv/src/main/assets")/path if path in ("bridge.js","search_more.js") else Path("tv/generated/assets/lampa")/path).read_bytes()
    return apk.read(("assets/" if path in ("bridge.js","search_more.js") else "assets/lampa/")+path)

with tempfile.TemporaryDirectory(prefix="node01-silent-video-") as tmp:
    fixture=Path(tmp)
    if source_mode:
        import sys
        sys.path.insert(0, "tools")
        from diagnostic_media import generate_fixture
        generate_fixture(fixture)
    else:
        with zipfile.ZipFile("android/app/build/outputs/apk/release/app-release.apk") as phone:
            for name in phone.namelist():
                if name.startswith("assets/diagnostic-media/") and not name.endswith("/"):
                    (fixture/Path(name).name).write_bytes(phone.read(name))
        assert len(list(fixture.iterdir()))==21
    requests=Counter()
    owner_throttle={"active":False}
    def intercept(route):
        parsed=urlparse(route.request.url)
        # Everything external is denied, including audio, metadata and trackers.
        if parsed.hostname!="localhost":
            return route.abort()
        path=parsed.path.lstrip("/")
        if path=="profile.js":
            return route.fulfill(body="window.hcProfile="+json.dumps(profile)+";",content_type="application/javascript")
        if path=="hc-diag/owner-master.m3u8":
            return route.fulfill(body="#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=10000000,AVERAGE-BANDWIDTH=4000000,RESOLUTION=640x360\n360.m3u8\n",
                                 content_type="application/vnd.apple.mpegurl")
        if path.startswith("hc-diag/"):
            name=path.removeprefix("hc-diag/")
            if "/" in name or name.startswith("."):
                return route.fulfill(status=404,body="")
            file=fixture/name
            if not file.is_file():
                return route.fulfill(status=404,body="")
            requests[name]+=1
            # One reproducible temporary HTTP failure for the first HLS segment.
            if name=="360_0.ts" and requests[name]==1:
                return route.fulfill(status=503,body="retry")
            mime="application/vnd.apple.mpegurl" if file.suffix==".m3u8" else "video/mp2t"
            if owner_throttle["active"] and name.startswith("360_") and file.suffix==".ts":
                time.sleep(1.2)
            body=file.read_bytes()
            return route.fulfill(body=body,content_type=mime,headers={"Cache-Control":"no-store","Content-Length":str(len(body))})
        try:
            route.fulfill(body=asset(path),content_type=mimetypes.guess_type(path)[0] or "application/octet-stream")
        except (KeyError,FileNotFoundError,IsADirectoryError):
            route.fulfill(status=404,body="")
    with sync_playwright() as pw:
        with pw.chromium.launch(executable_path=os.environ.get("CHROME"),args=["--no-sandbox","--autoplay-policy=no-user-gesture-required"]) as browser:
            page=browser.new_page()
            page.add_init_script("window.traceEvents=[];window.Node01Trace={event:function(){traceEvents.push(Array.from(arguments));}};window.lanRequests=0;window.profileRequests=0;window.videoProof=[];window.videoStarts=0;window.benchmarkProof=[];window.ownerProof=[];window.ownerControlProof=[];window.ownerTimingEvents=[];window.Node01Diagnostics={ownerOnlineTiming:function(){ownerTimingEvents.push(Array.from(arguments));},ownerOnlineControlResult:function(){ownerControlProof.push(Array.from(arguments));},contentStart:function(){return true;},contentResult:function(){},ownerOnlineResult:function(){ownerProof.push(Array.from(arguments));},videoCheck:function(){videoStarts++;hcStartDiagnosticVideo(360,7);},videoResult:function(){videoProof.push(Array.from(arguments));},benchmarkVideoResult:function(){benchmarkProof.push(Array.from(arguments));},lanTest:function(){lanRequests++;},profileStatus:function(){profileRequests++;}};")
            page.on("pageerror",lambda e:print("Page error",str(e)[:150]))
            page.on("console",lambda m:print("Player",m.text[:180]) if "hls error" in m.text.lower() else None)
            page.route("**/*",intercept)
            page.goto("http://localhost/index.html")
            page.wait_for_function("window.hcResult==='ok' && window.Lampa",timeout=20000)
            page.wait_for_function("window.appready && Lampa.Player.render()",timeout=30000)
            # Wait for the initial offline catalog activity to settle before opening Player.
            page.wait_for_timeout(7000)
            assert page.evaluate("window.lanRequests") == 0
            page.evaluate("""()=>{
                const entry=Array.from(document.querySelectorAll('.menu__item')).find(el=>el.textContent.includes('NODE01 · Скорость сети (локальная)'));
                if(!entry)throw Error('LAN test menu missing');
                $(entry).trigger('hover:enter');
            }""")
            assert page.evaluate("window.lanRequests") == 1
            print("LAN speed menu invokes native bridge only on explicit action")
            assert page.evaluate("window.profileRequests") == 0
            page.evaluate("""()=>{
                const entry=Array.from(document.querySelectorAll('.menu__item')).find(el=>el.textContent.includes('NODE01 · Расширения и связь'));
                if(!entry)throw Error('Profile status menu missing');
                $(entry).trigger('hover:enter');
            }""")
            assert page.evaluate("window.profileRequests") == 1
            print("Profile status menu invokes native bridge only on explicit action")


            if not page.evaluate("typeof Hls!=='undefined'"):
                page.add_script_tag(url="http://localhost/vender/hls/hls.js")
            page.evaluate("""()=>{
                
                // Offline startup may not mount the already initialized panel.
                // Mount the real player DOM (never fabricate media events).
                const render=Lampa.Player.render();
                if(render&&render[0]&&!document.contains(render[0]))document.body.appendChild(render[0]);
                Lampa.Storage.set('video_quality_default','360');
                Lampa.Storage.set('player_hls_method','hlsjs');
                const entry=Array.from(document.querySelectorAll('.menu__item')).find(el=>el.textContent.includes('NODE01 · Проверка видео'));
                if(!entry)throw Error('Diagnostic menu missing');
                $(entry).trigger('hover:enter');
            }""")
            def check_video(h,timeout=30000):
                try:
                    page.wait_for_function("""h=>{const v=Lampa.PlayerVideo.video();return v&&v.videoHeight===h&&v.videoWidth===h*16/9&&v.currentTime>0.2&&!v.paused}""",arg=h,timeout=timeout)
                except Exception:
                    print("STATE",page.evaluate("()=>{let v=Lampa.PlayerVideo.video();return {v:!!v,w:v?.videoWidth,h:v?.videoHeight,t:v?.currentTime,paused:v?.paused,contains:v&&document.contains(v),src:v?.currentSrc,appready:window.appready,trace:traceEvents.slice(-40)}}"),requests)
                    raise
                page.wait_for_function("h=>traceEvents.some(v=>v[0]===4&&v[1]===h*16/9&&v[2]===h)",arg=h,timeout=5000)
                print(f"Decoded actual {h*16//9}x{h}, moving playback and numeric quality event")
            check_video(360)
            assert page.evaluate("videoStarts") == 1
            page.wait_for_function("videoProof.some(v=>v[0]===7 && (v[1]===1||v[1]===2) && v[2]>=2)",timeout=8000)
            assert len(page.evaluate("videoProof"))==1
            # Report is generated by actual presentation/decoded counters, never just an HTTP 200.
            print("Explicit local test produced actual frame evidence")
            assert requests["360_0.ts"]>=2
            print("HLS segment 503 retried and playback resumed")
            for height in (1080,2160):
                page.evaluate("""h=>Lampa.PlayerPanel.listener.send('quality',{name:String(h)+'p',url:'http://localhost/hc-diag/'+h+'.m3u8'})""",height)
                check_video(height)
            assert page.evaluate("traceEvents.some(v=>v[0]===3&&v[1]===4)")
            assert page.evaluate("traceEvents.some(v=>v[0]===6&&v[1]===1&&v[2]>0&&v[3]===2)")
            assert page.evaluate("traceEvents.some(v=>v[0]===7&&v[1]===2160)")
            # A deliberately wrong 2160p label must report the actual FHD decode.
            page.evaluate("""()=>{
                window.qualityNotices=[];
                const original=Lampa.Noty.show;
                Lampa.Noty.show=function(message){qualityNotices.push(String(message));return original.apply(this,arguments);};
                Lampa.PlayerPanel.listener.send('quality',{name:'2160p',url:'http://localhost/hc-diag/1080.m3u8'});
            }""")
            check_video(1080)
            page.wait_for_function("qualityNotices.some(s=>s.includes('1920×1080')&&s.includes('2160p'))",timeout=8000)
            print("Mislabeled 2160p selection: decoded 1080p and displayed actual resolution")
            # Separate full 6s benchmark: actual media events, not synthetic
            # callback or success inferred from the initial two frames.
            assert page.evaluate("benchmarkProof.length")==0
            page.evaluate("()=>hcStartDiagnosticVideo(360,8,true)")
            page.wait_for_function("benchmarkProof.some(v=>v[0]===8&&v[1]>=2&&v[2]>=0&&v[3]>=0&&v[4]>=0)",timeout=32000)
            assert page.evaluate("benchmarkProof.length")==1
            print("Full explicit six-second 360p benchmark completed; first presented frame and stalls reported")
            # Exercise the same Lampa entry point used by an authenticated
            # online owner command, with local synthesized silent HLS only.
            token="d"*32
            owner_throttle["active"]=True
            # Observe the pinned library's actual numeric fragment event. This
            # does not change or synthesize any production result.
            page.evaluate("""()=>{window.rawOwnerFragments=[];const original=window.hcHlsObserve;
              window.hcHlsObserve=function(hls,src,parser){
                if(!parser&&window.Hls&&Hls.Events.FRAG_LOADED)hls.on(Hls.Events.FRAG_LOADED,(_,data)=>{
                  const f=data.frag||{},s=f.stats||data.stats||{},l=s.loading||{};
                  rawOwnerFragments.push({sn:f.sn,level:f.level,type:f.type,part:!!data.part,
                    bitrateTest:!!f.bitrateTest,aborted:!!s.aborted,loaded:s.loaded,total:s.total,
                    payload:data.payload&&data.payload.byteLength,start:l.start,end:l.end,now:performance.now()});
                });
                return original.apply(this,arguments);
              };}""")
            assert page.evaluate("""token=>window.hcStartOwnerOnline(token,{
                title:'Synthetic online owner',method:'play',isonline:true,
                node01_media_format:'hls',url:'http://localhost/hc-diag/owner-master.m3u8',
                quality:{360:'http://localhost/hc-diag/owner-master.m3u8'},hls_type:'hlsjs'
            })""",token)
            check_video(360)
            page.wait_for_function("token=>ownerProof.some(v=>v[0]===token&&v[1]==='playing'&&v[4]===360&&v[5]===1)",arg=token,timeout=15000)
            control="e"*32
            assert page.evaluate("a=>window.hcOwnerOnlineControl(a[0],a[1],'pause',0)",[token,control])
            page.wait_for_function("id=>ownerControlProof.some(v=>v[1]===id&&v[2]===1)",arg=control,timeout=7000)
            assert page.evaluate("Lampa.PlayerVideo.video().paused")
            control="f"*32
            assert page.evaluate("a=>window.hcOwnerOnlineControl(a[0],a[1],'play',0)",[token,control])
            page.wait_for_function("id=>ownerControlProof.some(v=>v[1]===id&&v[2]===1)",arg=control,timeout=7000)
            assert not page.evaluate("Lampa.PlayerVideo.video().paused")
            try:
                page.wait_for_function("""token=>ownerProof.some(v=>v[0]===token&&typeof v[7]==='string'&&/^v2:\\d+:4000000:10000000:(?:-1|\\d+);/.test(v[7])&&v[7].split(';')[1].split(',').length===3)""",arg=token,timeout=25000)
            except Exception:
                print("Owner numeric rate evidence:",page.evaluate("ownerProof.map(v=>[v[1],v[2],v[4],v[7]])"))
                print("Pinned HLS raw numeric events:",page.evaluate("rawOwnerFragments"))
                print("Synthetic fragment requests:",{k:v for k,v in requests.items() if k.startswith("360_")})
                raise
            # Actual HTMLMediaElement TimeRanges from the bundled player, never
            # fake an event or claim that bytes were allocated.
            assert page.evaluate("""token=>ownerProof.some(v=>v[0]===token&&typeof v[7]==='string'&&/^v2:\\d+:4000000:10000000:\\d+;/.test(v[7]))""",token)
            print("Owner online source leg: three measured non-overlapping complete HLS fragment windows and observed forward-buffer time")
            assert page.evaluate("token=>ownerTimingEvents.some(v=>v[0]===token&&v[1]==='pause')",token)
            print("Owner online command: real bundled Lampa decoded 360p program, exact token, no external network")
            # New selections must use the requested rendition AND present a real frame.
            for height, fresh in [(1080,"b"*32),(2160,"c"*32)]:
                before=sum(v for k,v in requests.items() if k.startswith(str(height)+"_") and k.endswith(".ts"))
                assert page.evaluate("""p=>window.hcStartOwnerOnline(p[1],{
                    title:'Synthetic owner rendition',method:'play',isonline:true,
                    node01_media_format:'hls',url:'http://localhost/hc-diag/'+p[0]+'.m3u8',
                    quality:{[p[0]]:'http://localhost/hc-diag/'+p[0]+'.m3u8'},hls_type:'hlsjs'
                })""",[height,fresh])
                check_video(height)
                page.wait_for_function("p=>ownerProof.some(v=>v[0]===p[1]&&v[1]==='playing'&&v[4]===p[0]&&v[5]===1)",arg=[height,fresh],timeout=15000)
                assert sum(v for k,v in requests.items() if k.startswith(str(height)+"_") and k.endswith(".ts"))>before
                print(f"Owner command: selected {height}p, local HLS fragment fetched, presented first frame at {height}p")
            print("Real bundled Lampa quality callbacks, HLS and playback telemetry passed; no external media")
