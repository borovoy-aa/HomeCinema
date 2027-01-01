"""Offline desktop/mobile reader UX. Intercept every URL; no real client/session."""
import hashlib
import json
import os
import subprocess
from pathlib import Path
from playwright.sync_api import sync_playwright

root = Path(__file__).resolve().parents[2]
assets = root / 'android/app/src/main/assets/panel'
out = Path(os.environ.get('NODE01_UI_OUT', root/'build/acceptance-ui'))/'panel'
out.mkdir(parents=True, exist_ok=True)
sha = subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=root, text=True).strip()
origin = 'https://node01.invalid'
static = {'/panel/': ('index.html','text/html'), **{'/panel/'+n:(n,t) for n,t in
          [('app.js','application/javascript'),('style.css','text/css'),('onest.ttf','font/ttf')]}}
manifest = []
with sync_playwright() as pw:
    with pw.chromium.launch(executable_path=os.environ.get('CHROME') or None) as browser:
        for w,h in [(360,740),(1000,750)]:
            p = browser.new_page(viewport={'width': w, 'height': h}, service_workers='block',locale='ru')
            calls, errors, unexpected = [], [], []
            online = True
            def handle(route):
                u, m = route.request.url, route.request.method
                if u.startswith(origin):
                    path = u[len(origin):]
                    if path in static and m=='GET':
                        n,t=static[path]; return route.fulfill(body=(assets/n).read_bytes(),content_type=t)
                    if path=='/panel/api/status' and m=='GET':
                        calls.append(path)
                        if not online: return route.fulfill(status=503, body='fixture')
                        return route.fulfill(json={'admin': False,'gateway':True,'torrent':True,'parser':False,
                          'csrf':'fixture-only-reader','parserWanted':True,'online':False,'freshTvs':0,'linkedTvs':1,'tvs':[
                          {'name':'TCL · Длинное название телевизора в гостиной','connection':'stale',
                           'linked':True,'recent':False,'selected':True,'profileState':'stale','seenAgeSec':500}]})
                unexpected.append([m,u]);return route.abort()
            p.route('**/*',handle)
            p.on('pageerror',lambda e: errors.append(str(e)))
            p.goto(origin+'/panel/')
            p.locator('#role').get_by_text('Только просмотр').wait_for()
            p.evaluate('document.fonts.ready')
            for view in ['monitor','cinema','television','files','streams','settings']:
                p.locator('[data-panel-view='+view+']').click()
                assert p.evaluate('document.documentElement.scrollWidth <= innerWidth'),(view,'horizontal overflow')
                assert p.locator('[data-command]:visible').count()==0,(view,'administrative control exposed')
                if view=='television':
                    assert p.get_by_text('TCL · Длинное название телевизора в гостиной',exact=True).is_visible()
                    assert p.locator('#tv-list button:visible').count()==0
                if view=='files':
                    assert p.locator('.reader-note').is_visible() and not p.locator('#drop-card').is_visible()
                if view=='settings': assert not p.locator('#pulse-card').is_visible()
                rec=dict(sha=sha, viewport=[w,h],role='reader',surface='Chromium with intercepted local fixture',
                         state=view,screen=None,version=browser.version)
                if view in ('television','files'):
                    name=f'{w}-{view}.png'
                    p.screenshot(path=str(out/name),animations='disabled')
                    rec.update(screen=name,sha256=hashlib.sha256((out/name).read_bytes()).hexdigest())
                manifest.append(rec)
            p.locator('[data-panel-view=television]').click()
            for ok in (False,True):
                online=ok;p.get_by_role('button',name='Обновить состояние').click()
                p.get_by_text('Связь есть' if ok else 'Нет связи',exact=True).wait_for()
                if not ok: assert p.get_by_text('Снимок устарел: текущая связь и профиль неизвестны.').is_visible()
                assert p.locator('#tv-list button:visible').count()==0
            assert not errors and not unexpected and len(calls)>=3,(errors,unexpected,calls)
            manifest.append(dict(sha=sha,viewport=[w,h],role='reader',state='503 → recovered',
                                 screen=None,apiCalls=calls,unexpectedRequests=unexpected))
            p.close()
(out/'manifest.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2))
print(f'Reader panel: {len(manifest)} observations, 4 PNGs; manifests: {out}')
