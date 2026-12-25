"""Synthetic localhost TLS only. Test compiled pinned gate, not remote access."""
import pathlib,socket,ssl,subprocess,tempfile,threading,http.server,time,os,sys,select,signal
EXE=pathlib.Path(sys.argv[1]).resolve()
USER='node01-'+'1'*32
PASS='2'*64
def recv(s,n):
    out=b''
    while len(out)<n:
        chunk=s.recv(n-len(out))
        if not chunk: raise EOFError()
        out+=chunk
    return out
def auth(port,user=USER,password=PASS,fragment=False):
    s=socket.create_connection(('127.0.0.1',port),timeout=4)
    s.settimeout(4)
    def write(b):
        if fragment:
            for c in b:s.sendall(bytes([c]));time.sleep(.001)
        else:s.sendall(b)
    write(b'\x05\x01\x02');assert recv(s,2)==b'\x05\x02'
    u=user.encode();p=password.encode()
    write(bytes([1,len(u)])+u+bytes([len(p)])+p)
    return s,recv(s,2)
def request(s,target,port,cmd=1):
    name=target.encode();s.sendall(bytes([5,cmd,0,3,len(name)])+name+port.to_bytes(2,'big'))
    return recv(s,2)
class H(http.server.BaseHTTPRequestHandler):
    def do_HEAD(self):
        assert self.path=='/node01'
        self.send_response(204);self.end_headers()
    def log_message(self,*a):pass
def check(profile,server,ctx):
    proc=subprocess.Popen([str(EXE),str(profile),str(server.server_port)],
        stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.PIPE)
    port=0
    try:
        proc.stdin.write((PASS+'\n\n'+USER+'\n').encode());proc.stdin.flush();proc.stdin.close()
        ready=select.select([proc.stdout],[],[],5)[0]
        assert ready,'start timeout'
        line=proc.stdout.readline().decode().strip();assert line.startswith('READY '),line
        port=int(line.split()[1]);assert 0<port<=65535 and proc.poll() is None
        owned=set()
        for fd in pathlib.Path(f'/proc/{proc.pid}/fd').iterdir():
            try:target=os.readlink(fd)
            except FileNotFoundError:continue
            if target.startswith('socket:['):owned.add(target[8:-1])
        listeners=[]
        for kind in ('tcp','tcp6'):
            for l in pathlib.Path('/proc/net/'+kind).read_text().splitlines()[1:]:
                f=l.split()
                if f[3]=='0A' and f[9] in owned:listeners.append((kind,f[1]))
        assert listeners==[('tcp',f'0100007F:{port:04X}')],listeners
        with socket.create_connection(('127.0.0.1',port),timeout=2) as s:
            s.sendall(b'\x05\x01\x00');assert recv(s,2)==b'\x05\xff'
        s,a=auth(port,password='3'*64);assert a==b'\x01\x01';s.close()
        s,a=auth(port);assert a==b'\x01\x00'
        assert request(s,'example.invalid',server.server_port)[1]!=0;s.close()
        s,a=auth(port);assert a==b'\x01\x00'
        assert request(s,'localhost',server.server_port+1)[1]!=0;s.close()
        s,a=auth(port);assert a==b'\x01\x00'
        try:
            request(s,'localhost',server.server_port,3)
            raise AssertionError('UDP accepted')
        except (EOFError,ConnectionResetError):pass
        s.close()
        s,a=auth(port,fragment=True);assert a==b'\x01\x00'
        assert request(s,'localhost',server.server_port)==b'\x05\x00'
        tail=recv(s,2);assert tail[0]==0 and tail[1]==1
        recv(s,6)
        with ctx.wrap_socket(s,server_hostname='localhost') as tls:
            tls.sendall(b'HEAD /node01 HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n')
            assert b'204' in tls.recv(512).split(b'\r\n')[0]
        # An invalid TLS trust chain must fail verification, never use insecure mode.
        s,a=auth(port);assert a==b'\x01\x00'
        assert request(s,'localhost',server.server_port)==b'\x05\x00'
        recv(s,8)
        try:
            with ssl.create_default_context().wrap_socket(s,server_hostname='localhost'):pass
            raise AssertionError('bad chain accepted')
        except ssl.SSLCertVerificationError:pass
        s.close()
    finally:
        proc.terminate()
        try:proc.wait(3)
        except subprocess.TimeoutExpired:proc.kill();proc.wait(3)
    if port:
        with socket.socket() as s:assert s.connect_ex(('127.0.0.1',port))!=0
    assert PASS.encode() not in proc.stderr.read()
    print(f'ByeDPI profile {profile}: loopback/auth/allowlist/UDP denial/fragmented frames/TLS/stop PASS')
