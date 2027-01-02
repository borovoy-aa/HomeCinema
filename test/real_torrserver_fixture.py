"""Real local libtorrent seeder, synthetic content, isolated network only."""
import os
import hashlib
import http.server
import json
import pathlib
import socket
import libtorrent as lt
import struct
import subprocess
import sys
import tempfile
import threading
import time
import urllib.parse
import urllib.error
import urllib.request

PEER_IP = "11.255.255.254"
DAEMON_IP = "11.255.255.253"
PIECE = 16384
PAYLOAD = b"".join(hashlib.sha256(str(i).encode()).digest() for i in range(16384))
def benc(v):
    if isinstance(v, int):
        return b"i" + str(v).encode() + b"e"
    if isinstance(v, bytes):
        return str(len(v)).encode() + b":" + v
    if isinstance(v, dict):
        return b"d" + b"".join(benc(k) + benc(v[k]) for k in sorted(v)) + b"e"
    raise ValueError(type(v))

CHAIN=os.environ.get('NODE01_CHAIN_LINK')
if CHAIN:
    # Generated test pattern, no sound, no third-party media.
    PAYLOAD=subprocess.check_output(['ffmpeg','-hide_banner','-loglevel','error','-f','lavfi','-i','testsrc2=size=640x360:rate=25','-t','3','-an','-c:v','mpeg4','-q:v','3','-threads','1','-movflags','frag_keyframe+empty_moov','-f','mp4','pipe:1'])
    assert 49176<len(PAYLOAD)<4*1024*1024
INFO = benc({b"length":len(PAYLOAD), b"name":b"fixture.mp4", b"piece length":PIECE,
             b"pieces":b"".join(hashlib.sha1(PAYLOAD[i:i+PIECE]).digest()
                               for i in range(0, len(PAYLOAD), PIECE))})
# libtorrent v2.0.12 src/ut_metadata.cpp disables BEP9 for private metainfo.
# This synthetic swarm is instead isolated by namespace, DHT/PEX disabled and
# one fixture tracker. No external connectivity or public peer advertising.
HASH = hashlib.sha1(INFO).digest()
COUNT = len(PAYLOAD)//PIECE
events = {"tracker":0,"announce":0}
lock = threading.Lock()
def count(key):
    with lock:
        events[key] += 1

