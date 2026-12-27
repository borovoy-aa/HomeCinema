#!/usr/bin/env python3
"""Actual offline emulator UI smoke; never sends content or uses a physical device."""
import pathlib
import os
import re
import struct
import subprocess
import time
import xml.etree.ElementTree as ET

kind=os.environ.get("NODE01_EMULATOR_KIND","tv")
assert kind in ("tv","aosp")
print("TV image proof" if kind=="tv" else "Generic AOSP Activity/D-pad proof; not actual Leanback hardware")
launcher_category="android.intent.category.LEANBACK_LAUNCHER" if kind=="tv" else "android.intent.category.LAUNCHER"
root=pathlib.Path(__file__).resolve().parents[1]
out=root/"build/tv-hub-emulator"
out.mkdir(parents=True,exist_ok=True)
has_files=any(a.get("{http://schemas.android.com/apk/res/android}name")==".TvFiles"
    for a in ET.parse(root/"tv/src/main/AndroidManifest.xml").findall("./application/activity"))
def adb(*args,timeout=30):
    return subprocess.check_output(["adb",*args],timeout=timeout).decode("utf-8",errors="replace").strip()
def wait(check,description,seconds=20):
    deadline=time.monotonic()+seconds
    while time.monotonic()<deadline:
        try:
            if check():return
        except (subprocess.SubprocessError,OSError,ET.ParseError):pass
        time.sleep(.4)
    raise AssertionError(description)
def top():
    text=adb("shell","dumpsys","activity","activities")
    return next((line for line in text.splitlines()
        if ("mResumedActivity" in line or "topResumedActivity" in line) and "ActivityRecord{" in line),"")
def focused():
    # uiautomator can exit successfully after an idle-state error and leave
    # the old XML. Never treat a previous snapshot as a current focus read.
    adb("shell","rm","-f","/sdcard/node01-hub.xml")
    info=adb("shell","uiautomator","dump","--compressed","/sdcard/node01-hub.xml",timeout=20)
    if "dumped to:" not in info:raise OSError("Current UI snapshot unavailable")
    xml=ET.fromstring(adb("shell","cat","/sdcard/node01-hub.xml"))
    return next((v.attrib for v in xml.iter("node") if v.get("focused")=="true" and v.get("package")=="dev.hck.tv"),{})
def focus_name():
    node=focused()
    return node.get("content-desc") or node.get("text") or ""
def verify_focus(prefix,w,h):
    try:
        wait(lambda:focus_name().startswith(prefix),"D-pad focus not "+prefix)
    except AssertionError:
        try:
            print("Observed focus:",focus_name(),"top:",top(),flush=True)
            (out/f"focus-failure-{h}p.xml").write_text(adb("shell","cat","/sdcard/node01-hub.xml"),encoding="utf-8")
            png(f"focus-failure-{h}p",w,h)
            for suffix,args in (
                ("activities",("shell","dumpsys","activity","activities")),
                ("journal",("shell","run-as","dev.hck.tv","cat","files/node01-diagnostics/events.tsv")),
                ("logcat",("logcat","-d","-t","600","ActivityTaskManager:I","AndroidRuntime:E","WindowManager:I","*:S"))):
                try:(out/f"focus-failure-{h}p-{suffix}.txt").write_text(adb(*args),encoding="utf-8")
                except (OSError,subprocess.SubprocessError):pass
        except (OSError,subprocess.SubprocessError,ET.ParseError,AssertionError):pass
        raise
    node=focused()
    coords=list(map(int,re.findall(r"\d+",node["bounds"])))
    assert len(coords)==4
    x,y,r,b=coords
    assert x>=w*.03 and r<=w*.97 and y>=h*.02 and b<=h*.98,("focus outside TV safe zone",coords,w,h)
def png(name,w,h):
    data=subprocess.check_output(["adb","exec-out","screencap","-p"],timeout=20)
    assert data[:8]==b"\x89PNG\r\n\x1a\n"
    assert struct.unpack(">II",data[16:24])==(w,h)
    (out/(name+".png")).write_bytes(data)
def launch_hub():
    resolved=adb("shell","cmd","package","resolve-activity","--brief","-a","android.intent.action.MAIN","-c",launcher_category,"-p","dev.hck.tv")
    match=re.search(r"dev\.hck\.tv/(?:dev\.hck\.tv\.)?\.?TvHome",resolved)
    assert match,("launcher resolution",resolved)
    adb("shell","am","start","-W","-n",match.group())
    wait(lambda:"TvHome" in top(),"hub not foreground")
