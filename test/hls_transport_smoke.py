"""Actual bundled Lampa HLS player; local silent fixtures, no external media."""
import json
import mimetypes
import os
from pathlib import Path
import tempfile
from urllib.parse import urlparse
import zipfile

from playwright.sync_api import sync_playwright

source_mode = os.environ.get("HC_LAMPA_SOURCE") == "1"
apk = None if source_mode else zipfile.ZipFile("tv/build/outputs/apk/release/tv-release.apk")
def asset(path):
    if source_mode:
        p = Path("tv/src/main/assets/bridge.js") if path == "bridge.js" else Path("tv/generated/assets/lampa")/path
        return p.read_bytes()
    return apk.read(("assets/" if path=="bridge.js" else "assets/lampa/")+path)

with tempfile.TemporaryDirectory(prefix="node01-hls-transport-") as tmp:
    fixture=Path(tmp)
    if source_mode:
        import sys
        sys.path.insert(0,"tools")
        from diagnostic_media import generate_fixture
        generate_fixture(fixture)
    else:
        with zipfile.ZipFile("android/app/build/outputs/apk/release/app-release.apk") as phone:
            for name in phone.namelist():
                if name.startswith("assets/diagnostic-media/") and not name.endswith("/"):
                    (fixture/Path(name).name).write_bytes(phone.read(name))
    profile=dict(rev=99,parser="",torr="",plugins=[],online=False,diagnosticMedia=True)
    counts={}
    def intercept(route):
        u=urlparse(route.request.url)
        if u.hostname not in ("localhost","127.0.0.1"):
            return route.abort()
        path=u.path.lstrip("/")
        if path=="profile.js":
            return route.fulfill(body="window.hcProfile="+json.dumps(profile)+";",content_type="application/javascript")
        if path.startswith("hc-diag/"):
            name=path.split("/")[-1]
            counts[name]=counts.get(name,0)+1
            headers={"Access-Control-Allow-Origin":"http://localhost","Cache-Control":"no-store"}
            if name=="denied.m3u8":
                return route.fulfill(status=403,body="denied",headers=headers)
            if name=="invalid.m3u8":
                return route.fulfill(status=200,body="<html>not a playlist</html>",headers=headers)
            if name=="cors.m3u8":
                # A cross-origin reply without CORS authorization; Chromium must refuse.
                return route.fulfill(status=200,body="#EXTM3U",content_type="application/vnd.apple.mpegurl")
            if not (fixture/name).is_file():
                return route.fulfill(status=404,body="",headers=headers)
            if name=="360.m3u8" and counts[name]==1:
                return route.fulfill(status=503,body="temporary",headers=headers)
            mime="application/vnd.apple.mpegurl" if name.endswith(".m3u8") else "video/mp2t"
            return route.fulfill(body=(fixture/name).read_bytes(),headers=headers,content_type=mime)
        if u.hostname!="localhost":
            return route.abort()
        try:
            return route.fulfill(body=asset(path),content_type=mimetypes.guess_type(path)[0] or "application/octet-stream")
        except (KeyError,FileNotFoundError,IsADirectoryError):
            return route.fulfill(status=404,body="")
    with sync_playwright() as pw:
        with pw.chromium.launch(executable_path=os.environ.get("CHROME"),args=["--no-sandbox","--autoplay-policy=no-user-gesture-required"]) as browser:
            page=browser.new_page()
            page.add_init_script("window.traceEvents=[];window.Node01Trace={event:function(){traceEvents.push(Array.from(arguments));}}")
            page.route("**/*",intercept)
            page.goto("http://localhost/index.html")
            page.wait_for_function("window.hcResult==='ok' && window.Lampa",timeout=20000)
            page.wait_for_function("window.appready && Lampa.Player.render()",timeout=30000)
            page.wait_for_timeout(7000)
            if not page.evaluate("typeof Hls!=='undefined'"):
                page.add_script_tag(url="http://localhost/vender/hls/hls.js")
            assert page.evaluate("hcMediaFormat('https://example.invalid/movie.MP4?link=.m3u8')")=="direct"
            assert page.evaluate("hcMediaFormat('https://example.invalid/movie.M3U8?sig=x')")=="hls"
            page.evaluate("""()=>{
                const render=Lampa.Player.render();
                if(render&&render[0]&&!document.contains(render[0]))document.body.appendChild(render[0]);
                Lampa.Storage.set('video_quality_default','360');
                Lampa.Storage.set('player_hls_method','hlsjs');
                Lampa.Player.play({title:'Silent diagnostic',url:'http://127.0.0.1:12345/hc-diag/360.m3u8',quality:{360:'http://127.0.0.1:12345/hc-diag/360.m3u8'},launch_player:'lampa',hls_type:'hlsjs'});
            }""")
            page.wait_for_function("""()=>{const v=Lampa.PlayerVideo.video();return v&&v.videoHeight===360&&v.currentTime>0.2&&!v.paused}""",timeout=30000)
            assert counts["360.m3u8"]>=2
            assert page.evaluate("traceEvents.some(v=>v[0]===10&&v[1]===1&&(v[3]&2))")
            assert page.evaluate("traceEvents.some(v=>v[0]===10&&v[1]===3&&(v[3]&2))")
            print("Authorized cross-origin manifest 503 retried, decoded silent video and recorded manifest/fragment stages.")
            for name,stage,status in (("denied.m3u8",1,403),("invalid.m3u8",3,0),("cors.m3u8",1,0)):
                page.evaluate("""name=>{traceEvents.length=0; Lampa.PlayerPanel.listener.send('quality',{name:'360p',url:'http://127.0.0.1:12345/hc-diag/'+name+'?opaque=secret-not-logged'});}""",name)
                page.wait_for_function("expected=>traceEvents.some(v=>v[0]===9&&v[1]===expected[0]&&(expected[0]===3||v[2]===expected[1])&&(v[3]&3)===3)",arg=[stage,status],timeout=30000)
                assert page.evaluate("traceEvents.every(row=>row.every(Number.isInteger))")
                print(name,"classified as expected; numeric trace only")
            assert page.evaluate("hcHlsErrorMessage({details:'manifestLoadError',response:{code:403,url:'https://example.invalid/?token=secret'}}).includes('403')")
            assert page.evaluate("!hcHlsErrorMessage({details:'manifestLoadError',response:{code:403,url:'https://example.invalid/?token=secret'}}).includes('secret')")
            print("HLS transport smoke passed without external network.")
