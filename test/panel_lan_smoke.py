"""Mocked browser LAN transfer; exact bytes, cancellation, role and no background requests."""
import json, os
from pathlib import Path
from playwright.sync_api import sync_playwright

base="https://node01.test"
size=8*1024*1024
state={"admin":True,"partial":False}
requests=[]
def intercept(route):
    req=route.request
    if not req.url.startswith(base+"/"): return route.abort()
    path=req.url[len(base):]
    if path in ("/panel/","/panel/app.js","/panel/style.css","/panel/onest.ttf"):
        name="index.html" if path=="/panel/" else path.rsplit("/",1)[-1]
        mime={"index.html":"text/html","app.js":"application/javascript","style.css":"text/css","onest.ttf":"font/ttf"}[name]
        return route.fulfill(body=(Path("android/app/src/main/assets/panel")/name).read_bytes(),content_type=mime)
    if path=="/panel/api/status":
        return route.fulfill(json={"gateway":True,"torrent":True,"parser":True,"online":False,
          "freshTvs":0,"linkedTvs":0,"tvs":[],"history":[],"csrf":"fixture-csrf","admin":state["admin"]})
    if path=="/panel/api/lan-test":
        assert state["admin"] and req.method=="POST" and req.headers["x-node01-csrf"]=="fixture-csrf"
        assert json.loads(req.post_data)=={}
        requests.append(1)
        body=b"x"*(1 if state["partial"] else size)
        return route.fulfill(body=body,content_type="application/octet-stream",headers={"Content-Length":str(len(body)),"Content-Encoding":"identity","Cache-Control":"no-store"})
    return route.fulfill(status=404,body="")

with sync_playwright() as pw:
    with pw.chromium.launch(executable_path=os.environ.get("CHROME"),args=["--no-sandbox"]) as browser:
        page=browser.new_page(viewport={"width":390,"height":844},device_scale_factor=2)
        errors=[]
        page.on("pageerror",lambda e:errors.append(str(e)))
        page.route("**/*",intercept)
        page.goto(base+"/panel/")
        page.locator("#lan-start").wait_for()
        assert requests==[]
        page.locator("#lan-start").click()
        page.get_by_text("МиБ полностью",exact=False).wait_for()
        assert len(requests)==1 and "Мбит/с" in page.locator("#lan-result").inner_text()
        state["partial"]=True
        page.locator("#lan-start").click()
        page.get_by_text("Скорость не рассчитана.",exact=False).wait_for()
        assert len(requests)==2 and "Мбит/с" not in page.locator("#lan-result").inner_text()
        # A pending simulated fetch aborts on explicit cancel, no speed is shown.
        page.evaluate("""() => { const original=window.fetch; window.fetch=(url,opt)=>url.endsWith('lan-test')?new Promise((_,reject)=>opt.signal.addEventListener('abort',()=>reject(new Error('cancelled')),{once:true})):original(url,opt); }""")
        page.locator("#lan-start").click()
        page.locator("#lan-cancel").wait_for()
        page.locator("#lan-cancel").click()
        page.get_by_text("Тест отменён.",exact=False).wait_for()
        assert "Мбит/с" not in page.locator("#lan-result").inner_text()
        state["admin"]=False
        page.locator("#refresh").click()
        page.get_by_text("Только просмотр",exact=True).wait_for()
        assert not page.locator("#lan-card").is_visible() and len(requests)==2
        assert not errors,errors
        print("Panel LAN: explicit admin action, exact complete response, partial and cancellation no speed, no background request")
