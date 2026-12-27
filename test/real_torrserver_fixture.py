"""Private synthetic BitTorrent peer; never run outside a route-free namespace."""
import hashlib
import http.server
import json
import pathlib
import re
import socket
import socketserver
import struct
import subprocess
import sys
import tempfile
import threading
import time
import urllib.parse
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

INFO = benc({b"length":len(PAYLOAD), b"name":b"fixture.mp4", b"piece length":PIECE,
             b"pieces":b"".join(hashlib.sha1(PAYLOAD[i:i+PIECE]).digest()
                               for i in range(0, len(PAYLOAD), PIECE)), b"private":1})
HASH = hashlib.sha1(INFO).digest()
COUNT = len(PAYLOAD)//PIECE
events = {"metadata":0, "pieces":0, "tracker":0, "announce":0, "handshake":0, "extension":0}
lock = threading.Lock()
def count(key):
    with lock:
        events[key] += 1

def exact(s, length):
    out = bytearray()
    while len(out) < length:
        b = s.recv(length-len(out))
        if not b:
            raise EOFError()
        out.extend(b)
    return bytes(out)

class Peer(socketserver.BaseRequestHandler):
    def handle(self):
        s = self.request
        s.settimeout(45)
        peer_metadata_id = None
        def send(body):
            s.sendall(struct.pack("!I", len(body)) + body)
        try:
            h = exact(s,68)
            count("handshake")
            if h[:20] != b"\x13BitTorrent protocol" or h[28:48] != HASH:
                return
            s.sendall(b"\x13BitTorrent protocol" + b"\0"*5 + b"\x10\0\0" + HASH + b"-N01FIX-123456789012")
            # Advertise all verified synthetic pieces and support BEP 9 metadata.
            send(b"\x05" + b"\xff"*(COUNT//8))
            send(b"\x14\0" + benc({b"m":{b"ut_metadata":1},b"metadata_size":len(INFO)}))
            while True:
                n = struct.unpack("!I",exact(s,4))[0]
                if n == 0:
                    continue
                if not 1 <= n <= 65536:
                    return
                body = exact(s,n)
                if body[0] == 2:   # interested
                    send(b"\x01")
                elif body[0] == 6 and n == 13:
                    idx,offset,length = struct.unpack("!III",body[1:])
                    if idx >= COUNT or length > PIECE or offset+length > PIECE:
                        return
                    start = idx*PIECE+offset
                    send(b"\x07"+struct.pack("!II",idx,offset)+PAYLOAD[start:start+length])
                    count("pieces")
                elif body[:2] == b"\x14\0":
                    m = re.search(rb"11:ut_metadatai([0-9]+)e",body[2:])
                    if m:
                        peer_metadata_id = int(m.group(1))
                        count("extension")
                elif body[:2] == b"\x14\x01" and peer_metadata_id is not None:
                    m = re.search(rb"5:piecei([0-9]+)e",body[2:])
                    if m and b"8:msg_typei0e" in body and int(m.group(1)) == 0:
                        send(bytes([20,peer_metadata_id])+benc({b"msg_type":1,b"piece":0,b"total_size":len(INFO)})+INFO)
                        count("metadata")
        except (OSError,EOFError):
            pass

class Tracker(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        count("announce")
        q=urllib.parse.urlsplit(self.path).query
        # Only exact fixture hash; no redirect or unknown torrent.
        info = next((urllib.parse.unquote_to_bytes(x[10:]) for x in q.split("&") if x.startswith("info_hash=")), None)
        if info != HASH:
            self.send_error(400);return
        count("tracker")
        body=benc({b"interval":60,b"complete":1,b"incomplete":0,b"peers":socket.inet_aton(PEER_IP)+struct.pack("!H",peer.server_address[1])})
        self.send_response(200);self.send_header("Content-Type","text/plain");self.send_header("Content-Length",str(len(body)));self.end_headers();self.wfile.write(body)
    def log_message(self,*_):
        pass

class ThreadServer(socketserver.ThreadingTCPServer):
    daemon_threads=True

def main():
    # Absolute precondition: namespace must have no default route in either family.
    for family in ("-4","-6"):
        assert not subprocess.check_output(["ip",family,"route","show","default"]).strip()
    assert subprocess.check_output(["ip","-brief","link"]).decode().splitlines()[0].startswith("lo")
    global peer
    peer=ThreadServer((PEER_IP,0),Peer)
    tracker=http.server.ThreadingHTTPServer((PEER_IP,0),Tracker)
    for server in (peer,tracker):
        threading.Thread(target=server.serve_forever,daemon=True).start()
    port=18090
    url=f"http://fixture.invalid:{tracker.server_port}/announce"
    magnet=f"magnet:?xt=urn:btih:{HASH.hex()}&tr={urllib.parse.quote(url,safe='')}"
    with tempfile.TemporaryDirectory() as tmp:
        d=pathlib.Path(tmp)
        (d/"payload.bin").write_bytes(PAYLOAD)
        (d/"accs.db").write_text(json.dumps({"home":"fixture"}))
        (d/"settings.json").write_text(json.dumps({"BitTorr":{
            "StoreSettingsInJson":True,"CacheSize":16*1024*1024,"ReaderReadAHead":20,
            "PreloadCache":0,"ConnectionsLimit":10,"TorrentDisconnectTimeout":60,
            "RetrackersMode":0,"DisableDHT":True,"DisablePEX":True,"DisableUPNP":True,
            "DisableUTP":True,"EnableIPv6":False,"EnableDLNA":False,"EnableBonjour":False,
            "EnableLPD":False,"EnableRutorSearch":False,"EnableTorznabSearch":False,"EnableDebug":True,"TrackersListURL":url}}))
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
                subprocess.run(["java","-ea","-cp",sys.argv[2],"dev.hck.homecinema.RealTorrServerFixture",magnet,str(port),str(d/"payload.bin")],check=True,timeout=60)
                assert all(events[key] for key in ("tracker","metadata","pieces","handshake","extension")),events
                print("Isolated tracker, metadata and actual data requests:",events)
            except BaseException:
                log.flush()
                print("Fixture event counts at failure:",events,flush=True)
                print((d/"daemon.log").read_text(errors="replace")[-5000:])
                raise
            finally:
                proc.terminate()
                try:proc.wait(5)
                except subprocess.TimeoutExpired:proc.kill();proc.wait()
    tracker.shutdown();peer.shutdown()

if __name__ == "__main__":
    main()
