#!/usr/bin/env python3
"""Lab-only observer for the existing native TV fixture. No app, source or network changes."""
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import selectors
import subprocess as sp
import sys
import time
import uuid

root = Path(__file__).resolve().parents[2]
base = root / "test/tv-native-playback-emulator.py"
out = root / "build/tv-hub-emulator/recorded-native-tv-only"
out.mkdir(parents=True, exist_ok=True)
sha = sp.check_output(["git", "rev-parse", "HEAD"], cwd=root, text=True).strip()
devices = sp.check_output(["adb", "devices"], text=True).strip().splitlines()[1:]
if len(devices) != 1 or not re.fullmatch(r"emulator-\d+\s+device", devices[0]):
    sys.exit("Exactly one disposable emulator required; refusing to record")
serial = devices[0].split()[0]
os.environ["ANDROID_SERIAL"] = serial
def adb(*args, **kw):
    return sp.check_output(["adb", "-s", serial, *args], timeout=20, **kw)
if adb("shell", "getprop", "ro.kernel.qemu").strip() != b"1":
    sys.exit("Not an emulator")
spec = importlib.util.spec_from_file_location("native_tv_proof", base)
mod = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mod)
real_adb = mod.adb
pid = None
proc = None
remote = "/sdcard/node01-demo-" + uuid.uuid4().hex + ".mp4"
vid = out / "tv-screen-unedited.mp4"
manifest = out / "evidence.json"
events = []
def mark(tag): events.append([time.monotonic_ns(), tag])
def start_recording():
    global proc, pid
    # The only remotely signalled PID is the exact process of this invocation.
    proc = sp.Popen(["adb", "-s", serial, "shell", "echo $$; exec screenrecord --size 640x360 --bit-rate 1500000 --time-limit 90 " + remote],
                    stdout=sp.PIPE, stderr=sp.PIPE, text=True)
    with selectors.DefaultSelector() as sel:
        sel.register(proc.stdout, selectors.EVENT_READ)
        if not sel.select(5): raise RuntimeError("screenrecord PID not received")
    text = proc.stdout.readline().strip()
    if not text.isdecimal() or int(text) < 2: raise RuntimeError("invalid recorder PID")
    pid = text
    # Wait for the process to actually exec, not merely for the adb command.
    for _ in range(50):
        if adb("shell", "cat", "/proc/"+pid+"/comm").strip() == b"screenrecord":
            mark("tv_recorder_started")
            return
        time.sleep(.1)
    raise RuntimeError("screenrecord did not start")
def finish():
    global proc
    if proc is None: return
    try:
        if proc.poll() is None and pid and adb("shell", "cat", "/proc/"+pid+"/comm").strip() == b"screenrecord":
            adb("shell", "kill", "-2", pid)
        stdout, stderr = proc.communicate(timeout=10)
        if proc.returncode not in (0, 130): raise RuntimeError("recording failed: "+stderr[-300:])
        adb("pull", remote, str(vid))
    finally:
        if proc.poll() is None:
            proc.terminate()
            proc.wait(timeout=5)
        proc = None
        adb("shell", "rm", "-f", remote)
def observed_adb(*args, **kwargs):
    if args[:4] == ("shell", "am", "start", "-W") and "dev.hck.tv/.TvPlayback" in args:
        if events: raise AssertionError("ambiguous sequence")
        start_recording()
        mark("original_fixture_launch_activity")
    if proc and args[:3] == ("shell", "am", "broadcast") and "e"*32 in args:
        # The unmodified fixture already validated playing + byte ranges before pause.
        # Hold a visible pattern for recording; this run is NOT a timing benchmark.
        mark("fixture_validated_frame_and_ranges")
        time.sleep(2)
    result = real_adb(*args, **kwargs)
    if proc and args == ("shell", "input", "keyevent", "4"):
        mark("actual_tv_exit")
        finish()
    return result
mod.adb = observed_adb
result = {"sha":sha, "surface":"actual Android TV emulator", "transport":"pinned HTTPS, isolated synthetic file from controlled HTTP server", "scope":"TV native frame/pause/seek/resume ONLY; no phone, no Prowlarr transaction, no torrent, no physical result"}
try:
    mod.main()  # All original assertions, including second transport proof, still run.
    if [v for _,v in events] != ["tv_recorder_started","original_fixture_launch_activity","fixture_validated_frame_and_ranges","actual_tv_exit"]:
        raise RuntimeError("incomplete observations")
    probe = json.loads(sp.check_output(["ffprobe","-v","error","-select_streams","v:0","-show_entries","stream=width,height,duration","-of","json",str(vid)]))
    stream = probe["streams"][0]
    if (stream["width"],stream["height"]) != (640,360) or not float(stream["duration"]) >= 2.0:
        raise RuntimeError("insufficient screen evidence")
    # Reject black/monochrome video, e.g. unsupported SurfaceView capture.
    raw = sp.check_output(["ffmpeg","-v","error","-i",str(vid),"-vf","fps=2,scale=32:18","-pix_fmt","rgb24","-f","rawvideo","-"])
    colorful = 0
    size = 32*18*3
    for p in range(0,len(raw)-size+1,size):
        frame = raw[p:p+size]
        strong = sum(1 for k in range(0,size,3) if max(frame[k:k+3])-min(frame[k:k+3])>68)
        if strong>=120: colorful+=1
    if colorful<2: raise RuntimeError("recording did not show a sustained color pattern; no visual acceptance")
    result.update(status="component_proof_only", video_sha256=hashlib.sha256(vid.read_bytes()).hexdigest(), video=vid.name, sampled_color_frames=colorful, stream=stream)
finally:
    try: finish()
    finally: manifest.write_text(json.dumps({**result,"events":events},indent=2)+"\n")
