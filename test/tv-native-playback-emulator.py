#!/usr/bin/env python3
"""Offline emulator proof of native MediaPlayer + pinned range transport.

Only a generated silent test pattern, ephemeral cert and synthetic binding.
The HTTP fixture is not a substitute for Hub.API proof (separate JVM suite).
"""
import hashlib
import http.server
import json
import pathlib
import re
import ssl
import subprocess
import tempfile
import threading
import time
import xml.etree.ElementTree as ET

ROOT=pathlib.Path(__file__).resolve().parents[1]
OUT=ROOT/"build/tv-hub-emulator"
OUT.mkdir(parents=True,exist_ok=True)
TV="a"*32;KEY="b"*64;COMMAND="c"*32;SESSION="d"*32
RECEIVER="dev.hck.tv/.PlaybackControlReceiver"
APP="dev.hck.tv"
REV=12

def adb(*args,timeout=30,input=None):
    return subprocess.check_output(["adb",*args],input=input,timeout=timeout).decode("utf-8",errors="replace").strip()

def wait_for(fn,label,seconds=25):
    deadline=time.monotonic()+seconds
    while time.monotonic()<deadline:
        if fn():return
        time.sleep(.15)
    raise AssertionError(label)

class State:
    def __init__(self,data):
        self.lock=threading.RLock();self.data=data;self.claimed=False;self.started=False
        self.ranges=[];self.reports=[];self.timings=[];self.controls={};self.finished={}
    def set_control(self,token,op,position=0):
        with self.lock:self.controls[token]=[op,position,False]
    def reported(self,kind):
        with self.lock:return any(r[0]==kind for r in self.reports)
    def outcome(self,token):
        with self.lock:return self.finished.get(token)
    def summary(self,status,first=False):
        row={"status":status,"commandId":COMMAND,"tvId":TV,"sessionId":SESSION,
             "title":"Synthetic local video","kind":"personal","mime":"video/mp4","bytes":len(self.data),"startPositionMs":3000}
        if first:row["firstClaim"]=True
        return row

class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version="HTTP/1.1"
    def log_message(self,*args):pass
    @property
    def state(self):return self.server.state
    def respond(self,code,body,typ,extra=None):
        self.send_response(code);self.send_header("Content-Type",typ);self.send_header("Content-Length",str(len(body)))
        self.send_header("Connection","close");self.send_header("Cache-Control","no-store")
        for k,v in (extra or {}).items():self.send_header(k,v)
        self.end_headers()
        try:self.wfile.write(body)
        except (BrokenPipeError,ConnectionResetError,ssl.SSLError):pass
        self.close_connection=True
    def json(self,row):self.respond(200,json.dumps(row).encode(),"application/json")
    def deny(self):self.respond(403,b"Forbidden","text/plain")
    def do_GET(self):
        if self.headers.get("X-Device")!=TV or self.headers.get("X-Access")!=KEY or self.headers.get("X-Rev")!=str(REV):
            return self.deny()
        command=self.headers.get("X-Playback-Command")
        sid=self.headers.get("X-Playback-Session")
        with self.state.lock:
            if self.path=="/playback/claim" and command==COMMAND:
                first=not self.state.claimed;self.state.claimed=True
                return self.json(self.state.summary("accepted",first))
            if self.path=="/playback/begin" and command==COMMAND and sid==SESSION and self.state.claimed:
                self.state.started=True
                return self.json(self.state.summary("loading"))
            if self.path=="/playback/status" and command==COMMAND and self.state.started:
                return self.json(self.state.summary("loading"))
            if self.path=="/playback/media" and sid==SESSION and self.state.started:
                match=re.fullmatch(r"bytes=(\d+)-(\d+)",self.headers.get("Range",""))
                if not match:return self.deny()
                a,b=map(int,match.groups())
                if a>b or b>=len(self.state.data) or b-a+1>512*1024:return self.deny()
                self.state.ranges.append([a,b])
                data=self.state.data[a:b+1]
                return self.respond(206,data,"video/mp4",{"Content-Range":f"bytes {a}-{b}/{len(self.state.data)}",
                    "Accept-Ranges":"bytes","Content-Encoding":"identity"})
            if self.path=="/playback/report" and sid==SESSION and self.state.started:
                raw=self.headers.get("X-Playback-Report","").split(":")
                if len(raw)!=6:return self.deny()
                try:report=[raw[0],*[int(n) for n in raw[1:5]],raw[5]]
                except ValueError:return self.deny()
                self.state.reports.append(report)
                timing=self.headers.get("X-Playback-Timing")
                if timing:
                    try:values=[int(v) for v in timing.split(":")]
                    except ValueError:return self.deny()
                    if len(values)!=6:return self.deny()
                    self.state.timings.append([report[0],*values])
                return self.json({"status":report[0]})
            if self.path=="/playback/control" and command in self.state.controls and self.state.started:
                op,pos,claimed=self.state.controls[command]
                self.state.controls[command][2]=True
                row={"status":"pending","controlId":command,"sessionId":SESSION,"operation":op,"positionMs":pos}
                if not claimed:row["firstClaim"]=True
                return self.json(row)
            if self.path=="/playback/control-result" and command in self.state.controls and self.state.controls[command][2]:
                result=self.headers.get("X-Result")
                if result not in ("applied","failed"):return self.deny()
                self.state.finished[command]=result
                return self.json({"status":result})
        self.deny()

