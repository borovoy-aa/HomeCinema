"""Load the actual bundled Lampa build offline in Chromium and verify storage."""
from playwright.sync_api import sync_playwright
from pathlib import Path
import json,mimetypes,os,zipfile
from urllib.parse import urlparse
profile=dict(rev=4,parser='http://192.168.10.5:9696',torr='http://192.168.10.5:8090',plugins=[{}])
apk=zipfile.ZipFile('tv/build/outputs/apk/release/tv-release.apk')
def intercept(route):
    parsed=urlparse(route.request.url)
    if parsed.hostname!='localhost':
        return route.abort()
    path=parsed.path.lstrip('/')
    if path=='profile.js':
        return route.fulfill(body='window.hcProfile='+json.dumps(profile)+';',content_type='application/javascript')
    if path=='addon/0':
        return route.fulfill(body='window.snapshotLoaded=true;',content_type='application/javascript')
    try:
        data=apk.read(('assets/' if path=='bridge.js' else 'assets/lampa/')+path)
        route.fulfill(body=data,content_type=mimetypes.guess_type(path)[0] or 'application/octet-stream')
    except KeyError:
        route.fulfill(status=404,body='')
with sync_playwright() as pw:
    with pw.chromium.launch(executable_path=os.environ.get("CHROME"),args=['--no-sandbox']) as browser:
        p=browser.new_page()
        p.on('pageerror',lambda e: print('Page error',str(e)[:128]))
        p.route('**/*',intercept)
        p.goto('http://localhost/index.html')
        p.wait_for_function('window.hcResult==="ok" && window.snapshotLoaded',timeout=20000)
        actual=p.evaluate("""()=>['torrserver_url','parser_use','parser_torrent_type','prowlarr_url','prowlarr_key'].map(k=>Lampa.Storage.field(k))""")
        print(actual)
        assert actual==[profile['torr'],True,'prowlarr','http://localhost','']
        assert str(p.evaluate("Lampa.Storage.field('parse_timeout')")) == '30'
        p.evaluate("localStorage.setItem('hc_test_personal','kept')")
        profile.update(rev=5,plugins=[],parser='',torr='')
        p.reload()
        p.wait_for_function('window.hcResult==="ok" && window.Lampa',timeout=20000)
        assert p.evaluate("!window.snapshotLoaded && !Lampa.Storage.field('parser_use') && !Lampa.Storage.field('torrserver_url') && localStorage.getItem('hc_test_personal')==='kept'")
        print("Profile change, extension removal, personal storage OK")
