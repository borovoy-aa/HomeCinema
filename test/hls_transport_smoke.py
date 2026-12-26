"""Actual bundled Lampa HLS player; local silent fixtures, no external media."""
import json
import mimetypes
import os
from pathlib import Path
import tempfile
import subprocess
from urllib.parse import urlparse
import zipfile
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Thread

from playwright.sync_api import sync_playwright

source_mode = os.environ.get("HC_LAMPA_SOURCE") == "1"
apk = None if source_mode else zipfile.ZipFile("tv/build/outputs/apk/release/tv-release.apk")
def asset(path):
    if source_mode:
        p = Path("tv/src/main/assets")/path if path in ("bridge.js","search_more.js") else Path("tv/generated/assets/lampa")/path
        return p.read_bytes()
    return apk.read(("assets/" if path in ("bridge.js","search_more.js") else "assets/lampa/")+path)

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
    # Silent locally generated advertising fixture; no commercial ad/media.
    subprocess.run(["ffmpeg","-hide_banner","-loglevel","error","-nostdin","-y",
                    "-f","lavfi","-i","smptebars=size=320x180:rate=10",
                    "-t","2","-an","-c:v","libx264","-preset","ultrafast",
                    "-pix_fmt","yuv420p","-movflags","+faststart",str(fixture/"ad.mp4")],check=True)
    profile=dict(rev=99,parser="",torr="",plugins=[],online=False,diagnosticMedia=True)
    counts={}
    app_origin=""
    class FixtureServer(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass # no URLs or request metadata in logs
        def do_GET(self):
            path=urlparse(self.path).path
            name=path.removeprefix("/hc-diag/")
            if not path.startswith("/hc-diag/") or "/" in name or name.startswith("."):
                self.send_error(404)
                return
            counts[name]=counts.get(name,0)+1
            status=200
            mime="application/vnd.apple.mpegurl" if name.endswith(".m3u8") else "video/mp2t"
            if name=="vast.xml":
                mime="application/xml"
                origin=f"http://127.0.0.1:{self.server.server_port}/hc-diag/"
                body=(f'<VAST version="2.0"><Ad id="local"><InLine><AdSystem>NODE01</AdSystem>'
                      f'<AdTitle>Silent test</AdTitle><Impression>{origin}impression</Impression>'
                      '<Creatives><Creative><Linear><Duration>00:00:02</Duration><MediaFiles>'
                      '<MediaFile delivery="progressive" type="video/mp4" width="320" height="180" bitrate="100">'
                      f'{origin}ad.mp4</MediaFile></MediaFiles></Linear></Creative></Creatives>'
                      '</InLine></Ad></VAST>').encode()
            elif name=="impression":
                mime,body="text/plain",b"ok"
            elif name=="ad.mp4":
                mime,body="video/mp4",(fixture/name).read_bytes()
            elif name=="signed-stream":
                mime,body="application/vnd.apple.mpegurl",(fixture/"360.m3u8").read_bytes()
            elif name=="native-denied.mp4":
                mime,status,body="video/mp4",403,b"access refused"
            elif name=="denied.m3u8":
                status,body=403,b"denied"
            elif name=="invalid.m3u8":
                body=b"<html>not a playlist</html>"
            elif name=="cors.m3u8":
                # Serve a valid playlist over real loopback HTTP without ACAO.
                # Playwright route.fulfill is not a reliable test of browser CORS.
                body=(fixture/"360.m3u8").read_bytes()
            elif not (fixture/name).is_file():
                status,body=404,b""
            elif name=="360.m3u8" and counts[name]==1:
                status,body=503,b"temporary"
            else:
                body=(fixture/name).read_bytes()
            self.send_response(status)
            self.send_header("Content-Type",mime)
            self.send_header("Content-Length",str(len(body)))
            self.send_header("Cache-Control","no-store")
            if name!="cors.m3u8":
                self.send_header("Access-Control-Allow-Origin",app_origin)
            self.end_headers()
            try:
                self.wfile.write(body)
            except (BrokenPipeError,ConnectionResetError):
                pass

    class AppServer(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass
        def do_GET(self):
            path=urlparse(self.path).path.lstrip("/")
            if path=="profile.js":
                body=("window.hcProfile="+json.dumps(profile)+";").encode()
                mime="application/javascript"
            else:
                try:
                    body=asset(path)
                except (KeyError,FileNotFoundError,IsADirectoryError):
                    self.send_error(404)
                    return
                mime=mimetypes.guess_type(path)[0] or "application/octet-stream"
            self.send_response(200)
            self.send_header("Content-Type",mime)
            self.send_header("Content-Length",str(len(body)))
            self.end_headers()
            try:
                self.wfile.write(body)
            except (BrokenPipeError,ConnectionResetError):
                pass

    @contextmanager
    def local_server(handler):
        with ThreadingHTTPServer(("127.0.0.1",0),handler) as server:
            thread=Thread(target=server.serve_forever,daemon=True)
            thread.start()
            try:
                yield server
            finally:
                server.shutdown()
                thread.join(timeout=2)

    # Both origins are real loopback servers. Virtual fulfilled navigation can
    # have different Chromium network address-space classification.
    with local_server(AppServer) as app, local_server(FixtureServer) as server, sync_playwright() as pw:
        app_origin=f"http://127.0.0.1:{app.server_port}"
        media_base=f"http://127.0.0.1:{server.server_port}/hc-diag/"
        def intercept(route):
            u=urlparse(route.request.url)
            if u.hostname=="127.0.0.1" and u.scheme=="http" and (
                    u.port==app.server_port or
                    (u.port==server.server_port and u.path.startswith("/hc-diag/"))):
                return route.continue_()
            return route.abort()
        with pw.chromium.launch(executable_path=os.environ.get("CHROME"),args=["--no-sandbox","--autoplay-policy=no-user-gesture-required"]) as browser:
            page=browser.new_page()
            page.add_init_script("window.traceEvents=[];window.Node01Trace={event:function(){traceEvents.push(Array.from(arguments));}}")
            page.route("**/*",intercept)
            page.goto(app_origin+"/index.html")
            page.wait_for_function("window.hcResult==='ok' && window.Lampa",timeout=20000)
            page.wait_for_function("window.appready && Lampa.Player.render()",timeout=30000)
            page.wait_for_timeout(7000)
            if not page.evaluate("typeof Hls!=='undefined'"):
                page.add_script_tag(url=app_origin+"/vender/hls/hls.js")
            assert page.evaluate("hcMediaFormat('https://example.invalid/movie.MP4?link=.m3u8')")=="direct"
            assert page.evaluate("hcMediaFormat('https://example.invalid/movie.M3U8?sig=x')")=="hls"
            # Verify real CORS transport independently before starting playback.
            # The 403 endpoint has ACAO and must be readable as an HTTP response.
            assert page.evaluate("async u=>(await fetch(u)).status",media_base+"denied.m3u8")==403
            page.evaluate("""base=>{
                const render=Lampa.Player.render();
                if(render&&render[0]&&!document.contains(render[0]))document.body.appendChild(render[0]);
                Lampa.Storage.set('video_quality_default','360');
                Lampa.Storage.set('player_hls_method','hlsjs');
                Lampa.Player.play({title:'Silent diagnostic',url:base+'360.m3u8',quality:{360:base+'360.m3u8'},launch_player:'lampa',hls_type:'hlsjs'});
            }""",media_base)
            try:
                page.wait_for_function("""()=>{const v=Lampa.PlayerVideo.video();return v&&v.videoHeight===360&&v.currentTime>0.2&&!v.paused}""",timeout=30000)
            except Exception:
                print("Positive playback failed; fixture requests",counts,"numeric trace",page.evaluate("traceEvents.slice(-40)"),flush=True)
                raise
            assert counts["360.m3u8"]>=2
            assert page.evaluate("traceEvents.some(v=>v[0]===10&&v[1]===1&&(v[3]&2))")
            assert page.evaluate("traceEvents.some(v=>v[0]===10&&v[1]===3&&(v[3]&2))")
            print("Authorized cross-origin manifest 503 retried, decoded silent video and recorded manifest/fragment stages.")
            for name,stage,status in (("denied.m3u8",1,403),("invalid.m3u8",3,0),("cors.m3u8",1,0)):
                if name=="cors.m3u8":
                    assert page.evaluate("async u=>{try{await fetch(u);return false;}catch(e){return true;}}",media_base+name), "browser must reject CORS"
                page.evaluate("""url=>{traceEvents.length=0; Lampa.PlayerPanel.listener.send('quality',{name:'360p',url});}""",media_base+name+"?opaque=secret-not-logged")
                try:
                    page.wait_for_function("expected=>traceEvents.some(v=>v[0]===9&&v[1]===expected[0]&&(expected[0]===3||v[2]===expected[1])&&(v[3]&3)===3)",arg=[stage,status],timeout=30000)
                except Exception:
                    print("Expected stage/status",stage,status,"fixture requests",counts,"numeric trace",page.evaluate("traceEvents.slice(-40)"),flush=True)
                    raise
                assert page.evaluate("traceEvents.every(row=>row.every(Number.isInteger))")
                print(name,"classified as expected; numeric trace only")
            assert page.evaluate("hcHlsErrorMessage({details:'manifestLoadError',response:{code:403,url:'https://example.invalid/?token=secret'}}).includes('403')")
            assert page.evaluate("!hcHlsErrorMessage({details:'manifestLoadError',response:{code:403,url:'https://example.invalid/?token=secret'}}).includes('secret')")
            # Authentic bundled VAST SDK + real ad video + actual Lampa
            # Preroll.show callback into extensionless authorized HLS.
            adpage=browser.new_page()
            adpage.add_init_script("window.traceEvents=[];window.contentStarts=[];window.contentResults=[];window.Node01Trace={event:function(){traceEvents.push(Array.from(arguments));}};window.Node01Diagnostics={contentStart:function(){contentStarts.push(Array.from(arguments));return true;},contentResult:function(){contentResults.push(Array.from(arguments));}}")
            adpage.route("**/*",intercept)
            adpage.goto(app_origin+"/index.html")
            adpage.wait_for_function("window.hcResult==='ok' && window.Lampa",timeout=20000)
            adpage.wait_for_function("window.appready && Lampa.Player.render()",timeout=30000)
            adpage.wait_for_timeout(7000)
            if not adpage.evaluate("typeof Hls!=='undefined'"):
                adpage.add_script_tag(url=app_origin+"/vender/hls/hls.js")
            if not adpage.evaluate("typeof VASTPlayer!=='undefined'"):
                adpage.add_script_tag(url=app_origin+"/vender/vast/vast.js")
            adpage.evaluate("""base=>{
                const render=Lampa.Player.render();
                if(render&&render[0]&&!document.contains(render[0]))document.body.appendChild(render[0]);
                Lampa.Storage.set('player_hls_method','hlsjs');
                window.lampa_settings.developer.ads=true;
                Lampa.Player.play({title:'Silent content',url:base+'signed-stream?opaque=test',
                  launch_player:'lampa',hls_type:'hlsjs',isonline:true,node01_media_format:'hls',
                  vast_url:base+'vast.xml'});
            }""",media_base)
            try:
                # Advertisement is real, distinct resolution, not a fake event.
                adpage.wait_for_function("traceEvents.some(v=>v[0]===4&&v[1]===320&&v[2]===180)",timeout=30000)
                adpage.wait_for_function("traceEvents.some(v=>v[0]===11&&v[1]===2&&v[2]===2&&(v[3]&24)===24)",timeout=30000)
                adpage.wait_for_function("()=>{const v=Lampa.PlayerVideo.video();return v&&v.videoHeight===360&&v.currentTime>0.2&&!v.paused}",timeout=30000)
                # Require hls.js manifest/fragment callbacks, not merely a
                # browser-native decoder that happens to accept HLS.
                adpage.wait_for_function("traceEvents.some(v=>v[0]===10&&v[1]===1&&(v[3]&2))&&traceEvents.some(v=>v[0]===10&&v[1]===3&&(v[3]&2))",timeout=10000)
                adpage.wait_for_function("contentResults.some(r=>r[1]===1&&r[4]===640&&r[5]===360&&(r[2]&4)!==0)",timeout=12000)
                assert adpage.evaluate("contentStarts.length===1 && contentStarts[0][1]===2 && contentResults.length===1 && contentResults[0][0]===contentStarts[0][0]")
                assert adpage.evaluate("Lampa.Player.playdata() && Lampa.Player.playdata().node01_media_format==='hls' && Lampa.Player.playdata().isonline")
                assert adpage.evaluate("()=>{let i=traceEvents.findIndex(v=>v[0]===11&&v[1]===2);return i>0&&traceEvents.slice(0,i).some(v=>v[0]===3&&v[1]===10)}")

            except Exception:
                print("Ad transition fixture requests",counts,"numeric trace",adpage.evaluate("traceEvents.slice(-80)"),"content",adpage.evaluate("[contentStarts,contentResults]"),flush=True)
                raise
            assert counts.get("ad.mp4",0)>0 and counts.get("signed-stream",0)>0
            print("Bundled VAST ad decoded and transitioned to extensionless HLS content.")
            adpage.evaluate("url=>{traceEvents.length=0;Lampa.PlayerPanel.listener.send('quality',{name:'360p',url});}",media_base+"native-denied.mp4")
            adpage.wait_for_function("traceEvents.some(v=>v[0]===11&&v[1]===1&&v[2]===1)&&traceEvents.some(v=>v[0]===12&&v[1]===4)",timeout=30000)
            assert adpage.evaluate("traceEvents.every(row=>row.every(Number.isInteger))")
            print("Native MP4 access failure distinguished from HLS; no URLs in journal.")
            print("HLS transport smoke passed without external network.")
