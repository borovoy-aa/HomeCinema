"""Exercise the actual pinned Lampa torrent component on local synthetic data."""
import json, mimetypes, os, zipfile
from pathlib import Path
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Thread
from urllib.parse import urlparse, parse_qs
from playwright.sync_api import sync_playwright

source = os.environ.get("HC_LAMPA_SOURCE") == "1"
apk = None if source else zipfile.ZipFile("tv/build/outputs/apk/release/tv-release.apk")
def asset(path):
    if source:
        return (Path("tv/src/main/assets")/path if path in ("bridge.js","search_more.js") else Path("tv/generated/assets/lampa")/path).read_bytes()
    return apk.read(("assets/" if path in ("bridge.js","search_more.js") else "assets/lampa/")+path)

profile=dict(rev=99,embedded=True,searchContinuation=True,parser="http://127.0.0.1:19696",torr="",plugins=[],online=False)
calls={"search":0,"more":0,"clear":0}
handles={}
def row(n):
    return dict(protocol="torrent",title="Fixture video "+str(n)+" 1080p",indexer="Local fixture",size=1000000000,
                publishDate="2026-01-01T00:00:00Z",seeders=n+1,leechers=1,downloadUrl="magnet:?xt=urn:btih:"+str(n)*40)
class App(BaseHTTPRequestHandler):
    def log_message(self,*args):pass
    def do_GET(self):
        path=urlparse(self.path).path.lstrip("/")
        group=self.headers.get("X-Node01-Search-Group","")
        status=200
        if path=="profile.js":
            body=("window.hcProfile="+json.dumps(profile)+";").encode();mime="application/javascript"
        elif path=="api/v1/search":
            calls["search"]+=1
            if len(group)!=32:
                body=json.dumps([row(1)]).encode()
            else:
                handle=("%032x"%calls["search"]);handles[handle]=group
                query=parse_qs(urlparse(self.path).query).get("query",[""])[0]
                rows=[] if query=="Zero" else [row(1),row(3)] if query=="Дубль" else [row(1)]
                body=json.dumps(dict(rows=rows,more=handle,answered=0,total=0)).encode()
            mime="application/json"
        elif path=="hc-search-more":
            calls["more"]+=1
            handle=self.headers.get("X-Node01-Search-Handle","")
            if handles.pop(handle,None)!=group:
                status=403;body=b"{}"
            else:
                body=json.dumps(dict(rows=[row(1),row(2)],more="",answered=0,total=0)).encode()
            mime="application/json"
        elif path=="hc-search-clear":
            calls["clear"]+=1
            for key in list(handles):
                if handles[key]==group:handles.pop(key)
            body=b"{}";mime="application/json"
        else:
            try: body=asset(path)
            except (KeyError,FileNotFoundError,IsADirectoryError):
                self.send_error(404);return
            mime=mimetypes.guess_type(path)[0] or "application/octet-stream"
        self.send_response(status);self.send_header("Content-Type",mime);self.send_header("Content-Length",str(len(body)));self.send_header("Cache-Control","no-store");self.end_headers()
        try:self.wfile.write(body)
        except (BrokenPipeError,ConnectionResetError):pass

