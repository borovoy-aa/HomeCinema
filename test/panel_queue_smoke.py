"""Local browser queue proof with mocked server consent and exact payload SHA."""
import hashlib,json,os
from pathlib import Path
from playwright.sync_api import sync_playwright

base="https://node01.test"
state={"admin":True,"approved":False,"done":False}
name="fixture.png";data=b"\x89PNG\r\n\x1a\n"+b"fixture-data"*12
queue="a"*43;ticket="b"*43;events=[]
assets=Path("android/app/src/main/assets/panel")
def view():
    return {"available":True,"id":queue,"bytes":len(data),"approved":state["approved"],"busy":False,
            "items":[{"index":0,"name":name,"mime":"image/png","bytes":len(data),
                      "status":"done" if state["done"] else "ready" if state["approved"] else "pending"}]}
def intercept(route):
    req=route.request
    if not req.url.startswith(base+"/"):return route.abort()
    path=req.url[len(base):]
    if path in ("/panel/","/panel/app.js","/panel/style.css","/panel/onest.ttf"):
        filename="index.html" if path=="/panel/" else path.rsplit("/",1)[-1]
        payload=(assets/filename).read_bytes()
        if filename=="app.js":payload+=b"\n"+(assets/"queue.js").read_bytes()
        return route.fulfill(body=payload,content_type={"index.html":"text/html","app.js":"application/javascript","style.css":"text/css","onest.ttf":"font/ttf"}[filename])
    if path=="/panel/api/status":return route.fulfill(json={"gateway":True,"torrent":True,"parser":True,"online":False,"freshTvs":0,"linkedTvs":0,"tvs":[],"history":[],"csrf":"fixture","admin":state["admin"]})
    if not path.startswith("/panel/api/queue-"):return route.fulfill(status=404)
    assert state["admin"] and req.headers["x-node01-csrf"]=="fixture"
    method=path.split("queue-")[-1];events.append(method)
    if method=="request":
        assert json.loads(req.post_data)=={"items":[{"name":name,"mime":"image/png","bytes":len(data)}]}
        return route.fulfill(json=view())
    if method=="status":return route.fulfill(json=view())
    if method=="prepare":
        assert state["approved"] and json.loads(req.post_data)=={"id":queue,"index":0,"name":name,"mime":"image/png","bytes":len(data),"sha256":hashlib.sha256(data).hexdigest()}
        return route.fulfill(json={"ticket":ticket,"timeoutMs":5000})
    if method=="upload":
        assert req.headers["x-node01-queue-id"]==queue and req.headers["x-node01-queue-ticket"]==ticket
        assert req.post_data_buffer==data
        state["done"]=True;return route.fulfill(json={"received":len(data)})
    return route.fulfill(status=404)

with sync_playwright() as pw:
    with pw.chromium.launch(executable_path=os.environ.get("CHROME"),args=["--no-sandbox"]) as browser:
        page=browser.new_page(viewport={"width":390,"height":844})
        errors=[];page.on("pageerror",lambda e:errors.append(str(e)));page.route("**/*",intercept)
        page.goto(base+"/panel/")
        page.locator("[data-panel-view=files]").click()
        page.locator("#queue-files").set_input_files({"name":name,"mimeType":"image/png","buffer":data})
        page.locator("#queue-request").click()
        page.get_by_text("На телефоне откройте",exact=False).wait_for()
        assert page.locator("#queue-start").is_disabled() and events==["request"]
        state["approved"]=True;page.locator("#queue-refresh").click()
        page.get_by_text("Разрешение получено",exact=False).wait_for()
        page.locator("#queue-start").click()
        page.get_by_text("Очередь завершена",exact=False).wait_for()
        assert events==["request","status","prepare","upload","status"],events
        assert not errors,errors
        state["admin"]=False;page.locator("#refresh").click()
        page.locator("#queue-card").wait_for(state="hidden")
        print("Panel queue browser: explicit manifest, phone consent, bounded hash, exact XHR bytes, reader hidden")
