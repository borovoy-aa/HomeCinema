"""Play only synthesized silent test patterns in bundled Lampa; never use media sites."""
from collections import Counter
import json
import mimetypes
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile
from urllib.parse import urlparse

from playwright.sync_api import sync_playwright

source_mode=os.environ.get("HC_LAMPA_SOURCE")=="1"
apk=None if source_mode else zipfile.ZipFile("tv/build/outputs/apk/release/tv-release.apk")
profile=dict(rev=99, parser="", torr="", plugins=[], online=False)

def asset(path):
    if source_mode:
        return (Path("tv/src/main/assets/bridge.js") if path=="bridge.js" else Path("tv/generated/assets/lampa")/path).read_bytes()
    return apk.read(("assets/" if path=="bridge.js" else "assets/lampa/")+path)

def generate_fixture(folder):
    # Intentionally silent visual color bars, 6 s, 10 fps. Enough to prove
    # actual dimensions and progress, not representative of 4K movie bitrate.
    for height in (360,1080,2160):
        width=height*16//9
        subprocess.run([
            "ffmpeg","-hide_banner","-loglevel","error","-nostdin","-y",
            "-f","lavfi","-i",f"smptebars=size={width}x{height}:rate=10",
            "-t","6","-an","-c:v","libx264","-pix_fmt","yuv420p","-preset","ultrafast",
            "-crf","30","-threads","2","-g","10","-keyint_min","10","-sc_threshold","0",
            "-f","hls","-hls_time","1","-hls_playlist_type","vod",
            "-hls_segment_filename",str(folder/f"{height}_%d.ts"),str(folder/f"{height}.m3u8")
        ],check=True)
        info=json.loads(subprocess.check_output([
            "ffprobe","-v","error","-show_streams","-of","json",str(folder/f"{height}_0.ts")
        ]))
        streams=info["streams"]
        assert len(streams)==1 and streams[0]["codec_type"]=="video"
        assert (streams[0]["width"],streams[0]["height"])==(width,height)

with tempfile.TemporaryDirectory(prefix="node01-silent-video-") as tmp:
    fixture=Path(tmp)
    generate_fixture(fixture)
    requests=Counter()
    def intercept(route):
        parsed=urlparse(route.request.url)
        # Everything external is denied, including audio, metadata and trackers.
        if parsed.hostname!="localhost":
            return route.abort()
        path=parsed.path.lstrip("/")
        if path=="profile.js":
            return route.fulfill(body="window.hcProfile="+json.dumps(profile)+";",content_type="application/javascript")
        if path.startswith("fixture/"):
            name=path.removeprefix("fixture/")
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
            return route.fulfill(body=file.read_bytes(),content_type=mime,headers={"Cache-Control":"no-store"})
        try:
            route.fulfill(body=asset(path),content_type=mimetypes.guess_type(path)[0] or "application/octet-stream")
        except (KeyError,FileNotFoundError,IsADirectoryError):
            route.fulfill(status=404,body="")
    with sync_playwright() as pw:
        with pw.chromium.launch(executable_path=os.environ.get("CHROME"),args=["--no-sandbox","--autoplay-policy=no-user-gesture-required"]) as browser:
            page=browser.new_page()
            page.add_init_script("window.traceEvents=[];window.Node01Trace={event:function(){traceEvents.push(Array.from(arguments));}};")
            page.on("pageerror",lambda e:print("Page error",str(e)[:150]))
            page.on("console",lambda m:print("Player",m.text[:180]) if "hls error" in m.text.lower() else None)
            page.route("**/*",intercept)
            page.goto("http://localhost/index.html")
            page.wait_for_function("window.hcResult==='ok' && window.Lampa",timeout=20000)
            page.wait_for_function("window.appready && Lampa.Player.render()",timeout=30000)
            # Wait for the initial offline catalog activity to settle before opening Player.
            page.wait_for_timeout(7000)
            if not page.evaluate("typeof Hls!=='undefined'"):
                page.add_script_tag(url="http://localhost/vender/hls/hls.js")
            page.evaluate("""()=>{
                
                // Offline startup may not mount the already initialized panel.
                // Mount the real player DOM (never fabricate media events).
                const render=Lampa.Player.render();
                if(render&&render[0]&&!document.contains(render[0]))document.body.appendChild(render[0]);
                Lampa.Storage.set('video_quality_default','360');
                Lampa.Storage.set('player_hls_method','hlsjs');
                const qualities={360:'http://localhost/fixture/360.m3u8',1080:'http://localhost/fixture/1080.m3u8',2160:'http://localhost/fixture/2160.m3u8'};
                Lampa.Player.play({title:'NODE01 silent fixture',url:qualities[1080],quality:qualities,launch_player:'lampa',hls_type:'hlsjs'});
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
            assert requests["360_0.ts"]>=2
            print("HLS segment 503 retried and playback resumed")
            for height in (1080,2160):
                page.evaluate("""h=>Lampa.PlayerPanel.listener.send('quality',{name:String(h)+'p',url:'http://localhost/fixture/'+h+'.m3u8'})""",height)
                check_video(height)
            assert page.evaluate("traceEvents.some(v=>v[0]===3&&v[1]===4)")
            assert page.evaluate("traceEvents.some(v=>v[0]===6&&v[1]===1&&v[2]>0&&v[3]===2)")
            assert page.evaluate("traceEvents.some(v=>v[0]===7&&v[1]===2160)")
            # A deliberately wrong 2160p label must report the actual FHD decode.
            page.evaluate("""()=>{
                window.qualityNotices=[];
                const original=Lampa.Noty.show;
                Lampa.Noty.show=function(message){qualityNotices.push(String(message));return original.apply(this,arguments);};
                Lampa.PlayerPanel.listener.send('quality',{name:'2160p',url:'http://localhost/fixture/1080.m3u8'});
            }""")
            check_video(1080)
            page.wait_for_function("qualityNotices.some(s=>s.includes('1920×1080')&&s.includes('2160p'))",timeout=8000)
            print("Mislabeled 2160p selection: decoded 1080p and displayed actual resolution")
            print("Real bundled Lampa quality callbacks, HLS and playback telemetry passed; no external media")
