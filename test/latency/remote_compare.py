"""Offline, debug APK only: production Java lease/parser -> platform adb -> TvHome focus -> committed frame.
One invocation is an independent block. Pair the same block sizes and runner across A/B/C.
Installs debug APKs ONLY on a single disposable emulator. No adbd/permissions/key changes.
"""
import argparse, hashlib, json, math, os, pathlib, queue, re, secrets, statistics, struct, subprocess as sp
import threading, time, zlib

HERE = pathlib.Path(__file__).resolve().parent
NS = 1_000_000


def stats(xs):
    if not xs:
        return {"n": 0}
    xs = sorted(xs)
    return {"n": len(xs), "min": xs[0], "p50": statistics.median(xs), "max": xs[-1],
            "p95": xs[math.ceil(len(xs)*.95)-1] if len(xs)>=20 else None,
            "p99": xs[math.ceil(len(xs)*.99)-1] if len(xs)>=100 else None,
            "mean": statistics.fmean(xs), "stdev": statistics.pstdev(xs)}


def get_serial():
    lines = sp.check_output(["adb","devices"],text=True).splitlines()
    avds = [l.split()[0] for l in lines if re.fullmatch(r"emulator-\d+\s+device",l.strip())]
    if os.environ.get("ANDROID_SERIAL"):
        if os.environ["ANDROID_SERIAL"] not in avds: raise RuntimeError("Only authorized disposable emulator serials allowed")
        return os.environ["ANDROID_SERIAL"]
    if len(avds)!=1: raise RuntimeError("Select one authorized disposable AVD with ANDROID_SERIAL")
    return avds[0]


def reader(stream, q, prefix=""):
    try:
        for line in stream:
            if line.startswith(prefix): q.put((time.monotonic_ns(),line.strip()[len(prefix):]))
    finally: q.put((time.monotonic_ns(),None))


def next_line(q, timeout, kind):
    stamp,line=q.get(timeout=timeout)
    if line is None: raise RuntimeError(kind+" ended unexpectedly")
    return stamp,line


def capture(adb):
    raw = sp.check_output(adb+["exec-out","screencap"],timeout=10)
    w,h,fmt = struct.unpack_from("<III",raw)
    header = len(raw)-w*h*4
    if fmt not in (1,2) or header not in (12,16) or not (100<=w<=8192 and 100<=h<=8192):
        raise ValueError(f"Unsupported screencap header {w}x{h} fmt={fmt} header={header}")
    return w,h,raw[header:]


def save_capture(image,path):
    w,h,raw=image
    def chunk(code,p): return struct.pack(">I",len(p))+code+p+struct.pack(">I",zlib.crc32(code+p)&0xffffffff)
    scan=b"".join(b"\0"+raw[y*w*4:(y+1)*w*4] for y in range(h))
    path.write_bytes(b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",w,h,8,6,0,0,0))
                     +chunk(b"IDAT",zlib.compress(scan,3))+chunk(b"IEND",b""))


def pixel(image,xy):
    w,h,raw=image;x,y=xy
    if not 0<=x<w or not 0<=y<h: raise ValueError("Focus sample outside screen")
    start=(y*w+x)*4
    return list(raw[start:start+3])


