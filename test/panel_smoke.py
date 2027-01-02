"""Bundled responsive Panel UI, only mocked local API. Real HTTPS is tested in PanelHttpTest."""
import json,os,subprocess
from pathlib import Path
import zipfile
from playwright.sync_api import sync_playwright

source_mode=os.environ.get("HC_LAMPA_SOURCE")=="1"
apk=None if source_mode else zipfile.ZipFile("android/app/build/outputs/apk/release/app-release.apk")
base="https://node01.test"
state={"paired":False,"admin":True,"online":False,"fail":False,"autoBoot":True,"nativeMetrics":True,"nativeTorrent":True,"guard":False,"critical":False,"emptyTvs":False}
subprocess.run(["node","--test","test/ux_web_status.js"],check=True)
commands=[]
status_gets=[]
cast_posts=[]
cold_failure=False
pulse_requests=[]
def intercept(route):
    req=route.request
    if not req.url.startswith(base+"/"):return route.abort()
    path=req.url[len(base):]
    if path in ("/panel/","/panel/app.js","/panel/style.css","/panel/onest.ttf"):
        name="index.html" if path=="/panel/" else path.rsplit("/",1)[-1]
        mime={"index.html":"text/html","app.js":"application/javascript","style.css":"text/css","onest.ttf":"font/ttf"}[name]
        data=(Path("android/app/src/main/assets/panel")/name).read_bytes() if source_mode else apk.read("assets/panel/"+name)
        if name=="app.js":
            for module in ("cast.js","queue.js"):
                data+=b"\n"+((Path("android/app/src/main/assets/panel")/module).read_bytes() if source_mode else apk.read("assets/panel/"+module))
        return route.fulfill(body=data,content_type=mime)
    if path=="/panel/api/pair":
        assert req.method=="POST" and json.loads(req.post_data)["code"]=="12345678"
        state["paired"]=True
        return route.fulfill(json={"admin":state["admin"]})
    if path=="/panel/api/status":
        status_gets.append(1)
        if cold_failure:return route.fulfill(status=503,body="Unavailable")
        if not state["paired"]:return route.fulfill(status=401,body="Pair needed")
        if state["fail"]:return route.fulfill(status=503,body="Offline")
        return route.fulfill(json={"gateway":True,"torrent":True,"parser":False,"parserWanted":True,
          "online":state["online"],"onlineWanted":state["online"],"onlineBusy":False,
          "freshTvs":1,"linkedTvs":1,"sampleAgeSec":12,"freeMb":12000,"rssMb":300,
          "ramFreeMb":1400,"ramTotalMb":4096,"cpu":4.0,"batteryPercent":80,"batteryTemp":32.5,
          "tvs":[] if state["emptyTvs"] else [{"name":"<img> TCL","linked":True,"recent":True,"selected":True,"connection":"recent","seenAgeSec":1,"clientCode":15,"expectedRevision":8,"lastAckRevision":8,"lastAckAgeSec":2,"profileState":"confirmed","lanMbps":45.5,"toolbox":{"brand":"TCL","model":"Fixture","android":"11","ramAvailableKb":1024000,"ramTotalKb":2048000,"diskAvailableKb":4096000,"diskTotalKb":8192000,"backend":"rust","ageSec":12}},{"name":"Старый ТВ","linked":True,"recent":False,"connection":"stale","seenAgeSec":220,"profileState":"stale","expectedRevision":8,"lastAckRevision":7}],
          "csrf":"synthetic-csrf","admin":state["admin"],"autoBoot":state["autoBoot"],"nativeMetrics":state["nativeMetrics"],"nativeTorrent":state["nativeTorrent"],
          "health":{"enabled":state["guard"],"severity":"critical" if state["critical"] else "ok","critical":1 if state["critical"] else 0,"warning":0,"known":63,"backend":"rust","deferred":state["guard"] and state["critical"]},
          "history":[{"ageSec":60,"cpu":4,"rssMb":300},{"ageSec":12,"cpu":8,"rssMb":310}]})
    if path.startswith("/panel/api/cast-"):
        assert state["paired"] and state["admin"] and req.headers["x-node01-csrf"]=="synthetic-csrf"
        cast_posts.append(path)
        return route.fulfill(status=503,body="Unavailable")
    if path=="/panel/api/pulse":
        assert state["paired"] and state["admin"]
        pulse_requests.append(1)
        return route.fulfill(json={"available":True,"at":1700000000100,"observations":2,"warnings":1,"errors":1,
          "events":[{"at":1700000000000,"slot":1,"category":"playback","level":1,"title":"Буферизация","detail":"Завершено за 3.0 с"},
          {"at":1700000000001,"slot":0,"category":"search","level":2,"title":"Ошибка запроса Prowlarr","detail":"10 мс"}]})
    if path=="/panel/api/command":
        assert state["admin"] and req.headers["x-node01-csrf"]=="synthetic-csrf"
        command=json.loads(req.post_data)["command"];commands.append(command)
        if command in ("START_ONLINE","STOP_ONLINE"):state["online"]=command=="START_ONLINE"
        if command.startswith("AUTOBOOT_"):state["autoBoot"]=command=="AUTOBOOT_ON"
        if command.startswith("HEALTH_"):state["guard"]=command=="HEALTH_ON"
        return route.fulfill(json={"accepted":True})
    if path=="/panel/api/logs":
        assert state["admin"]
        return route.fulfill(body="redacted fixture",content_type="text/plain",headers={"Content-Disposition":"attachment; filename=NODE01-diagnostics.txt"})
    if path=="/panel/api/logout":
        assert req.headers["x-node01-csrf"]=="synthetic-csrf"
        state["paired"]=False
        return route.fulfill(json={"ok":True})
    return route.fulfill(status=404,body="")