def set_preferences(pin):
    home={"host":"127.0.0.1","id":TV,"key":KEY,"pin":pin}
    xml=ET.Element("map")
    ET.SubElement(xml,"string",name="home").text=json.dumps(home,separators=(",",":"))
    ET.SubElement(xml,"string",name="profile").text=json.dumps({"rev":REV})
    adb("shell","am","force-stop",APP)
    adb("shell","-T","run-as dev.hck.tv sh -c 'mkdir -p shared_prefs && cat > shared_prefs/hc.xml'",
        input=ET.tostring(xml,encoding="utf-8",xml_declaration=True))

def signal(state,token,op,position=0):
    state.set_control(token,op,position)
    result=adb("shell","am","broadcast","--user","current","-n",RECEIVER,
               "-a","dev.hck.tv.PLAYBACK_CONTROL","--es","controlId",token)
    assert "Broadcast completed: result=1" in result,result
    wait_for(lambda:state.outcome(token) is not None,f"no {op} confirmation",11)
    assert state.outcome(token)=="applied",(op,state.finished,state.reports)

def main():
    with tempfile.TemporaryDirectory(prefix="node01-tv-native-") as temp:
        temp=pathlib.Path(temp);video=temp/"synthetic.mp4";cert=temp/"cert.pem";key=temp/"key.pem"
        subprocess.run(["ffmpeg","-hide_banner","-loglevel","error","-nostdin","-y",
                        "-f","lavfi","-i","testsrc2=size=640x360:rate=15","-t","18","-an",
                        "-c:v","libx264","-pix_fmt","yuv420p","-preset","ultrafast","-crf","21",
                        "-g","15","-threads","2","-movflags","+faststart",str(video)],check=True)
        data=video.read_bytes();assert 10000<len(data)<8*1024*1024
        subprocess.run(["openssl","req","-x509","-newkey","rsa:2048","-nodes","-days","1","-subj","/CN=NODE01-fixture",
                        "-keyout",str(key),"-out",str(cert)],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,check=True)
        pin=hashlib.sha256(ssl.PEM_cert_to_DER_cert(cert.read_text())).hexdigest()
        state=State(data)
        server=http.server.ThreadingHTTPServer(("127.0.0.1",18761),Handler);server.state=state
        ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);ctx.minimum_version=ssl.TLSVersion.TLSv1_2
        ctx.load_cert_chain(cert,key);server.socket=ctx.wrap_socket(server.socket,server_side=True)
        thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
        try:
            adb("reverse","tcp:18761","tcp:18761")
            set_preferences(pin)
            opened=adb("shell","am","start","-W","--user","current","-n","dev.hck.tv/.TvPlayback",
                       "-a","dev.hck.tv.PLAY_PERSONAL","--es","commandId",COMMAND)
            assert "Error" not in opened and "Exception" not in opened,opened
            wait_for(lambda:state.reported("playing"),"No native rendered frame",40)
            with state.lock:
                assert state.ranges and any(r[0]=="playing" and r[3]==360 and r[4]>0 and abs(r[1]-3000)<=2000 for r in state.reports),state.reports
                assert any(r[0]=="playing" and 0<=r[1]<=40000 and r[2]==0 for r in state.timings),state.timings
            signal(state,"e"*32,"pause")
            assert state.reported("paused")
            signal(state,"f"*32,"seek",7000)
            with state.lock:assert any(r[0]=="paused" and abs(r[1]-7000)<=2000 for r in state.reports),state.reports
            signal(state,"1"*32,"play")
            adb("shell","input","keyevent","4")
            wait_for(lambda:state.reported("ended"),"No native terminal report",15)
            print("TV native pinned playback: actual 360p first frame, pause, seek, resume and exit PASSED")
        finally:
            with state.lock:(OUT/"native-playback-fixture.json").write_text(json.dumps({"ranges":state.ranges,"reports":state.reports,"timings":state.timings,"controls":state.finished},indent=2))
            try:adb("shell","am","force-stop",APP)
            finally:
                try:adb("reverse","--remove","tcp:18761")
                finally:server.shutdown();server.server_close()

if __name__=="__main__":main()
