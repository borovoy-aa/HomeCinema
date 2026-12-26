"""Load the actual bundled Lampa build offline in Chromium and verify storage."""
from playwright.sync_api import sync_playwright
from pathlib import Path
import json,mimetypes,os,zipfile
from urllib.parse import urlparse
profile=dict(rev=4,parser='http://192.168.10.5:9696',torr='http://192.168.10.5:8090',plugins=[{}])
source_mode=os.environ.get('HC_LAMPA_SOURCE')=='1'
apk=None if source_mode else zipfile.ZipFile('tv/build/outputs/apk/release/tv-release.apk')
def asset(path):
    if source_mode:
        return (Path('tv/src/main/assets')/path if path in ('bridge.js','search_more.js') else Path('tv/generated/assets/lampa')/path).read_bytes()
    return apk.read(('assets/' if path in ('bridge.js','search_more.js') else 'assets/lampa/')+path)
def intercept(route):
    parsed=urlparse(route.request.url)
    if parsed.hostname!='localhost':
        return route.abort()
    path=parsed.path.lstrip('/')
    if path=='profile.js':
        return route.fulfill(body='window.hcProfile='+json.dumps(profile)+';',content_type='application/javascript')
    if path=='hc-online/online.js':
        return route.fulfill(body='window.managedOnlineLoaded=true;',content_type='application/javascript')
    if path=='addon/0':
        return route.fulfill(body='window.snapshotLoaded=true;',content_type='application/javascript')
    if path=='addon/1':
        return route.fulfill(status=404,body='')
    try:
        data=asset(path)
        route.fulfill(body=data,content_type=mimetypes.guess_type(path)[0] or 'application/octet-stream')
    except (KeyError, FileNotFoundError, IsADirectoryError):
        route.fulfill(status=404,body='')
with sync_playwright() as pw:
    with pw.chromium.launch(executable_path=os.environ.get("CHROME"),args=['--no-sandbox']) as browser:
        p=browser.new_page()
        p.add_init_script("window.HomeCinemaExit={exit:function(){window.exitRequests=(window.exitRequests||0)+1;}}; window.traceEvents=[]; window.Node01Trace={event:function(){traceEvents.push(Array.from(arguments));}}")
        page_errors=[]
        p.on('pageerror', lambda e: page_errors.append(str(e)[:128]))
        p.route('**/*',intercept)
        p.goto('http://localhost/index.html')
        p.wait_for_function('window.hcResult==="ok" && window.snapshotLoaded',timeout=20000)
        actual=p.evaluate("""()=>['torrserver_url','parser_use','parser_torrent_type','prowlarr_url','prowlarr_key'].map(k=>Lampa.Storage.field(k))""")
        print(actual)
        assert actual==[profile['torr'],True,'prowlarr','http://localhost','']
        assert not p.evaluate("window.node01SearchMoreReady")
        assert str(p.evaluate("Lampa.Storage.field('parse_timeout')")) == '30'
        assert p.evaluate("window.hcAddonStatus()") == [1]
        profile.update(rev=5,plugins=[{},{}])
        p.reload()
        p.wait_for_function('window.hcResult==="error" && window.snapshotLoaded',timeout=20000)
        assert p.evaluate("window.hcAddonStatus()") == [1,2]
        print("Actual add-on loading status distinguishes a loaded script and HTTP failure")
        # Execute the exact runtime fadeTo function with genuine zero-size canvases.
        code=asset('app.min.js').decode()
        start=code.index('  function fadeTo(new_bg) {')
        end=code.index('  /**',start)
        fade=code[start:end]
        assert p.evaluate('''source=>{
            const a=document.createElement('canvas'),b=document.createElement('canvas'),dst=document.createElement('canvas');
            a.width=0;a.height=0;b.width=8;b.height=8;dst.width=8;dst.height=8;
            const ctx=b.getContext('2d');ctx.fillStyle='#ff0000';ctx.fillRect(0,0,8,8);
            const background={fade:{ctx:dst.getContext('2d')},two:{canvas:[a]}};
            const apply=new Function('background','view','requestAnimationFrame',source+'; return fadeTo;');
            apply(background,'one',callback=>callback())({canvas:[b]});
            const pixel=dst.getContext('2d').getImageData(0,0,1,1).data;
            b.width=0;apply(background,'one',callback=>callback())({canvas:[b]});
            return pixel[0]===255 && pixel[3]===255;
        }''',fade)
        print("Zero-size background canvas skips invalid frame; valid new background renders")
        p.evaluate("localStorage.setItem('hc_test_personal','kept')")
        profile.update(rev=6,plugins=[],parser='',torr='',online=True)
        p.reload()
        p.wait_for_function('window.hcResult==="ok" && window.Lampa',timeout=20000)
        assert p.evaluate("window.managedOnlineLoaded && !window.snapshotLoaded && !Lampa.Storage.field('parser_use') && !Lampa.Storage.field('torrserver_url') && localStorage.getItem('hc_test_personal')==='kept'")
        print("Profile change, managed online script, extension removal, personal storage OK")
        p.evaluate("""()=>{
            const button=document.createElement('button');button.setAttribute('data-action','search');
            button.textContent='private input should never be logged';document.body.append(button);button.click();
            const video=document.createElement('video');document.body.append(video);
            video.dispatchEvent(new Event('waiting'));button.remove();video.remove();
        }""")
        assert p.evaluate("traceEvents.some(x=>x[0]===1&&x[1]===4) && traceEvents.some(x=>x[0]===3&&x[1]===6)")
        assert not p.evaluate("JSON.stringify(traceEvents).includes('private input')")
        print("TV click and playback diagnostics use numeric events, not private text")

        # Exercise the actual exit action from the pinned Lampa bundle, not just the helper.
        # With all external traffic blocked, Lampa can still be at its startup
        # screen. Initialize the actual activity subsystem so its exit callback
        # is registered, and test the confirmation without remote UI services.
        p.evaluate("""()=>{
            if(!window.appready) { Lampa.Head.init(); Lampa.Background.init(); Lampa.Activity.init(); Lampa.Screensaver.init(); }
            Lampa.Storage.set('platform','');
        }""")
        p.wait_for_timeout(2200)
        p.evaluate("""()=>{
            var original=Lampa.Select.show;
            var handled=false;
            Lampa.Select.show=function(options){
                var exit=options.items&&options.items.find(x=>x.out===true);
                if(exit){handled=true;options.onSelect(exit);}
                else original.apply(this,arguments);
            };
            Lampa.Activity.listener.send('backward',{count:1});
            Lampa.Select.show=original;
            if(!handled)throw Error('Actual exit handler did not open');
        }""")
        assert p.evaluate("window.exitRequests") == 1
        assert not page_errors, page_errors
        print("Lampa exit reached the native exit bridge exactly once")

# Run the independent bundled phone-panel browser smoke in the same CI stage.
# All HTTP traffic is intercepted by the fixture in panel_smoke.py.
import runpy
runpy.run_path("test/panel_smoke.py",run_name="__main__")
runpy.run_path("test/panel_lan_smoke.py",run_name="__main__")