with sync_playwright() as pw:
    with pw.chromium.launch(executable_path=os.environ.get("CHROME"),args=["--no-sandbox"]) as browser:
        page=browser.new_page(viewport={"width":360,"height":780},device_scale_factor=2)
        errors=[]
        page.on("pageerror",lambda e:errors.append(str(e)))
        page.route("**/*",intercept)
        cold_failure=True
        page.goto(base+"/panel/")
        retry=page.get_by_role("button",name="Проверить ещё раз")
        retry.wait_for()
        assert not page.locator("#pair").is_visible() and not page.locator("#dashboard").is_visible()
        assert page.evaluate("timer===null") and len(status_gets)==1
        page.screenshot(path="build/panel-cold-recovery.png",full_page=True)
        cold_failure=False
        retry.focus()
        page.keyboard.press("Enter")
        page.get_by_role("heading",name="Подключить браузер").wait_for()
        assert commands==[] and cast_posts==[] and len(status_gets)==2
        page.locator("#code").fill("12345678")
        page.get_by_role("button",name="Подключиться").click()
        page.get_by_role("heading",name="Станция в сети").wait_for()
        page.evaluate("document.fonts.ready")
        assert page.evaluate("document.fonts.check('16px Onest', 'Ёё0123') && Array.from(document.fonts).some(f => f.family === 'Onest' && f.status === 'loaded')")
        assert page.get_by_text("CPU NODE01 · все ядра",exact=True).is_visible()
        page.screenshot(path="build/panel-monitor.png",full_page=True)
        page.locator("[data-panel-view=television]").click()
        assert not page.get_by_text("CPU NODE01 · все ядра",exact=True).is_visible()
        assert page.get_by_text("<img> TCL",exact=True).is_visible()
        assert page.locator("#tv-list img").count()==0
        assert page.get_by_text("Выбран в приложении",exact=True).is_visible()
        assert page.get_by_text("15 · сообщил ТВ",exact=True).is_visible()
        assert page.get_by_text("Подтверждён",exact=True).is_visible()
        assert page.get_by_text("Ответ устарел",exact=True).is_visible()
        assert page.get_by_text("Последний ответ о профиле устарел",exact=True).is_visible()
        assert page.get_by_text("Последний LAN-тест телефон → ТВ: 45.5 Мбит/с").is_visible()
        assert page.get_by_text("Паспорт: TCL · Fixture · Android 11").is_visible()
        assert page.get_by_text("RAM доступно 1000 МБ / 2000 МБ",exact=False).is_visible()
        assert page.evaluate("document.documentElement.scrollWidth<=innerWidth")
        assert pulse_requests==[]
        page.screenshot(path="build/panel-tv.png",full_page=True)
        page.locator("[data-panel-view=settings]").click()
        page.get_by_role("button",name="Обновить Pulse").click()
        page.get_by_text("Буферизация",exact=True).wait_for()
        assert page.get_by_text("Ошибка запроса Prowlarr",exact=True).is_visible()
        page.locator("#pulse-filter").select_option("search")
        assert page.get_by_text("Буферизация",exact=True).count()==0
        assert pulse_requests==[1]
        page.screenshot(path="build/panel-mobile.png",full_page=True)
        page.locator("[data-panel-view=cinema]").click()
        page.get_by_role("button",name="Запустить онлайн").click()
        page.get_by_role("button",name="Остановить онлайн").wait_for()
        assert commands==["START_ONLINE"]
        page.on("dialog",lambda dialog:dialog.accept())
        page.get_by_role("button",name="Остановить онлайн").click()
        page.get_by_role("button",name="Запустить онлайн").wait_for()
        assert commands==["START_ONLINE","STOP_ONLINE"]
        page.locator("[data-panel-view=settings]").click()
        page.get_by_role("button",name="Выключить",exact=True).click()
        page.get_by_role("button",name="Включить",exact=True).wait_for()
        assert commands[-1]=="AUTOBOOT_OFF"
        page.get_by_role("button",name="Включить защиту").click()
        page.get_by_role("button",name="Выключить защиту").wait_for()
        assert commands[-1]=="HEALTH_ON"
        state["critical"]=True
        page.locator("[data-panel-view=monitor]").click()
        page.get_by_role("button",name="Обновить состояние").click()
        page.get_by_text("Критическая нагрузка",exact=True).wait_for()
        assert page.locator("[data-command=START_ONLINE]").is_disabled()
        assert page.get_by_text("Критично: Температура батареи").is_visible()
        page.locator("[data-panel-view=settings]").click()
        page.get_by_role("button",name="Выключить защиту").click()
        page.get_by_role("button",name="Включить защиту").wait_for()
        assert commands[-1]=="HEALTH_OFF"
        assert page.locator("[data-command=START_ONLINE]").is_enabled()
        state["critical"]=False
        with page.expect_download() as download:
            page.get_by_role("button",name="Выгрузить журнал").click()
        assert download.value.suggested_filename=="NODE01-diagnostics.txt"

        page.locator("[data-panel-view=monitor]").click()
        def chart_pixels():
            return page.evaluate("""() => ['cpu-chart','rss-chart'].map(id => {
                const c = document.getElementById(id);
                return c.getContext('2d').getImageData(0,0,c.width,c.height).data.some((v,i) => i%4===3 && v>0);
            })""")
        assert chart_pixels()==[True,True]
        state["fail"]=True
        page.locator("[data-panel-view=television]").click()
        page.get_by_role("button",name="Обновить состояние").click()
        page.get_by_text("Нет связи",exact=True).wait_for()
        assert page.get_by_text("Снимок устарел: текущая связь и профиль неизвестны.").is_visible()
        assert page.locator("[data-command=START_ONLINE]").is_disabled()
        assert page.locator("#gateway").inner_text()=="Неизвестно"
        assert page.locator("#guard-state").inner_text()=="Нет свежего замера"
        page.locator("[data-panel-view=monitor]").click()
        assert chart_pixels()==[False,False]
        for width,height in ((320,640),(360,780),(1000,750)):
            page.set_viewport_size({"width":width,"height":height})
            page.locator("[data-panel-view=streams]").click()
            assert page.locator("#cast-create").is_disabled() and page.locator("#cast-join").is_disabled()
            page.locator("#cast-create").dispatch_event("click")
            assert page.evaluate("document.documentElement.scrollWidth<=innerWidth") and not cast_posts
        page.screenshot(path="build/panel-stale-streams.png",full_page=True)
        page.set_viewport_size({"width":360,"height":780})
        state["fail"]=False
        retry.focus()
        page.keyboard.press("Enter")
        page.get_by_text("Связь есть",exact=True).wait_for()
        assert page.locator("[data-panel-view=streams]").get_attribute("aria-pressed")=="true"
        assert page.locator("#cast-create").is_enabled()
        page.locator("#cast-create").click()
        page.get_by_text("Не удалось создать код.",exact=False).wait_for()
        assert cast_posts==["/panel/api/cast-create"]
        page.locator("[data-panel-view=television]").click()
        state["emptyTvs"]=True
        page.get_by_role("button",name="Обновить состояние").click()
        page.get_by_text("Нет сохранённых ТВ",exact=True).wait_for()
        state["emptyTvs"]=False
        page.get_by_role("button",name="Выйти").click()
        page.get_by_role("heading",name="Подключить браузер").wait_for()
        state["admin"]=False
        page.locator("#code").fill("12345678")
        page.get_by_role("button",name="Подключиться").click()
        page.locator("#role").wait_for()
        assert page.locator("#role").inner_text()=="Только просмотр"
        assert page.get_by_role("button",name="Запустить онлайн").count()==0
        page.locator("[data-panel-view=television]").click()
        assert page.get_by_text("Подтверждён",exact=True).is_visible()
        assert page.locator("#tv-list button").count()==0
        assert not page.get_by_role("button",name="Включить защиту").is_visible()
        page.locator("[data-panel-view=files]").click()
        assert not page.locator(".hero").is_visible()
        assert page.locator(".reader-note").is_visible() and not page.locator("#drop-card").is_visible()
        page.locator("[data-panel-view=settings]").click()
        assert not page.locator("#pulse-card").is_visible() and pulse_requests==[1]
        assert not errors,errors
        print("Panel UI: responsive mobile viewport, explicit login, TV metrics, command and confirmation, stale controls, logout and read-only role")
