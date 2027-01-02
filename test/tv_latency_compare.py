"""Paired, offline UI comparison on the disposable CI AVD. No device or video FPS inference."""
import hashlib
import http.server
import importlib.util
import json
import math
from pathlib import Path
import re
import ssl
import subprocess
import tempfile
import threading
import time
import xml.etree.ElementTree as ET

BASE = "c0c6876e52599df78332ce305c85d423f69b0efc"
ROOT = Path(__file__).resolve().parents[1]
APK = {"base": ROOT/"build/tv-latency-baseline.apk",
       "candidate": ROOT/"tv/build/outputs/apk/debug/tv-debug.apk"}
OUT = ROOT/"build/tv-hub-emulator/latency"


def summarize(raw):
    """One snapshot from a fresh process. Keep gfxinfo's counters apart from valid CSV rows."""
    def count(key):
        return int(re.search(re.escape(key)+r":\s+(\d+)", raw)[1])
    samples = []
    for window in re.split(r"^Window: ", raw, flags=re.M)[1:]:
        if "TvPlayback" not in window.splitlines()[0]:
            continue
        csv = window.split("---PROFILEDATA---")[1].strip().splitlines()
        for line in csv[1:]:
            f = dict(zip(csv[0].strip(",").split(","), map(int, line.strip(",").split(","))))
            start, end = f["IntendedVsync"], f["FrameCompleted"]
            if f["Flags"] == 0 and 0 < start <= end < 2**62:
                samples.append((end-start)/1e6)
    if not samples:
        raise AssertionError("No completed UI frame for TvPlayback")
    return dict(rendered=count("Total frames rendered"), jank=count("Janky frames"),
                valid=len(samples), slow100=sum(v>=100 for v in samples),
                p95Ms=round(sorted(samples)[math.ceil(.95*len(samples))-1], 2))


def run(n, pin, server, data, prefix):
    state = server.state = n.State(data)
    n.set_preferences(pin)
    adb = n.adb
    adb("shell","am","start","-W","--user","current","-n","dev.hck.tv/.TvPlayback",
        "-a","dev.hck.tv.PLAY_PERSONAL","--es","commandId",n.COMMAND)
    n.wait_for(lambda: state.reported("playing"), "missing first video frame", 40)
    with state.lock:
        assert state.ranges and any(r[0]=="playing" and r[3]==360 and r[4]>0 for r in state.reports)
        first = next(t[1] for t in state.timings if t[0]=="playing")
    def snapshot(name):
        raw = adb("shell","dumpsys","gfxinfo",n.APP,"framestats")
        (OUT/f"{prefix}-{name}.txt").write_text(raw)
        return summarize(raw)
    time.sleep(2)
    startup = snapshot("startup")
    # Let the panel hide, then reveal (no implicit action) and move focus.
    time.sleep(3.5)
    adb("shell","dumpsys","gfxinfo",n.APP,"reset")
    adb("shell","input","keyevent","21")
    time.sleep(.35)
    adb("shell","input","keyevent",*(["22","21"]*10))
    time.sleep(.5)
    keys = snapshot("keys")
    # Do not include the costly accessibility dump in the measured interval.
    path = "/data/local/tmp/node01-latency.xml"
    adb("shell","rm","-f",path)
    adb("shell","uiautomator","dump",path)
    root = ET.fromstring(adb("shell","cat",path))
    focus = [v.get("text") for v in root.iter("node") if v.get("focused")=="true"]
    assert "Пауза" in focus, focus
    mem=adb("shell","dumpsys","meminfo",n.APP)
    (OUT/f"{prefix}-meminfo.txt").write_text(mem)
    total=re.search(r"TOTAL PSS:\s*([0-9]+)",mem)
    assert total, "Missing actual PSS"
    pssKiB=int(total[1])
    with state.lock: rangeRequests=len(state.ranges)

    adb("shell","input","keyevent","4")
    n.wait_for(lambda: state.reported("ended"), "missing terminal playback report", 15)
    return dict(sample=prefix,firstFrameMs=first,startup=startup,keys=keys,focus=focus,pssKiB=pssKiB,rangeRequests=rangeRequests)


def main():
    spec = importlib.util.spec_from_file_location("native", ROOT/"test/tv-native-playback-emulator.py")
    n = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(n)
    adb = n.adb
    if not adb("get-serialno").startswith("emulator-") or not any(
            adb("shell","getprop",k)=="1" for k in ("ro.kernel.qemu","ro.boot.qemu")):
        raise RuntimeError("Only an isolated test emulator is permitted")
    OUT.mkdir(parents=True, exist_ok=True)
    report = dict(base=BASE, candidate="bc9419fa577009a042d3d15d1b56d9f898a26eaa", harness=subprocess.check_output(["git","rev-parse","HEAD"],text=True).strip(),
                  sdk=adb("shell","getprop","ro.build.version.sdk"),
                  apk={k:hashlib.sha256(p.read_bytes()).hexdigest() for k,p in APK.items()}, rows=[])
    assert report["apk"]["base"] != report["apk"]["candidate"]
    with tempfile.TemporaryDirectory() as d:
        video, cert, key = [Path(d)/s for s in ("clip.mp4","cert.pem","key.pem")]
        subprocess.run(["ffmpeg","-loglevel","error","-nostdin","-f","lavfi","-i",
                        "testsrc2=size=640x360:rate=15","-t","30","-an","-c:v","libx264",
                        "-pix_fmt","yuv420p","-preset","ultrafast","-crf","21","-g","15",
                        "-threads","2","-movflags","+faststart",video],check=True)
        data = video.read_bytes()
        subprocess.run(["openssl","req","-x509","-newkey","rsa:2048","-nodes","-days","1",
                        "-subj","/CN=NODE01-fixture","-keyout",key,"-out",cert],
                       stderr=subprocess.DEVNULL,check=True)
        pin = hashlib.sha256(ssl.PEM_cert_to_DER_cert(cert.read_text())).hexdigest()
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.load_cert_chain(cert,key)
        with http.server.ThreadingHTTPServer(("127.0.0.1",18761), n.Handler) as server:
            server.socket = ctx.wrap_socket(server.socket,server_side=True)
            threading.Thread(target=server.serve_forever,daemon=True).start()
            adb("reverse","tcp:18761","tcp:18761")
            try:
                for i in range(3):
                    for version in (list(APK) if i%2==0 else list(reversed(APK))):
                        adb("install","-r","-t",str(APK[version]),timeout=90)
                        row = run(n,pin,server,data,f"{i+1}-{version}")
                        report["rows"].append(row)
                        (OUT/"results.json").write_text(json.dumps(report,ensure_ascii=False,indent=2))
                        print(row,flush=True)
            finally:
                server.shutdown()
                adb("reverse","--remove","tcp:18761")
                adb("install","-r","-t",str(APK["candidate"]),timeout=90)


if __name__=="__main__":
    main()