def exercise(w,h,density):
    # The previous resolution's instrumentation deliberately exits to HOME.
    # Finish that asynchronous lifecycle before launching the next specimen;
    # a late task transition must not steal focus from the next D-pad test.
    adb("shell","am","force-stop","dev.hck.tv")
    adb("shell","am","start","-W","-a","android.intent.action.MAIN","-c","android.intent.category.HOME")
    wait(lambda:bool(top()) and "dev.hck.tv/" not in top(),"previous resolution HOME transition incomplete")
    adb("shell","wm","size",f"{w}x{h}")
    adb("shell","wm","density",str(density))
    time.sleep(1)
    launch_hub()
    verify_focus("Кинотеатр",w,h)
    png(f"hub-{h}p-cinema",w,h)
    # Exactly one direction key per known route, verify each actual step.
    if has_files:
        adb("shell","input","keyevent","20")
        verify_focus("Файлы",w,h);png(f"hub-{h}p-files",w,h)
    adb("shell","input","keyevent","20")
    verify_focus("На главный экран ТВ",w,h)
    png(f"hub-{h}p-exit",w,h)
    adb("shell","input","keyevent","20")
    verify_focus("На главный экран ТВ",w,h) # no wrap
    if has_files:
        adb("shell","input","keyevent","19")
        verify_focus("Файлы",w,h)
    adb("shell","input","keyevent","19")
    verify_focus("Кинотеатр",w,h)
    adb("shell","input","keyevent","19")
    verify_focus("Кинотеатр",w,h) # no wrap
    adb("shell","input","keyevent","23")
    wait(lambda:"dev.hck.tv/" in top() and "Cinema" in top(),"D-pad center did not open actual Cinema")
    # Give the existing journal its normal buffered flush window.
    time.sleep(2.4)
    adb("shell","am","force-stop","dev.hck.tv")
    result=adb("shell","am","instrument","-r","-w","-e","node01Kind",kind,"dev.hck.tv.test/dev.hck.tv.test.HubInstrumentation",timeout=180)
    (out/f"instrumentation-{h}p.txt").write_text(result,encoding="utf-8")
    if "NODE01 TV hub real Activity/D-pad/exit tests PASSED" not in result:
        # A failing emulator run must expose the lifecycle and numeric traces,
        # rather than being retried blindly. This fixture contains no user data.
        for name,args in (
            ("activities",("shell","dumpsys","activity","activities")),
            ("windows",("shell","dumpsys","window","windows")),
            ("journal",("shell","run-as","dev.hck.tv","cat","files/node01-diagnostics/events.tsv")),
            ("logcat",("logcat","-d","-t","800","ActivityTaskManager:I","AndroidRuntime:E","WindowManager:I","*:S"))):
            try:(out/f"{name}-{h}p.txt").write_text(adb(*args),encoding="utf-8")
            except (OSError,subprocess.SubprocessError) as error:print(f"Diagnostic {name} unavailable: {type(error).__name__}")
    assert "NODE01 TV hub real Activity/D-pad/exit tests PASSED" in result,result
    assert re.search(r"INSTRUMENTATION_CODE:\s*-1",result),result
    if has_files:assert "NODE01 TV Files offline + PNG + D-pad Back tests PASSED" in result,result
    if (root/"tv/src/main/java/dev/hck/tv/TvPhotoPlan.java").is_file():
        assert "NODE01 TV memory lifecycle PASSED" in result,result
        for line in result.splitlines():
            if line.startswith("NODE01 TV memory"):print(line)
    print(f"Actual {kind} emulator Activity + D-pad and exit: {w}x{h}, {density}dpi OK")
wait(lambda:adb("shell","getprop","sys.boot_completed")=="1","TV emulator boot timeout",180)
adb("shell","input","keyevent","82")
adb("install","-r","-t",str(root/"tv/build/outputs/apk/debug/tv-debug.apk"),timeout=60)
adb("install","-r","-t",str(root/"tv/build/outputs/apk/androidTest/debug/tv-debug-androidTest.apk"),timeout=60)
exercise(1280,720,213)
exercise(1920,1080,320)
journal=adb("shell","run-as","dev.hck.tv","cat","files/node01-diagnostics/events.tsv")
starts={}
ends=set()
for row in journal.splitlines():
    f=row.split("\t")
    if len(f)==6 and all(re.fullmatch(r"-?\d+",f[i]) for i in [0,1,3,4,5]):
        if f[2]=="tv.action_begin":starts[f[3]]=int(f[4])
        if f[2]=="tv.action_end":ends.add(f[3])
for kind in [310,311,312]+([314] if has_files else []):
    assert any(op==kind and event in ends for event,op in starts.items()),("missing terminal trace",kind)
print("Automatic TV journal: native Hub open, Cinema launch and exit each have a terminal numeric action trace")
adb("shell","wm","size","reset")
adb("shell","wm","density","reset")