class Tracker(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        count("announce")
        if self.path == "/trackers.txt":
            body = f"http://fixture.invalid:{self.server.server_port}/announce\n".encode()
            self.send_response(200);self.send_header("Content-Length",str(len(body)));self.end_headers();self.wfile.write(body);return
        q=urllib.parse.urlsplit(self.path).query
        # Only exact fixture hash; no redirect or unknown torrent.
        info = next((urllib.parse.unquote_to_bytes(x[10:]) for x in q.split("&") if x.startswith("info_hash=")), None)
        if info != HASH:
            self.send_error(400);return
        count("tracker")
        body=benc({b"interval":60,b"complete":1,b"incomplete":0,b"peers":socket.inet_aton(PEER_IP)+struct.pack("!H",18092)})
        self.send_response(200);self.send_header("Content-Type","text/plain");self.send_header("Content-Length",str(len(body)));self.end_headers();self.wfile.write(body)
    def log_message(self,*_):
        pass

def main():
    # Absolute precondition: namespace must have no default route in either family.
    for family in ("-4","-6"):
        assert not subprocess.check_output(["ip",family,"route","show","default"]).strip()
    assert subprocess.check_output(["ip","-brief","link"]).decode().splitlines()[0].startswith("lo")
    tracker=http.server.ThreadingHTTPServer((PEER_IP,0),Tracker)
    threading.Thread(target=tracker.serve_forever,daemon=True).start()
    port=18090
    url=f"http://fixture.invalid:{tracker.server_port}/announce"
    magnet=f"magnet:?xt=urn:btih:{HASH.hex()}&tr={urllib.parse.quote(url,safe='')}"
    if os.environ.get('NODE01_CHAIN_SELECTED_ID'):
        # A distinct original tracker URL served by the same isolated fixture.
        # Neither parameter is generated on the receiving phone/TV path.
        magnet+='&tr='+urllib.parse.quote(url+'?fixture=secondary',safe='')
    with tempfile.TemporaryDirectory() as tmp:
        d=pathlib.Path(tmp)
        if CHAIN:pathlib.Path(CHAIN).write_text(magnet)
        (d/"fixture.mp4").write_bytes(PAYLOAD)
        (d/"payload.bin").write_bytes(PAYLOAD)
        # A standard peer is required because the pinned daemon initiates
        # encrypted BitTorrent handshakes. Do not alter production policy.
        session=lt.session({"listen_interfaces":PEER_IP+":18092","outgoing_interfaces":PEER_IP,
            "enable_dht":False,"enable_lsd":False,"enable_upnp":False,"enable_natpmp":False,
            "enable_incoming_utp":False,"enable_outgoing_utp":False,
            "alert_mask":int(lt.alert.category_t.all_categories)})
        meta=d/"fixture.torrent"
        meta.write_bytes(b"d4:info"+INFO+b"e")
        info=lt.torrent_info(str(meta))
        assert str(info.info_hash())==HASH.hex()
        assert session.listen_port()==18092, session.listen_port()
        handle=session.add_torrent({"ti":info,"save_path":tmp,"flags":lt.torrent_flags.seed_mode})
        for _ in range(40):
            if handle.status().is_seeding:break
            time.sleep(.25)
        else:raise RuntimeError("synthetic peer did not seed")
        (d/"accs.db").write_text(json.dumps({"home":"fixture"}))
        (d/"settings.json").write_text(json.dumps({"BitTorr":{
            "StoreSettingsInJson":True,"CacheSize":16*1024*1024,"ReaderReadAHead":20,
            "PreloadCache":0,"ConnectionsLimit":10,"TorrentDisconnectTimeout":60,
            "RetrackersMode":0,"DisableDHT":True,"DisablePEX":True,"DisableUPNP":True,
            "DisableUTP":True,"EnableIPv6":False,"EnableDLNA":False,"EnableBonjour":False,
            "EnableLPD":False,"EnableRutorSearch":False,"EnableTorznabSearch":False,"EnableDebug":True,"TrackersListURL":f"http://fixture.invalid:{tracker.server_port}/trackers.txt"}}))
        with open(d/"daemon.log","wb") as log:
            proc=subprocess.Popen([sys.argv[1],"--ip","127.0.0.1","--port",str(port),
                "--httpauth","--path",tmp,"--torrentaddr",DAEMON_IP+":18091","--pubipv4",DAEMON_IP],stdout=log,stderr=log)
            try:
                for _ in range(60):
                    try:
                        req=urllib.request.Request(f"http://127.0.0.1:{port}/echo",headers={"Authorization":"Basic aG9tZTpmaXh0dXJl"})
                        with urllib.request.urlopen(req,timeout=1) as response:
                            if response.status==200:break
                    except OSError:time.sleep(.25)
                else:raise RuntimeError("daemon did not start")
                # Verify the exact pinned service's missing-hash contract before any ADD.
                # A nonempty router 404 or a 401/503/transport error is NOT equivalent.
                missing=urllib.request.Request(f"http://127.0.0.1:{port}/torrents",
                    data=json.dumps({"action":"get","hash":HASH.hex()}).encode(),
                    headers={"Authorization":"Basic aG9tZTpmaXh0dXJl","Content-Type":"application/json"})
                try:
                    with urllib.request.urlopen(missing,timeout=3):
                        raise AssertionError("unadded fixture hash should not be found")
                except urllib.error.HTTPError as e:
                    with e:
                        body=e.read(1)
                        assert e.code==404 and body==b"", (e.code,len(body))
                print("TorrServer MatriX.152 before ADD: authenticated exact hash lookup HTTP 404 with empty body PASS",flush=True)
                if CHAIN:
                    received=d/'received.mp4'
                    subprocess.run(['java','-ea','-cp',sys.argv[2],'dev.hck.homecinema.RealSearchSelection',HASH.hex(),str(port),str(d/'payload.bin'),str(received)],check=True,timeout=75)
                    def frame(file):
                        data=subprocess.check_output(['ffmpeg','-v','error','-i',str(file),'-frames:v','1','-f','framemd5','pipe:1'])
                        row=[x for x in data.splitlines() if x and not x.startswith(b'#')]
                        assert len(row)==1
                        return row[0]
                    assert frame(received)==frame(d/'fixture.mp4')
                    print('One chain: generated source -> real Prowlarr -> selected phone ID -> real peer -> identical bytes -> first decoded reference frame PASS',flush=True)
                else:
                    subprocess.run(["java","-ea","-cp",sys.argv[2],"dev.hck.homecinema.RealTorrServerFixture",magnet,str(port),str(d/"payload.bin")],check=True,timeout=60)
                assert events["tracker"]>0,events
                uploaded=handle.status().total_payload_upload
                assert uploaded>0,uploaded
                print("Isolated tracker and real encrypted-capable libtorrent seeder upload:",events,"payload bytes",uploaded)
            except BaseException:
                log.flush()
                print("Fixture event counts at failure:",events,"payload",handle.status().total_payload_upload,flush=True)
                print("Seeder:",handle.status().state,"peers",handle.status().num_peers,"listen",session.listen_port(),flush=True)
                for alert in session.pop_alerts()[-100:]:
                    print(type(alert).__name__,str(alert)[:300],flush=True)
                print((d/"daemon.log").read_text(errors="replace")[-5000:])
                raise
            finally:
                proc.terminate()
                try:proc.wait(5)
                except subprocess.TimeoutExpired:proc.kill();proc.wait()
    tracker.shutdown()

if __name__ == "__main__":
    main()
