"""Additional read-only offline TV UI flow; only accepts a booted emulator.

Run after the standard TV smoke with its dev.hck.tv test APK installed. Keep
the platform label: a generic AOSP AVD is not a Leanback TV image or hardware.
"""
import hashlib
import json
import os
import re
import struct
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

root=Path(__file__).resolve().parents[2]
out=Path(os.environ.get('NODE01_UI_OUT',root/'build/acceptance-ui'))/'tv'
serial=os.environ.get('ANDROID_SERIAL') or subprocess.check_output(['adb','get-serialno'],text=True).strip()
if not re.fullmatch(r'emulator-\d+',serial):
    raise SystemExit('Refusing to run: an isolated emulator-serial is required')
def adb(*args, raw=False):
    data=subprocess.check_output(['adb','-s',serial,*args],timeout=35)
    return data if raw else data.decode(errors='replace').strip()
assert adb('shell','getprop','ro.kernel.qemu')=='1' or adb('shell','getprop','ro.boot.qemu')=='1'
sha=subprocess.check_output(['git','rev-parse','HEAD'],cwd=root,text=True).strip()
out.mkdir(parents=True,exist_ok=True)
def setting(name):
    return adb('shell','settings','get','system',name)
def original(opt):
    value=re.search(r'Override [^:]+: ([0-9x]+)',adb('shell','wm',opt))
    return value[1] if value else 'reset'
def tree():
    # /data/local/tmp belongs to the disposable emulator shell, not TV storage.
    name='/data/local/tmp/node01-full-ui.xml'
    adb('shell','rm','-f',name)
    if 'dumped to:' not in adb('shell','uiautomator','dump',name):raise ValueError('stale XML')
    return ET.fromstring(adb('shell','cat',name))
def observe(focus, text=None):
    expires=time.monotonic()+35
    last=''
    while time.monotonic()<expires:
        try:
            xml=tree()
            nodes=[v for v in xml.iter('node') if v.get('package')=='dev.hck.tv']
            focused=next((v for v in nodes if v.get('focused')=='true'),None)
            if focused is not None:
                last=focused.get('content-desc') or focused.get('text') or ''
                if last.startswith(focus) and (not text or any(
                    any(x in (v.get('text') or '') for x in text) for v in nodes)):
                    return xml, focused, last
        except (ValueError,ET.ParseError,subprocess.SubprocessError):pass
        time.sleep(.3)
    raise AssertionError(('expected focused',focus,'last actual',last,'expected text alternatives',text))
reports=[]
def proof(label,focus,w,h, text=None, capture=True):
    xml,node,actual=observe(focus,text)
    coords=list(map(int,re.findall(r'-?\d+',node.get('bounds',''))))
    assert len(coords)==4 and 0<=coords[0]<coords[2]<=w and 0<=coords[1]<coords[3]<=h,(label,coords)
    xmlname=f'{h}p-{label}.xml'
    (out/xmlname).write_bytes(ET.tostring(xml,encoding='utf-8'))
    row=dict(sha=sha,surface='Android emulator',flavor=os.environ.get('NODE01_EMULATOR_KIND','unknown'),
             sdk=adb('shell','getprop','ro.build.version.sdk'),size=[w,h],fontScale=setting('font_scale'),
             action=label,focus=actual,focusedBounds=coords,xml=xmlname)
    if capture:
        data=adb('exec-out','screencap','-p',raw=True)
        assert data[:8]==b'\x89PNG\r\n\x1a\n' and struct.unpack('>II',data[16:24])==(w,h)
        name=f'{h}p-{label}.png';(out/name).write_bytes(data)
        row.update(screen=name,sha256=hashlib.sha256(data).hexdigest())
    reports.append(row)

font=setting('font_scale'); size=original('size');density=original('density')
try:
    adb('shell','settings','put','system','font_scale','2.0')
    assert float(setting('font_scale'))==2
    for w,h,d in [(1280,720,213),(1920,1080,320)]:
        adb('shell','wm','size',f'{w}x{h}');adb('shell','wm','density',str(d))
        adb('shell','am','force-stop','dev.hck.tv')
        adb('shell','am','start','-W','-n','dev.hck.tv/.TvHome')
        proof('home','Кинотеатр',w,h)
        adb('shell','input','keyevent','20')
        proof('choose-files','Файлы',w,h,capture=False)
        adb('shell','input','keyevent','23')
        proof('offline-files','Проверить предложение',w,h,['Телевизор ещё не привязан','Нет связи с телефоном'])
        adb('shell','input','keyevent','4')
        proof('back-from-files','Файлы',w,h,capture=False)
        adb('shell','input','keyevent','19')
        proof('returned-to-cinema','Кинотеатр',w,h,capture=False)
finally:
    adb('shell','wm','size',size);adb('shell','wm','density',density)
    if font=='null':adb('shell','settings','delete','system','font_scale')
    else:adb('shell','settings','put','system','font_scale',font)
    (out/'manifest.json').write_text(json.dumps(reports,ensure_ascii=False,indent=2))
assert len(reports)==10
print(f'Actual emulator: 2 sizes × 5 focus states; font 2; 4 screenshots in {out}')