with tempfile.TemporaryDirectory() as tmp:
    cert=pathlib.Path(tmp)/'cert.pem';key=pathlib.Path(tmp)/'key.pem'
    subprocess.run(['openssl','req','-x509','-nodes','-newkey','rsa:2048','-days','1','-keyout',str(key),'-out',str(cert),
                    '-subj','/CN=localhost','-addext','subjectAltName=DNS:localhost'],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
    server=http.server.HTTPServer(('127.0.0.1',0),H)
    tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);tls.load_cert_chain(cert,key)
    server.socket=tls.wrap_socket(server.socket,server_side=True)
    thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
    try:
        client=ssl.create_default_context(cafile=str(cert))
        for profile in range(5):check(profile,server,client)
    finally:server.shutdown();server.server_close()

# Capture the exact synthetic ClientHello at the allowed local target. The
# TCP stream is not a packet trace; only record-boundary changes can be
# asserted portably. Every profile must preserve the handshake bytes. 
def capture_hello(profile):
    client=ssl.create_default_context()
    incoming=ssl.MemoryBIO();outgoing=ssl.MemoryBIO()
    hello=client.wrap_bio(incoming,outgoing,server_hostname='localhost')
    try:hello.do_handshake()
    except ssl.SSLWantReadError:pass
    raw=outgoing.read();assert raw[0]==22 and len(raw)==5+int.from_bytes(raw[3:5],'big')
    payload=raw[5:];assert payload[0]==1 and b'localhost' in payload
    with socket.socket() as capture:
        capture.bind(('127.0.0.1',0));capture.listen(1);capture.settimeout(2)
        target=capture.getsockname()[1]
        proc=subprocess.Popen([str(EXE),str(profile),str(target)],stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL)
        try:
            proc.stdin.write((PASS+'\n\n'+USER+'\n').encode());proc.stdin.flush();proc.stdin.close()
            assert select.select([proc.stdout],[],[],2)[0]
            ready=proc.stdout.readline().decode().strip();assert ready.startswith('READY ')
            port=int(ready.split()[1])
            s,a=auth(port);assert a==b'\x01\x00'
            with s:
                assert request(s,'localhost',target)==b'\x05\x00';recv(s,8)
                s.sendall(raw)
                conn,_=capture.accept()
                with conn:
                    conn.settimeout(2);records=[];received=b''
                    while len(received)<len(payload):
                        h=recv(conn,5);assert h[0]==22 and h[1:3]==raw[1:3]
                        n=int.from_bytes(h[3:5],'big');assert 0<n<=len(payload)
                        records.append(n);received+=recv(conn,n)
                        assert len(records)<=3
                    assert received==payload,(profile,records)
                    if profile in (3,4):
                        assert len(records)==2 and payload.index(b'localhost')<records[0]<payload.index(b'localhost')+len(b'localhost'),(profile,records)
                    else:assert records==[len(payload)],(profile,records)
                    print(f'ByeDPI profile {profile}: exact ClientHello bytes / TLS record count {len(records)} PASS')
        finally:
            proc.terminate()
            try:proc.wait(3)
            except subprocess.TimeoutExpired:proc.kill();proc.wait(3)
for profile in range(5):capture_hello(profile)

# User text is never forwarded to the actual upstream getopt parser.
for profile in ('5','-1','01','--fake','2.0','2 --fake'):
    rejected=subprocess.run([str(EXE),profile,'44443'],input=b'',capture_output=True,timeout=2)
    assert rejected.returncode!=0 and b'READY' not in rejected.stdout

# App-owned process must not survive its parent even if explicit stop is missed.
helper="""import subprocess,sys
p=subprocess.Popen([sys.argv[1],"0","44443"],stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL)
p.stdin.write(("2"*64+"\\n\\nnode01-"+"1"*32+"\\n").encode());p.stdin.flush();p.stdin.close()
print(p.pid,p.stdout.readline().decode().strip(),flush=True)
"""
parent=subprocess.run([sys.executable,'-c',helper,str(EXE)],capture_output=True,text=True,timeout=6,check=True)
pid,ready,port=parent.stdout.strip().split();assert ready=='READY';port=int(port)
for _ in range(30):
    with socket.socket() as s:
        if s.connect_ex(('127.0.0.1',port))!=0:break
    time.sleep(.05)
else:raise AssertionError('listener remained open after parent exit')
print('ByeDPI parent-death listener cleanup PASS')

# The test-only build shortens the hard lifetime to three seconds. The
# production build always uses 600 seconds and never accepts a duration.
proc=subprocess.Popen([str(EXE),'0','44443'],stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,preexec_fn=lambda:signal.pthread_sigmask(signal.SIG_BLOCK,{signal.SIGALRM}))
try:
    proc.stdin.write((PASS+'\n\n'+USER+'\n').encode());proc.stdin.flush();proc.stdin.close()
    assert select.select([proc.stdout],[],[],2)[0]
    line=proc.stdout.readline().decode().strip();assert line.startswith('READY ')
    port=int(line.split()[1])
    assert proc.wait(5)!=0
    with socket.socket() as s:assert s.connect_ex(('127.0.0.1',port))!=0
finally:
    if proc.poll() is None:proc.kill();proc.wait(3)
print('ByeDPI enforced lifetime listener cleanup PASS')
