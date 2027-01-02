"""Capture ONE existing Flutter D0 test on a real Linux surface. Simulated native channel, never an Android, network or TV proof.
Requirements: Flutter pinned in project CI, PyYAML, Xvfb/xauth, xdotool, ffmpeg,
GTK3, clang++, ninja, CMake. Launch: xvfb-run -a -s '-screen 0 640x920x24' python3 this.py <sha> <test/..._test.dart> '<test title>' OUT.
Source checkout must be clean. All staging and lab dependencies go to a temp project.
"""
import argparse, contextlib, hashlib, json, os, re, shutil, subprocess as sp, tempfile, time
from pathlib import Path
import yaml

def run(*a, cwd=None, **kw): return sp.check_output(a, cwd=cwd, text=True, **kw).strip()
def need(x,reason):
    if not x: raise RuntimeError(reason)
def wait_file(p, proc, deadline):
    while time.monotonic()<deadline:
        if p.exists(): return
        if proc.poll() is not None: break
        time.sleep(.15)
    raise RuntimeError("no test barrier "+p.name+"; see Flutter log")
def main():
    parser=argparse.ArgumentParser(description=__doc__)
    for name in ("sha","test","name","out"): parser.add_argument(name)
    a=parser.parse_args(); root=Path(run("git","rev-parse","--show-toplevel")); out=Path(a.out).resolve()
    need(re.fullmatch(r"[a-f0-9]{40}",a.sha) and run("git","rev-parse","HEAD",cwd=root)==a.sha,"wrong checkout SHA")
    need(not run("git","status","--porcelain","--untracked-files=no",cwd=root),"dirty tracked checkout")
    need(re.fullmatch(r"test/[A-Za-z0-9_/-]+_test\.dart",a.test) and ".." not in a.test,"unexpected test path")
    src=(root/a.test).read_text(); need(a.name and "testWidgets(" in src,"selected source is not a widget test")
    out.mkdir(parents=True,exist_ok=False)
    m={"source_sha":a.sha,"source_test":a.test,"case":a.name,"platform":"Linux GTK + real Flutter engine (NOT Android)","native":"SIMULATED MethodChannel; NOT Prowlarr, torrent playback or TV first frame","variant":"D0","product_changes":False}
    with tempfile.TemporaryDirectory(prefix="node01-visible-flutter-") as work:
        d=Path(work)/"fixture"
        run("flutter","--no-version-check","create","--no-pub","--platforms=linux","--project-name=homecinema",str(d))
        # Generated lab shell only: show it at the exact capture viewport. No product code touched.
        runner=d/"linux/runner/my_application.cc"
        rc=runner.read_text()
        rc,nsize=re.subn(r"gtk_window_set_default_size\(window,\s*\d+,\s*\d+\);","gtk_window_set_default_size(window, 320, 680);",rc)
        need(nsize==1,"generated GTK size entry missing")
        runner.write_text(rc)
        # Never copy a repository checkout's credentials or build caches.
        for key in ["lib","test"]:
            if (d/key).exists(): shutil.rmtree(d/key)
            shutil.copytree(root/key,d/key)
        pub=yaml.safe_load((root/"pubspec.yaml").read_text())
        pub.setdefault("dev_dependencies",{})["integration_test"]={"sdk":"flutter"}
        (d/"pubspec.yaml").write_text(yaml.safe_dump(pub,sort_keys=False,allow_unicode=True))
        shutil.copy(root/"pubspec.lock",d/"pubspec.lock")
        for family in pub["flutter"].get("fonts",[]):
            for entry in family["fonts"]:
                p=Path(entry["asset"]); need(not p.is_absolute() and ".." not in p.parts,"invalid font path")
                (d/p).parent.mkdir(parents=True,exist_ok=True);shutil.copy(root/p,d/p)
        run("flutter","--no-version-check","pub","get",cwd=d)
        locked=yaml.safe_load((root/"pubspec.lock").read_text())["packages"]
        current=yaml.safe_load((d/"pubspec.lock").read_text())["packages"]
        need(all(p in current and v["version"]==current[p]["version"] and v["source"]==current[p]["source"] and v["description"]==current[p]["description"] for p,v in locked.items()),"lab SDK integration_test would change locked package versions or inputs")
        # Give viewers reading time. This is a staged test driver, not a measured CI performance run.
        target=d/a.test
        rx=r"await (tester|t)\.pumpAndSettle\(\);"
        staged,n=re.subn(rx,lambda m:m.group(0)+" await "+m.group(1)+".runAsync(() => Future<void>.delayed(const Duration(milliseconds: 1100))); await "+m.group(1)+".pumpAndSettle();",src)
        need(n,"driver has no observable settled frames")
        if a.name.startswith("Alternate independent source:"):
            # Flutter test guard: a live mock callback can run before the tap Future
            # completes. Preserve every matcher but use the callback-safe official API.
            # No production modifications, no print of product exception.
            start=staged.index("case 'torrentOwnerSearchSelected':")
            end=staged.index("if(mode=='late_network')stamp++;",start)
            old=staged[start:end]
            fixed,nchecks=re.subn(r"\bexpect\(","expectSync(",old)
            need(nchecks==7,"selected mock assertion count changed")
            staged=staged[:start]+fixed+staged[end:]
            m["callback_assertions"]="Seven original matchers executed via Flutter expectSync only in lab fixture."
            # Never render an artificial TestFlutterView on top of a native desktop surface.
            # Use the same dimensions and DPI, with explicit assertions instead of override.
            for old,new in [("t.view.physicalSize=const Size(320,680);","expect(t.view.physicalSize,const Size(320,680));"),
                            ("t.view.devicePixelRatio=1;","expect(t.view.devicePixelRatio,1);"),
                            ("addTearDown(t.view.resetPhysicalSize);",""),
                            ("addTearDown(t.view.resetDevicePixelRatio);","")]:
                need(staged.count(old)==1,"viewport probe mismatch: "+old)
                staged=staged.replace(old,new)
            m["viewport"]="Actual GTK 320x680 DPR1 asserted; same 1.5 text scale. No TestFlutterView size override."
        target.write_text(staged)
        m.update(original_test_sha256=hashlib.sha256(src.encode()).hexdigest(),staged_driver_sha256=hashlib.sha256(target.read_bytes()).hexdigest(),pacing_points_in_test_file=n,added_dependency="SDK integration_test; all existing packages unchanged")
        gate=Path(work)/"barrier";gate.mkdir()
        (d/"integration_test").mkdir(exist_ok=True)
        (d/"integration_test/demo_test.dart").write_text(
            "import 'dart:io';\nimport 'package:flutter_test/flutter_test.dart';\nimport 'package:integration_test/integration_test.dart';\n"
            +"import '../"+a.test+"' as cases;\nvoid main() {\n IntegrationTestWidgetsFlutterBinding.ensureInitialized();\n"
            +" setUpAll(() async { final gate=Directory("+json.dumps(str(gate))+"); File('${gate.path}/started').writeAsStringSync('1');"
            +" for(var i=0;i<300&&!File('${gate.path}/recording').existsSync();i++){await Future<void>.delayed(const Duration(milliseconds:100));}"
            +" if(!File('${gate.path}/recording').existsSync()) throw StateError('recorder not armed'); });\n"
            +" tearDownAll(() {File("+json.dumps(str(gate/"finished"))+").writeAsStringSync('1');});\n cases.main();\n}\n")
        video=out/"flutter-live-native-simulated.mp4"
        with open(out/"flutter.log","w") as log, open(out/"recorder.log","w") as rec_log:
            cmd=["flutter","--no-version-check","test","--no-pub","-d","linux","--dart-define=NODE01_TV_TOOLKIT=false","--plain-name",a.name,"integration_test/demo_test.dart","-r","expanded"]
            app=sp.Popen(cmd,cwd=d,stdout=log,stderr=sp.STDOUT);record=None
            try:
                wait_file(gate/"started",app,time.monotonic()+540)
                # GTK may wait for Flutter first frame before exposing a window.
                # Record the isolated Xvfb root before releasing the driver barrier.
                vf="pad=iw:ih+34:0:34:black,drawtext=fontfile=/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf:text='Flutter D0 | native mocked | no TV':fontsize=16:fontcolor=white:x=8:y=7"
                record=sp.Popen(["ffmpeg","-v","warning","-nostats","-hide_banner","-y","-f","x11grab","-framerate","12","-video_size","320x680","-i",os.environ["DISPLAY"]+"+0,0","-vf",vf,"-an","-c:v","libx264","-preset","ultrafast","-pix_fmt","yuv420p",str(video)],stdin=sp.PIPE,stdout=rec_log,stderr=rec_log)
                time.sleep(1);need(record.poll() is None,"recorder could not open display")
                (gate/"recording").touch()
                wait_file(gate/"finished",app,time.monotonic()+150)
                need(app.wait(45)==0,"Flutter assertions failed")
                need(a.name in (out/"flutter.log").read_text(),"selected scenario did not execute")
                record.communicate(b"q\n",timeout=10);need(record.returncode==0,"X11 capture failed")
            finally:
                for p in (app,record):
                    if p and p.poll() is None:
                        p.terminate()
                        try: p.wait(timeout=5)
                        except sp.TimeoutExpired:p.kill();p.wait(timeout=5)
        frames=sp.check_output(["ffmpeg","-v","error","-i",str(video),"-vf","fps=3,crop=iw:ih-34:0:34,scale=32:44","-pix_fmt","rgb24","-f","rawvideo","-"])
        step=32*44*3;values=[frames[q:q+step] for q in range(0,len(frames)-step+1,step)]
        unique={bytes((x//16 for x in v)) for v in values}
        need(len(values)>=9 and len(unique)>=3,"insufficient visible state changes")
        m.update(status="real_flutter_ui_simulated_native_only",seconds_sampled=len(values)/3,distinct_samples=len(unique),sha256=hashlib.sha256(video.read_bytes()).hexdigest())
        (out/"evidence.json").write_text(json.dumps(m,indent=2,ensure_ascii=False)+"\n")
if __name__=="__main__":main()
