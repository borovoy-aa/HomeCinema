"""Loopback-only real browser playback of synthetic local video through PanelCast.
Fixture certificate is self-signed; browser exception is restricted to this fixture."""
import json, os, subprocess, tempfile, pathlib, time
from playwright.sync_api import sync_playwright

def played(page,seconds,timeout=20):
    deadline=time.monotonic()+timeout
    while time.monotonic()<deadline:
        if page.locator('#cast-video').evaluate('v=>v.currentTime')>seconds: return
        page.wait_for_timeout(100)
    raise AssertionError('video did not advance: '+page.locator('#cast-result').inner_text())

ROOT=pathlib.Path(__file__).resolve().parents[1]
os.chdir(ROOT)
d=ROOT/'build/java-test'
j='build/intermediates/javac/release/compileReleaseJavaWithJavac/classes'
sdk=os.environ.get('ANDROID_JAR',os.path.join(os.environ['ANDROID_HOME'],'platforms/android-35/android.jar'))
cp=':'.join(map(str,[d,ROOT/'android/app'/j,ROOT/'tv'/j,d/'json.jar',d/'nano.jar',ROOT/'android/binaries/bcprov-jdk15to18-1.81.jar',sdk]))
server=subprocess.Popen(['java','-ea','-cp',cp,'dev.hck.homecinema.PanelCastBrowserFixture'],stdin=subprocess.PIPE,stdout=subprocess.PIPE,text=True)
try:
    info=json.loads(server.stdout.readline())
    assert info['origin'].startswith('https://127.0.0.1:')
    origin=info['origin']
    with tempfile.TemporaryDirectory() as tmp, sync_playwright() as playwright:
        video_path=os.path.join(tmp,'fixture.webm')
        subprocess.run(['ffmpeg','-v','error','-y','-f','lavfi','-i','testsrc2=size=640x360:rate=24','-f','lavfi','-i','anullsrc=r=48000:cl=stereo','-t','10','-c:v','libvpx-vp9','-b:v','1M','-c:a','libopus',video_path],check=True)
        browser=playwright.chromium.launch(executable_path=os.environ.get("CHROME"))
        contexts=[]
        for role,width,height in [('pc',1000,750),('phone',360,740),('reader',390,844)]:
            context=browser.new_context(ignore_https_errors=True,viewport={'width':width,'height':height})
            context.add_cookies([{'name':'node01_panel','value':info[role],'url':origin+'/panel/','httpOnly':True,'secure':True,'sameSite':'Strict'}])
            page=context.new_page();page.goto(origin+'/panel/')
            page.locator('#dashboard').wait_for(state='visible')
            page.locator('[data-panel-view=streams]').click()
            contexts.append((context,page))
        pc,phone,reader=[p for _,p in contexts]
        reader.locator('#cast-card').wait_for(state='hidden')
        assert reader.evaluate("async()=> (await fetch('/panel/api/cast-video')).status")==403
        reader.locator('[data-panel-view=television]').click()
        assert reader.locator('#remote-card').is_hidden()
        phone.locator('[data-panel-view=television]').click()
        phone.locator('#remote-open').click()
        phone.locator('#remote-pad').wait_for(state='visible')
        assert phone.locator('#remote-tv').inner_text()=='Гостиная'
        assert phone.locator('[data-key=VOLUME_UP]').bounding_box()['y']+phone.locator('[data-key=VOLUME_UP]').bounding_box()['height']<=740
        old_scroll=phone.evaluate('scrollY')
        phone.locator('[data-key=OK]').click()
        phone.get_by_text('Команда принята ТВ',exact=False).wait_for()
        assert phone.evaluate('scrollY')==old_scroll
        # Production HTTPS parser, authorized browser and real session state;
        # transport link is a synthetic ADB fixture, not a physical television.
        assert phone.evaluate("""async()=> (await fetch('/panel/api/remote-key',{method:'POST',headers:{'content-type':'application/json','x-node01-csrf':csrf},body:JSON.stringify({session:remoteLease.session,seq:1,key:'OK'})})).status""")==409
        phone.locator('[data-key=DOWN]').click()
        phone.get_by_text('Команда принята ТВ',exact=False).wait_for()
        assert phone.evaluate('remoteLease && remoteLease.next===3'), 'second key did not receive the next sequence'
        phone.evaluate('refresh()')
        assert phone.locator('#remote-pad').is_visible() and phone.evaluate('scrollY')==old_scroll
        phone.screenshot(path='build/panel-remote.png')
        phone.locator('#remote-close').click()
        phone.locator('#remote-pad').wait_for(state='hidden')
        phone.locator('[data-panel-view=streams]').click()
        contexts[2][0].close()
        print('Panel browser remote: compact one-screen mobile controls, real HTTPS, admin only, ordered keys and duplicate rejection, no refresh/scroll reset; synthetic ADB link')
        pc.locator('#cast-card').wait_for(state='visible');phone.locator('#cast-card').wait_for(state='visible')
        assert pc.evaluate("async()=> (await fetch('/panel/api/cast-create',{method:'POST',headers:{'content-type':'application/json'},body:'{}'})).status")==403
        failures=[]
        def one_transient(route):
            if not failures: failures.append(1);route.abort()
            else: route.continue_()
        phone.route('**/panel/api/cast-status',one_transient)
        pc.locator('#cast-create').click()
        pc.locator('#cast-code-output').wait_for(state='visible')
        code=pc.locator('#cast-code-output').inner_text()
        phone.locator('#cast-code').fill(code);phone.locator('#cast-file').set_input_files(video_path)
        phone.locator('#cast-join').click()
        pc.locator('#cast-video').wait_for(state='visible',timeout=10000)
        # Actual stale-ID request to the production route, before intercepting anything.
        assert phone.evaluate("""async()=> (await fetch('/panel/api/cast-chunk',{method:'POST',headers:{'content-type':'application/octet-stream','x-node01-csrf':csrf,'x-node01-cast-id':'999999999999'},body:new Uint8Array([1])})).status""")==409
        conflicts=[]
        def one_stale_ack(route):
            if not conflicts: conflicts.append(1);route.fulfill(status=409,content_type='text/plain',body='stale fixture')
            else: route.continue_()
        phone.route('**/panel/api/cast-chunk',one_stale_ack)
        assert phone.evaluate("document.documentElement.scrollWidth<=innerWidth"),'phone horizontal overflow'
        # Explicit playback, real browser decoder, audio track in synthetic fixture.
        startup=time.monotonic()
        pc.locator('#cast-video').evaluate("v=>{v.muted=true;return v.play()}")
        played(pc,1)
        assert failures==[1],"induced transient request not exercised"
        assert conflicts==[1],"stale acknowledgement recovery not exercised"
        print("Panel Cast browser: loopback startup to 1s advanced: %.0f ms (includes 1s playback)"%((time.monotonic()-startup)*1000))
        seek=time.monotonic()
        pc.locator('#cast-video').evaluate("v=>v.currentTime=7")
        played(pc,7.2)
        print('Panel Cast browser: loopback seek to 7.2s: %.0f ms'%((time.monotonic()-seek)*1000))
        assert pc.locator('#cast-video').evaluate("v=>v.videoWidth===640&&v.videoHeight===360")
        phone.locator('#cast-stop').click()
        pc.locator('#cast-video').wait_for(state='hidden',timeout=6000)
        # Common iPhone-compatible MP4; only test if this Chromium build advertises support.
        if pc.evaluate("""!!document.createElement('video').canPlayType('video/mp4; codecs="avc1.42E01E, mp4a.40.2"')"""):
            mp4=os.path.join(tmp,'fixture.mp4')
            subprocess.run(['ffmpeg','-v','error','-y','-f','lavfi','-i','testsrc2=size=640x360:rate=24','-f','lavfi','-i','anullsrc=r=48000:cl=stereo','-t','6','-c:v','libx264','-profile:v','baseline','-pix_fmt','yuv420p','-c:a','aac','-movflags','+faststart',mp4],check=True)
            pc.locator('#cast-create').click();pc.locator('#cast-code-output').wait_for(state='visible')
            phone.locator('#cast-code').fill(pc.locator('#cast-code-output').inner_text());phone.locator('#cast-file').set_input_files(mp4);phone.locator('#cast-join').click()
            pc.locator('#cast-video').wait_for(state='visible',timeout=10000)
            pc.locator('#cast-video').evaluate('v=>{v.muted=true;return v.play()}')
            played(pc,1)
            pc.locator('#cast-stop').click();phone.locator('#cast-stop').wait_for(state='hidden',timeout=6000)
            print('Panel Cast browser: MP4 H.264/AAC actual decode')
        else: print('Panel Cast browser: MP4 codec unavailable in test browser; physical test required')
        print('Panel Cast browser: authenticated iPhone-sized sender, real WebM decode and seek, reader denial, sender stop; synthetic video only')
        browser.close()
finally:
    server.stdin.close()
    try: server.wait(timeout=6)
    except subprocess.TimeoutExpired: server.kill();server.wait()