with ThreadingHTTPServer(("127.0.0.1",0),App) as server:
    thread=Thread(target=server.serve_forever,daemon=True);thread.start()
    base=f"http://127.0.0.1:{server.server_port}"
    try:
        with sync_playwright() as pw, pw.chromium.launch(executable_path=os.environ.get("CHROME"),args=["--no-sandbox"]) as browser:
            page=browser.new_page(viewport={"width":1280,"height":720})
            page.route("**/*",lambda route:route.continue_() if route.request.url.startswith(base+"/") else route.abort())
            page.add_init_script("window.Node01Trace={event:function(){}};")
            page.goto(base+"/index.html")
            page.wait_for_function("window.hcResult==='ok' && window.Lampa && window.appready && window.Node01SearchMore",timeout=30000)
            page.wait_for_timeout(5000)
            page.evaluate("""()=>{Lampa.Storage.set('parser_use','true');Lampa.Storage.set('parser_torrent_type','prowlarr');Lampa.Storage.set('parser_use_link','one');Lampa.Storage.set('prowlarr_url',location.origin);Lampa.Storage.set('prowlarr_key','');Lampa.Storage.set('parse_timeout','30');
            Lampa.Activity.push({url:'',title:'Fixture search',component:'torrents',search:'Fixture',movie:{id:12345,title:'Fixture',original_title:'Fixture',genres:[],original_language:'en',release_date:'2026-01-01',runtime:100,source:'tmdb'},page:1});}""")
            try:
                page.wait_for_selector(".activity--active .node01-more.selector:visible",timeout=15000)
                assert page.locator(".activity--active .torrent-item").count()==1
                assert calls=={"search":1,"more":0,"clear":0},calls
                # Use the pinned component's actual D-pad enter event.
                page.locator(".activity--active .node01-more.selector:visible").evaluate("(el)=>$(el).trigger('hover:enter')")
                page.wait_for_function("Array.from(document.querySelectorAll('.activity--active .torrent-item')).filter(x=>x.getClientRects().length).length===2",timeout=10000)
                assert calls["search"]==1 and calls["more"]==1,calls
                assert page.locator(".activity--active .node01-more.selector").count()==0
                assert page.locator(".activity--active .node01-more").inner_text().strip()=="Новых готовых ссылок: 1"
                print("Actual pinned Lampa component: one search, explicit continue, 1→2 unique rows, original retained, no repeated search")
                # Pinned Lampa keeps prior activity slides attached and CSS-transforms
                # them offscreen; Playwright :visible alone includes those slides.
                def open_search(name,original,ident):
                    page.evaluate("""p=>Lampa.Activity.push({url:'',title:'Fixture '+p[0],component:'torrents',search:p[1],movie:{id:p[2],title:p[0],original_title:p[1],genres:[],original_language:'en',release_date:'2026-01-01',runtime:100,source:'tmdb'},page:1})""",[name,original,ident])
                    page.wait_for_selector(".activity--active .node01-more.selector:visible",timeout=15000)
                # No initial playable rows must not hide continuation behind the
                # normal empty component or replace its start callback.
                open_search("Zero","Zero",12346)
                assert page.locator(".activity--active .torrent-item:visible").count()==0
                assert page.locator(".activity:not(.activity--active) .torrent-item").count()>=2
                assert calls["search"]==2
                page.locator(".activity--active .node01-more.selector:visible").evaluate("(el)=>$(el).trigger('hover:enter')")
                page.wait_for_function("Array.from(document.querySelectorAll('.activity--active .torrent-item')).filter(x=>x.getClientRects().length).length===2",timeout=10000)
                assert calls["search"]==2 and calls["more"]==2,calls
                # Real starter-pack wrapper, primary and alternate names, one
                # component/group. The two continuations remain independent.
                raw=Path("lib/starter_pack.dart").read_text()
                script=raw.split("const smartSearchScript = r'''",1)[1].split("'''",1)[0]
                page.evaluate(script)
                open_search("Дубль","Fixture",12347)
                assert calls["search"]==4,calls
                assert page.locator(".activity--active .torrent-item:visible").count()==2
                page.locator(".activity--active .node01-more.selector:visible").evaluate("(el)=>$(el).trigger('hover:enter')")
                page.wait_for_function("Array.from(document.querySelectorAll('.activity--active .torrent-item')).filter(x=>x.getClientRects().length).length===3",timeout=10000)
                assert calls["more"]==3 and calls["search"]==4
                page.wait_for_selector(".activity--active .node01-more.selector:visible",timeout=5000)
                page.locator(".activity--active .node01-more.selector:visible").evaluate("(el)=>$(el).trigger('hover:enter')")
                page.wait_for_function("!document.querySelector('.activity--active .node01-more.selector')",timeout=10000)
                assert calls["search"]==4 and calls["more"]==4 and page.locator(".activity--active .torrent-item:visible").count()==3,calls
                print("Actual pinned Lampa: zero initial rows, two name variants, two one-shot continuations, deduplication, no automatic search")
            except Exception:
                print("browser fixture failure counts",calls,"visible text",page.locator("body").inner_text()[-2000:],flush=True);raise
    finally:
        server.shutdown();thread.join(timeout=3)