def trial(a):
    if not 4<=a.count<=2000 or not 0<=a.reconnect<a.count: raise ValueError("bounded count/reconnect")
    out=a.out.resolve();out.mkdir(parents=True,exist_ok=True)
    rows=out/"commands.jsonl"
    if rows.exists(): raise FileExistsError(rows)
    src=a.checkout.resolve();base=src/"android/app/src/main/java/dev/hck/homecinema"
    cls=out/"classes";cls.mkdir()
    sp.run(["javac","-d",str(cls),*[str(base/f) for f in ("TvRemoteSession.java","RemoteInput.java","AdbWire.java")],str(HERE/"RemoteTrials.java")],check=True)
    avd=get_serial();adb=["adb","-s",avd]
    if sp.check_output(adb+["shell","getprop","ro.kernel.qemu"],text=True).strip()!="1" and sp.check_output(adb+["shell","getprop","ro.boot.qemu"],text=True).strip()!="1":
        raise RuntimeError("Refusing non-emulator target")
    for apk in (a.apk,a.test_apk):
        sp.run(adb+["install","-r","-t",str(apk.resolve())],check=True,timeout=120)
    tag=secrets.token_hex(8);proc=[]; samples=[]; shots=[]; errors=[];previous_readback=False;focused_rgb=None
    ident={"source":sp.check_output(["git","-C",str(src),"rev-parse","HEAD"],text=True).strip(),
           "apkSha256":hashlib.sha256(a.apk.read_bytes()).hexdigest(),"probeApkSha256":hashlib.sha256(a.test_apk.read_bytes()).hexdigest(),
           "transport":"host platform-tools adb, not Android Installer/libadb. Clock domains NOT subtracted.",
           "observation":"TvHome in debug test APK process; swap submitted is NOT display presentation; host observation includes logcat delivery.",
           "serial":avd,"sdk":sp.check_output(adb+["shell","getprop","ro.build.version.sdk"],text=True).strip(),
           "plannedCommands":a.count,"plannedReconnects":a.reconnect,
           "sparseReadbackEvery":a.capture_every,"readbackMetric":"Upper bound to seeing expected focus colour in emulator compositor after screenshot returns; includes observation cost, NOT hardware display time."}
    (out/"manifest.json").write_text(json.dumps(ident,indent=2))
    start=time.monotonic()
    try:
        with (out/"am-instrument.txt").open("w") as am, (out/"java.stderr").open("w") as err, rows.open("x",buffering=1) as record:
            log=sp.Popen(adb+["logcat","-T","1","-v","raw","-s","Node01RemoteTrial:I","*:S"],text=True,stdout=sp.PIPE,stderr=err)
            proc.append(log);probe=queue.Queue();threading.Thread(target=reader,args=(log.stdout,probe,tag+" "),daemon=True).start()
            instr=sp.Popen(adb+["shell","am","instrument","-w","-r","-e","node01RemoteToken",tag,"-e","node01RemoteRows",str(a.count),
                                  "-e","node01Kind",os.environ.get("NODE01_EMULATOR_KIND","tv"),"dev.hck.tv.test/dev.hck.tv.test.HubInstrumentation"],
                           stdout=am,stderr=sp.STDOUT)
            proc.append(instr)
            if next_line(probe,40,"instrumentation")[1]!="READY": raise RuntimeError("observer not ready")
            cli=sp.Popen(["java","-ea","-cp",str(cls),"dev.hck.homecinema.RemoteTrials",avd],text=True,stdin=sp.PIPE,stdout=sp.PIPE,stderr=err,bufsize=1)
            proc.append(cli);replies=queue.Queue();threading.Thread(target=reader,args=(cli.stdout,replies),daemon=True).start()
            def send(x): cli.stdin.write(str(x)+"\n");cli.stdin.flush()
            reconnect_at={1+math.floor(j*a.count/(a.reconnect+1)) for j in range(1,a.reconnect+1)}
            if len(reconnect_at)!=a.reconnect: raise AssertionError("duplicate reconnect schedule")
            for i in range(1,a.count+1):
                if i in reconnect_at:
                    send("reconnect")
                    if not next_line(replies,8,"reconnect")[1].startswith("reconnected "): raise RuntimeError("no reconnect")
                key=20 if i%2 else 19
                sent=time.monotonic_ns();send(key)
                ack,line=next_line(replies,15,"input")
                cmd=line.split()
                if len(cmd)!=6 or cmd[:2]!=["ack",str(key)]: raise RuntimeError(f"bad ACK {i}: {line}")
                observed,line=next_line(probe,12,"frame")
                frame=line.split()
                if len(frame)!=12 or frame[0]!="FRAME": raise RuntimeError("missing frame "+repr(frame))
                seq,received,repeats,input_to_view,dispatch,focus,commit,prev,to,x,y=map(int,frame[1:])
                expected=(1,2) if i%2 else (2,1)
                if (seq,received,repeats,prev,to)!=(i,key,0,*expected) or not dispatch<=focus<=commit or min(ack,observed)<sent:
                    raise AssertionError("wrong sequence, focus or timestamp: "+line)
                row=dict(i=i,key=key,warm=cmd[2]=="true",epochStart=i==1 or i in reconnect_at,
                         cliColdSetupMs=int(cmd[3]),cliPressToShellAckMs=int(cmd[4]),leaseToAckMs=int(cmd[5]),
                         hostIssueToAckMs=(ack-sent)/NS,hostIssueToObservedSubmitMs=(observed-sent)/NS,
                         tvInputEventAgeAtDispatchMs=input_to_view,tvDispatchToFocusMs=(focus-dispatch)/NS,
                         tvFocusToSubmitMs=(commit-focus)/NS,fromRoute=prev,toRoute=to,
                         hostIssueNs=sent,hostAckNs=ack,hostObservedNs=observed,
                         tvDispatchNs=dispatch,tvFocusNs=focus,tvCommitNs=commit)
                if row["warm"]==row["epochStart"]: raise AssertionError("unexpected reuse/reconnect classification")
                row["previousCommandSampledFramebuffer"]=previous_readback
                previous_readback=(i in (1,2) or bool(a.capture_every and i%a.capture_every==0 and i<a.count))
                if previous_readback:
                    t0=time.monotonic_ns();image=capture(adb);t1=time.monotonic_ns()
                    colour=pixel(image,(x,y))
                    if i in (1,2):
                        shots.append((image,(x,y)))
                        save_capture(image,out/f"focus-{i}.png")
                        if i==2:
                            first=pixel(shots[0][0],shots[0][1]);second=pixel(shots[1][0],shots[1][1])
                            if max(abs(u-v) for u,v in zip(first,second))>3:raise AssertionError("inconsistent focus swatch")
                            focused_rgb=first
                    elif max(abs(u-v) for u,v in zip(focused_rgb,colour))>3:
                        # The frame was committed, but a compositor screenshot can still contain the prior buffer.
                        # Observe once more; never repeat the user's key.
                        time.sleep(.025);image=capture(adb);t1=time.monotonic_ns();colour=pixel(image,(x,y))
                        row["readbackRepeated"]=True
                        if max(abs(u-v) for u,v in zip(focused_rgb,colour))>3:raise AssertionError(f"missing focus pixel on observation {i}")
                    row.update(hostIssueToObservedFocusPixelUpperMs=(t1-sent)/NS,readbackObservationCostMs=(t1-t0)/NS,focusRgb=colour)
                record.write(json.dumps(row,separators=(",",":"))+"\n");samples.append(row)
            send("quit")
            if cli.wait(timeout=8)!=0 or instr.wait(timeout=12)!=0: raise RuntimeError("nonzero observer or driver exit")
        result=(out/"am-instrument.txt").read_text(errors="replace")
        if "remoteFocusProof=PASS" not in result or "INSTRUMENTATION_CODE: -1" not in result: raise AssertionError("observer didn't confirm completion")
        images=[s[0] for s in shots];points=[s[1] for s in shots]
        colours=[[pixel(image,pt) for pt in points] for image in images]
        changed=[max(abs(a-b) for a,b in zip(colours[0][k],colours[1][k]))>=4 for k in (0,1)]
        (out/"framebuffer.json").write_text(json.dumps(dict(points=points,rgb=colours,focusRegionChanged=changed),indent=2))
        if not all(changed): raise AssertionError("focus swapped but colour in both sampled focus regions not corroborated")
    except BaseException as e:
        errors.append(str(e) or type(e).__name__);raise
    finally:
        for p in reversed(proc):
            if p.poll() is None:p.terminate()
        for p in reversed(proc):
            try:p.wait(timeout=3)
            except sp.TimeoutExpired:p.kill();p.wait(timeout=3)
        fields=["hostIssueToAckMs","hostIssueToObservedSubmitMs","cliPressToShellAckMs","cliColdSetupMs","tvInputEventAgeAtDispatchMs","tvDispatchToFocusMs","tvFocusToSubmitMs"]
        summary={"n":len(samples),"elapsedSeconds":round(time.monotonic()-start,3),"errors":errors,"modes":{}}
        for mode in ("warm","cold"):
            rs=[r for r in samples if r["warm"]==(mode=="warm")]
            summary["modes"][mode]={k:stats([r[k] for r in rs]) for k in fields}
        (out/"summary.json").write_text(json.dumps(summary,indent=2))


if __name__=="__main__":
    p=argparse.ArgumentParser()
    for k in ("checkout","apk","test-apk","out"):p.add_argument("--"+k,required=True,type=pathlib.Path)
    p.add_argument("--capture-every",type=int,default=0)
    p.add_argument("--count",type=int,default=1000);p.add_argument("--reconnect",type=int,default=30)
    trial(p.parse_args())
