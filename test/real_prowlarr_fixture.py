"""Genuine Prowlarr 3.1.0.5799; entirely synthetic local search, no downloads.
Run ONLY in an isolated loopback-only netns. The first scenarios use a test
SOCKS relay and subsequent profiles use the production-form native host binary.
No Android, ISP or external source behavior is claimed."""
import html
import re, contextlib, http.server, json, os, pathlib, secrets, select, socket, socketserver, ssl, subprocess, sys, tempfile, threading, time, urllib.error, urllib.parse, urllib.request, xml.etree.ElementTree as ET
EXE=pathlib.Path(sys.argv[1]).resolve()
CP=sys.argv[2]
NATIVE=pathlib.Path(sys.argv[3]).resolve()
# The production-form gate intentionally rejects 127/8. This address exists
# only on lo in the no-default-route network namespace (never a remote host).
SYNTHETIC_IP='11.255.255.254'
assert socket.if_nameindex()==[(1,'lo')],socket.if_nameindex()
SOURCE='authorized.example.org'; OTHER='independent.example.org'; VALID='prowlarr.servarr.com'
KEY=secrets.token_hex(16); USER='node01-'+secrets.token_hex(16); PASS=secrets.token_hex(32)
hits=[]; proxy_hits=[]; blocked=False; selected_recovery=False
soak_hits={}; extra_hits={}; paired_hosts={}
native_hits=[]; native_pid_file=None; native_profile=None
LOCK=threading.Lock()
route_evidence=None
connection_seq=0
TITLE='NODE01 synthetic legal test item'
REQ='NODE01 synthetic'
DEFINITION="""id: {id}
name: {name}
description: Synthetic fixture only
language: en-US
type: public
encoding: UTF-8
links:
  - https://{host}/
caps:
  categorymappings:
    - {{id: 1, cat: Other, desc: Fixture}}
  modes:
    search: [q]
settings: []
search:
  paths:
    - path: search
  inputs:
    q: "{{{{ .Keywords }}}}"
  rows:
    selector: table tr.fixture
  fields:
    category:
      text: "1"
    title:
      selector: .title
    details:
      selector: .title
      attribute: href
    download:
      selector: .download
      attribute: href
    size:
      text: "1 MB"
    seeders:
      text: "1"
    leechers:
      text: "0"
    date:
      text: now
"""
def exact(s,n):
    b=b''
    while len(b)<n:
        p=s.recv(n-len(b))
        if not p: raise EOFError()
        b+=p
    return b
class Socks(socketserver.BaseRequestHandler):
    def handle(self):
        c=self.request;c.settimeout(5)
        try:
            v,n=exact(c,2);methods=exact(c,n)
            assert v==5
            if getattr(self.server,'require_auth',True):
                assert 2 in methods
                c.sendall(b'\x05\x02')
                v,n=exact(c,2);u=exact(c,n)
                p=exact(c,exact(c,1)[0])
                if v!=1 or u.decode()!=USER or p.decode()!=PASS:
                    c.sendall(b'\x01\x01');return
                c.sendall(b'\x01\x00')
            else:
                assert 0 in methods
                c.sendall(b'\x05\x00')
            v,cmd,rsv,atype=exact(c,4)
            if (v,cmd,rsv,atype)!=(5,1,0,3):
                with LOCK:proxy_hits.append(('NON_DOMAIN',atype))
                c.sendall(b'\x05\x08\x00\x01\x00\x00\x00\x00\x00\x00');return
            host=exact(c,exact(c,1)[0]).decode();port=int.from_bytes(exact(c,2),'big')
            with LOCK:proxy_hits.append((host,port))
            if host not in (SOURCE,VALID) or port!=443:
                c.sendall(b'\x05\x02\x00\x01\x00\x00\x00\x00\x00\x00');return
            # Same endpoint certificate; distinct port records proxy versus direct.
            with socket.create_connection(('127.0.0.1',4443),timeout=3) as up:
                c.sendall(b'\x05\x00\x00\x01\x7f\x00\x00\x01\x00\x00')
                deadline=time.monotonic()+15
                while time.monotonic()<deadline:
                    readable,_,_=select.select([c,up],[],[],2)
                    for src in readable:
                        data=src.recv(32768)
                        if not data:return
                        (up if src is c else c).sendall(data)
        except (OSError,EOFError,AssertionError):return
class ThreadTCP(socketserver.ThreadingTCPServer):
    allow_reuse_address=True;daemon_threads=True
def native_owns_connection(client,server):
    """Observe the live accepted connection's opposite socket inode, then
    verify its owning PID is the exact native child, not Prowlarr or a relay."""
    if native_pid_file is None:return False
    try:
        pid=int(native_pid_file.read_text())
        def endpoint(pair):
            return socket.inet_aton(pair[0])[::-1].hex().upper()+':'+format(pair[1],'04X')
        local,remote=endpoint(client),endpoint(server)
        owned=set()
        for fd in pathlib.Path('/proc',str(pid),'fd').iterdir():
            try:target=os.readlink(fd)
            except FileNotFoundError:continue
            if target.startswith('socket:['):owned.add(target[8:-1])
        # Linux may present an IPv4-mapped socket in tcp6, particularly
        # when an implementation uses a dual-stack listener internally.
        def normalize(value):
            addr,port=value.split(':')
            if len(addr)==32 and addr.startswith('0000000000000000FFFF0000'):addr=addr[-8:]
            return addr+':'+port
        matches=[];observed=[]
        for table in ('tcp','tcp6'):
            for row in pathlib.Path('/proc',str(pid),'net',table).read_text().splitlines()[1:]:
                fields=row.split()
                pair=(normalize(fields[1]),normalize(fields[2]))
                if fields[9] in owned:observed.append((table,*pair,fields[3]))
                if pair==(local,remote):
                    matches.append((table,fields[3],fields[9] in owned))
                    if fields[3]!='0A' and fields[9] in owned:return True
        # Fixture-only diagnostic: all endpoints are synthetic in our netns.
        if native_profile is not None:
            print(f'Fixture socket check not native: profile={native_profile} pair={local}->{remote} matched={matches} owned={observed}',flush=True)
    except (OSError,ValueError) as error:
        print(f'Fixture socket observation unavailable: {type(error).__name__}',flush=True)
    return False
class HTTP(http.server.BaseHTTPRequestHandler):
    protocol_version='HTTP/1.1'
    def setup(self):
        global connection_seq
        super().setup()
        with LOCK:
            connection_seq+=1
            self.fixture_connection=connection_seq
    def do_GET(self):
        parsed=urllib.parse.urlsplit(self.path);host=self.headers.get('Host','').split(':')[0]
        port=self.server.server_port
        marker=next((m.group(0) for q in urllib.parse.parse_qs(parsed.query).values() for value in q
            if (m:=re.fullmatch(r'node01probe[fr][0-9a-f]{32}',value,re.I))),None)
        if marker:marker=marker.lower()
        # Preserve existing close behavior except explicitly marked reuse
        # probes; the client can still request closure on any connection.
        close=not marker or marker.startswith('node01probef') or self.close_connection
        conn_header=self.headers.get('Connection','').lower().strip()
        conn_header=conn_header if conn_header in ('close','keep-alive') else 'absent' if not conn_header else 'other'
        if close:self.close_connection=True
        with LOCK:
            hits.append((host,parsed.path,port))
            if marker and route_evidence is not None:
                with route_evidence.open('a',encoding='ascii') as evidence:
                    evidence.write(f"{marker}\t{host}\t{port}\t{self.client_address[1]}\t{time.monotonic_ns()}\t{self.fixture_connection}\t{self.request_version}\t{conn_header}\t{'closed' if close else 'keepalive'}\n")
        native_required=native_pid_file is not None and port==443 and host in (SOURCE,VALID)
        native_owned=native_owns_connection(self.client_address,self.connection.getsockname()) if native_pid_file is not None else False
        if native_pid_file is not None and host in (SOURCE,VALID,OTHER) and port==443:
            with LOCK:native_hits.append((native_profile,host,parsed.path,native_owned))
        if native_required and not native_owned:
            body=b'fixture route ownership failed';code=503;kind='text/plain'
        elif host==VALID and parsed.path=='/v1/ping' and (port==4443 or native_owned):
            body=b'pong';code=200;kind='text/plain'
        elif host=='indexers.prowlarr.com' and parsed.path=='/master/12':
            body=b'[]';code=200;kind='application/json'
        elif host in (SOURCE,OTHER) and parsed.path=='/search':
            if blocked and host==SOURCE and port==443 and not native_owned:
                body=b'fixture network unavailable';code=503;kind='text/plain'
            else:
                link='/never-download'
                queries=urllib.parse.parse_qs(parsed.query).get('q',[])
                matched=[(m.group(1),int(m.group(2))) for q in queries if (m:=re.fullmatch(re.escape(TITLE)+r' (smoke|soak|extra)([1-9][0-9]{0,2})',q))] if os.environ.get('NODE01_SEARCH_SOAK_DIR') else []
                if matched:
                    with LOCK:
                        for phase,seq in matched:
                            target=extra_hits if phase=="extra" else soak_hits
                            target[seq]=target.get(seq,0)+1
                            if os.environ.get("NODE01_SEARCH_SOAK_MODE")=="paired":
                                seen=paired_hosts.setdefault(seq,{})
                                seen[host]=seen.get(host,0)+1
                chain_query=TITLE in queries or bool(matched)
                if chain_query and chain_link.is_file():
                    link=html.escape(chain_link.read_text(),quote=True)
                body=('<table><tr class="fixture"><td><a class="title" href="/details">'+TITLE+'</a><a class="download" href="'+link+'">fake</a></td></tr></table>').encode()
                if chain_link.is_file() and chain_query:
                    # Independent second BTIH; it is selectable but deliberately not seeded.
                    body=body.replace(b'</table>',('<tr class="fixture"><td><a class="title" href="/other">'+TITLE+' alternate</a><a class="download" href="magnet:?xt=urn:btih:'+'9'*40+'">fixture</a></td></tr></table>').encode())
                if selected_recovery and host==SOURCE and TITLE in queries:body=b'<table></table>'
                code=200;kind='text/html'
        else:body=b'no external or content request';code=404;kind='text/plain'
        self.send_response(code);self.send_header('Content-Type',kind);self.send_header('Content-Length',str(len(body)));
        if close:self.send_header('Connection','close')
        self.end_headers();self.wfile.write(body)
    def log_message(self,*args):pass
def api(method,path,data=None,timeout=50):
    raw=None if data is None else json.dumps(data).encode()
    req=urllib.request.Request('http://127.0.0.1:9696/api/v1/'+path,data=raw,method=method,
        headers={'X-Api-Key':KEY,'Content-Type':'application/json'})
    try:
        with urllib.request.urlopen(req,timeout=timeout) as r:
            body=r.read(8*1024*1024)
            return json.loads(body) if body else None
    except urllib.error.HTTPError as e:
        # Synthetic fixture only: report schema validation messages without keys.
        b=e.read(4096).decode(errors='replace').replace(KEY,'[redacted]').replace(PASS,'[redacted]').replace(USER,'[redacted]')
        raise RuntimeError(f'{method} {path.split("?")[0]} HTTP {e.code}: {b}') from None
def start_server(server):
    threading.Thread(target=server.serve_forever,daemon=True).start();return server
def java(action,source_id,port,journal):
    env=dict(os.environ,NODE01_TEST_KEY=KEY,NODE01_TEST_USER=USER,NODE01_TEST_PASS=PASS)
    tlsopts=['-Djavax.net.ssl.trustStore='+str(tls_lab_store),'-Djavax.net.ssl.trustStorePassword=fixture-only'] if action.startswith('catalog-capability-') else []
    result=subprocess.run(['java','-ea']+tlsopts+['-cp',CP,'dev.hck.homecinema.RealProwlarrFixture',action,str(source_id),str(port),str(journal)],
        env=env,capture_output=True,text=True,timeout=90)
    if result.returncode:
        print(result.stderr.replace(KEY,'[redacted]').replace(PASS,'[redacted]').replace(USER,'[redacted]'),flush=True)
        raise RuntimeError('ScopedProxyRoute transaction failed')
    print(result.stdout.strip(),flush=True)
def java_multi(source,other,journal,candidate=None):
    env=dict(os.environ,NODE01_TEST_KEY=KEY,NODE01_ROUTE_EVIDENCE=str(route_evidence))
    result=subprocess.run(['java','-ea','-cp',CP,'dev.hck.homecinema.MultiProwlarrFixture',
        str(source),str(other),str(journal)]+([str(candidate)] if candidate else []),env=env,capture_output=True,text=True,timeout=210)
    if result.returncode:
        print(result.stdout.strip(),flush=True)
        print(result.stderr.replace(KEY,'[redacted]'),flush=True)
        print('Marked route evidence (synthetic only):\n'+route_evidence.read_text(),flush=True)
        raise RuntimeError('Multi-source real Prowlarr transaction failed')
    print(result.stdout.strip(),flush=True)
def java_native(profile,source,other,port,journal,pidfile,managed=False,preadd=None):
    env=dict(os.environ,NODE01_TEST_KEY=KEY,NODE01_TEST_USER=USER,NODE01_TEST_PASS=PASS,
             NODE01_NATIVE_EXECUTABLE=str(NATIVE),NODE01_NATIVE_PID=str(pidfile))
    result=subprocess.run(['java','-ea','-cp',CP,'dev.hck.homecinema.NativeProwlarrFixture',
        str(profile),str(source),str(other),str(port),str(journal)]+(['preadd',str(preadd)] if preadd else ['managed'] if managed else []),env=env,capture_output=True,text=True,timeout=105)
    if result.returncode:
        print(result.stderr.replace(KEY,'[redacted]').replace(PASS,'[redacted]').replace(USER,'[redacted]'),flush=True)
        raise RuntimeError('Actual native/external pipeline failed')
    print(result.stdout.strip(),flush=True)
def search(id):
    return api('GET','search?'+urllib.parse.urlencode({'query':REQ,'type':'search','indexerIds':id}))
def result_ok(rows):
    return isinstance(rows,list) and any(x.get('title')==TITLE for x in rows)
def count(host,port,path='/search'):
    with LOCK:return sum(h==host and p==port and s==path for h,s,p in hits)
def wait_ready():
    for _ in range(120):
        try:
            status=api('GET','system/status',timeout=2)
            assert status['version']=='3.1.0.5799',status['version'];return
        except (OSError,RuntimeError,TimeoutError):time.sleep(.5)
    raise RuntimeError('Pinned Prowlarr not ready')
with tempfile.TemporaryDirectory(prefix='node01-prowlarr-') as temp:
    root=pathlib.Path(temp);chain_link=root/'synthetic-chain-magnet';route_evidence=root/'route-evidence.tsv';route_evidence.touch();data=root/'data';custom=data/'Definitions'/'Custom';custom.mkdir(parents=True)
    for id,name,host in [('node01fixture','NODE01 Fixture',SOURCE),('node01other','NODE01 Other',OTHER),
                         ('node01draftok','NODE01 Draft OK',OTHER),('node01draftfail','NODE01 Draft Fail',SOURCE)]:
        (custom/(id+'.yml')).write_text(DEFINITION.format(id=id,name=name,host=host))
    (custom/'node01alternate.yml').write_text(DEFINITION.format(id='node01alternate',name='NODE01 Alternate',host=SOURCE).replace('  - https://'+SOURCE+'/','  - https://'+SOURCE+'/\n  - https://'+OTHER+'/'))
    # Only the shape of the pinned v11 public catalog settings is reproduced.
    # All endpoint names, search responses and media here belong to this isolated fixture.
    for sid,extra in [('fixture_rutor','rutor'),('fixture_bfg','bigfangroup'),('fixture_nnm','noname-club')]:
        settings = {'rutor': ('0', [('0','created desc'),('1','created asc'),('2','seeders desc'),('3','seeders asc'),('6','size desc'),('7','size asc'),('8','title desc'),('9','title asc')]),
                    'bigfangroup': ('added',[('added','created'),('seed','seeders'),('size','size'),('name','title')]),
                    'noname-club': ('1',[('1','created'),('10','seeders'),('7','size'),('2','title')])}
        default,options=settings[extra]
        spec='settings:\n'
        for key_name in ['stripcyrillic','addrussiantotitle']:
            spec+='  - name: '+key_name+'\n    type: checkbox\n    label: Fixture flag\n    default: false\n'
        def select_field(name,default,options):
            return ('  - name: '+name+'\n    type: select\n    label: Fixture selection\n    default: "'+default+'"\n    options:\n'
                    + ''.join('      "'+k+'": "'+v+'"\n' for k,v in options))
        spec+=select_field('sort',default,options)
        if extra=='rutor':spec+='  - name: info_category_8000\n    type: info_category_8000\n'
        elif extra=='bigfangroup':spec+=select_field('type','desc',[('desc','desc'),('asc','asc')])
        else:spec+=select_field('type','2',[('2','desc'),('1','asc')])
        fixture=DEFINITION.format(id=sid,name=sid,host=SOURCE).replace('settings: []',spec.rstrip())
        if extra!='noname-club':fixture=fixture.replace('  - https://'+SOURCE+'/','  - https://'+SOURCE+'/\n  - https://'+OTHER+'/')
        (custom/(sid+'.yml')).write_text(fixture)
    # Private isolated namespace; bind only to loopback. Do not globally trust fixture CA.
    ca=root/'ca.pem';cakey=root/'ca.key';cert=root/'server.pem';key=root/'server.key';csr=root/'server.csr';ext=root/'server.ext'
    ext.write_text('subjectAltName=DNS:'+SOURCE+',DNS:'+OTHER+',DNS:'+VALID+',DNS:indexers.prowlarr.com\nextendedKeyUsage=serverAuth\n')
    def run(*args):subprocess.run(args,check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
    run('openssl','req','-x509','-newkey','rsa:2048','-nodes','-days','1','-keyout',str(cakey),'-out',str(ca),'-subj','/CN=NODE01 fixture CA','-addext','basicConstraints=critical,CA:TRUE')
    run('openssl','req','-newkey','rsa:2048','-nodes','-keyout',str(key),'-out',str(csr),'-subj','/CN='+SOURCE)
    run('openssl','x509','-req','-in',str(csr),'-CA',str(ca),'-CAkey',str(cakey),'-CAcreateserial','-days','1','-extfile',str(ext),'-out',str(cert))
    tls_lab_store=root/'fixture-ca.p12'
    run('keytool','-importcert','-noprompt','-storetype','PKCS12','-keystore',str(tls_lab_store),'-storepass','fixture-only','-alias','isolated-fixture','-file',str(ca))
    context=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);context.load_cert_chain(cert,key)
    services=[]
    for address,port in (('127.0.0.1',443),('127.0.0.1',4443),(SYNTHETIC_IP,443)):
        svc=http.server.ThreadingHTTPServer((address,port),HTTP)
        svc.socket=context.wrap_socket(svc.socket,server_side=True);services.append(start_server(svc))
    proxy=start_server(ThreadTCP(('127.0.0.1',0),Socks));services.append(proxy)
    external=ThreadTCP(('127.0.0.1',0),Socks);external.require_auth=False;services.append(start_server(external))
    (data/'config.xml').write_text('<Config><BindAddress>127.0.0.1</BindAddress><Port>9696</Port><ApiKey>'+KEY+'</ApiKey><AuthenticationMethod>External</AuthenticationMethod><AuthenticationRequired>DisabledForLocalAddresses</AuthenticationRequired><LaunchBrowser>False</LaunchBrowser><LogLevel>Info</LogLevel><UpdateMechanism>External</UpdateMechanism></Config>')
    env=dict(os.environ,SSL_CERT_FILE=str(ca),SSL_CERT_DIR=str(root/'empty-certdir'));(root/'empty-certdir').mkdir()
    for k in ('http_proxy','https_proxy','all_proxy','HTTP_PROXY','HTTPS_PROXY','ALL_PROXY'):env.pop(k,None)
    log=root/'prowlarr.log'
    with log.open('wb') as out:proc=subprocess.Popen([str(EXE),'-nobrowser','-data='+str(data)],env=env,stdout=out,stderr=subprocess.STDOUT)
    try:
        wait_ready()
        journal=root/'journal.json'
        java('check-no-sources',1,proxy.server_address[1],journal)
        assert count(SOURCE,443)==0 and count(SOURCE,4443)==0
        schema=api('GET','indexer/schema')
        profiles=api('GET','appprofile')
        assert profiles
        def candidate(name,host):
            row=json.loads(json.dumps(next(x for x in schema if x.get('name')==name)))
            row.pop('id',None)
            row['name']=name;row['enable']=True;row['tags']=[];row['appProfileId']=profiles[0]['id']
            for field in row['fields']:
                if field['name']=='baseUrl':
                    if host==SOURCE:field.pop('value',None) # Fresh default: nullable value omitted by pinned serializer.
                    else:field['value']='https://'+host+'/'
            return row
        def add(name,host):
            return api('POST','indexer',candidate(name,host))

        # Pinned API proof: runtime schema -> saved record; draft Test and actual
        # saved-ID Search are different requests, not interchangeable evidence.
        fixture_ids=[]
        try:
            def stable(sid):
                row=api('GET','indexer/'+str(sid));row.pop('status',None);return row
            clean_tags=api('GET','tag');clean_proxies=api('GET','indexerproxy')
            for label,hosts,sort_default in [('fixture_rutor',2,0),('fixture_bfg',2,0),('fixture_nnm',1,0)]:
                fresh=next(row for row in schema if row.get('definitionName')==label)
                saved=add(label,SOURCE); sid=saved['id'];fixture_ids.append(sid)
                before=stable(sid)
                def controls(row):
                    return {f['name']:(f['type'],f.get('value'),f.get('selectOptions'))
                            for f in row['fields'] if f['name'] in ('stripcyrillic','addrussiantotitle','sort','type','info_category_8000')}
                fc,sc=controls(fresh),controls(before)
                assert fc==sc and fc['stripcyrillic'][:2]==('checkbox',False) and fc['addrussiantotitle'][:2]==('checkbox',False), (label,list(fc),list(sc))
                assert fc['sort'][:2]==('select',sort_default) and any(o['value']==sort_default for o in fc['sort'][2])
                assert len(fresh['indexerUrls'])==hosts
                if hosts>1:
                    d=count(SOURCE,443);o=count(OTHER,443)
                    unsaved=candidate(label,OTHER);unsaved['name']='NODE01 read-only fixture '+label
                    api('POST','indexer/test',unsaved)
                    assert count(OTHER,443)>o and count(SOURCE,443)==d and stable(sid)==before
                    # An unknown extra query field must not be interpreted by NODE01 as a switch.
                    d=count(SOURCE,443);o=count(OTHER,443)
                    probe=api('GET','search?'+urllib.parse.urlencode({'query':REQ,'type':'search','indexerIds':sid,'baseUrl':'https://'+OTHER+'/'}))
                    assert result_ok(probe) and count(SOURCE,443)>d and count(OTHER,443)==o and stable(sid)==before
                    print('PINNED: '+label+' draft Test hit alternate; GET search with baseUrl still hit primary; saved record intact',flush=True)
                print('SCHEMA: '+label+' httpsHosts='+str(hosts)+' fields='+str({k:(v[0],type(v[1]).__name__) for k,v in sc.items()}),flush=True)
                # Same locked production catalog code exercised by the phone, not an emulated UI.
                calls_before=(count(SOURCE,443),count(OTHER,443))
                java('catalog-capability-'+str(hosts),sid,0,journal)
                assert (count(SOURCE,443),count(OTHER,443))==calls_before and stable(sid)==before
            other=add('NODE01 Other',OTHER);fixture_ids.append(other['id'])
            before_other=stable(other['id']);d=count(SOURCE,443);o=count(OTHER,443)
            blocked=True
            try:
                assert result_ok(search(other['id'])) and count(OTHER,443)>o and count(SOURCE,443)==d
            finally:blocked=False
            assert stable(other['id'])==before_other
            assert api('GET','tag')==clean_tags and api('GET','indexerproxy')==clean_proxies
            print('INDEPENDENT_SOURCE: real selected-ID search returned synthetic candidate; no writes to saved primary',flush=True)
        finally:
            for fixture_id in fixture_ids:api('DELETE','indexer/'+str(fixture_id))
        # A is eligible and returns a genuinely empty query. B is already
        # installed, never submitted during the original, and initially held by
        # a real production per-ID Retry-After ledger in the client JVM (injected
        # fixture 429, not a claim about a provider). Wait for actual expiry,
        # then explicitly invoke only B on the original query/route.
        held_id=None;primary_id=None
        try:
            primary_id=add('NODE01 Fixture',SOURCE)['id']
            held_id=add('NODE01 Other',OTHER)['id']
            selected_recovery=True
            a0=stable(primary_id);b0=stable(held_id)
            source_hits=count(SOURCE,443);other_hits=count(OTHER,443)
            # The seeder supplies the actual generated MP4's magnet; the shipped
            # selection/TV merge/receiver gets it only from this recovered source.
            subprocess.run(['/usr/bin/python3','test/real_torrserver_fixture.py',str(pathlib.Path(NATIVE).parent/'TorrServer'),CP],
                env=dict(env,NODE01_CHAIN_LINK=str(chain_link),NODE01_CHAIN_KEY=KEY,NODE01_TEST_KEY=KEY,
                         NODE01_CHAIN_SELECTED_ID=str(held_id)),check=True,timeout=140)
            assert count(SOURCE,443)-source_hits==1 and count(OTHER,443)-other_hits==1,(count(SOURCE,443)-source_hits,count(OTHER,443)-other_hits)
            assert stable(primary_id)==a0 and stable(held_id)==b0
            assert api('GET','tag')==clean_tags and api('GET','indexerproxy')==clean_proxies
            print('SCOPED_RECOVERY: HTTPS requests A=1 B=1; both full records/tags/proxies unchanged; selected magnet led to the same MP4 bytes and reference frame',flush=True)
        finally:
            selected_recovery=False
            chain_link.unlink(missing_ok=True)
            if held_id is not None:api('DELETE','indexer/'+str(held_id))
            if primary_id is not None:api('DELETE','indexer/'+str(primary_id))
        if os.environ.get('NODE01_SEARCH_SOAK_MODE')=='saved-source-contract':
            print('Saved-source-only contract complete (not full CI)',flush=True)
            sys.exit(0)

        # Answer the pre-add deadlock in the route audit using the pinned API,
        # not a forced save or database write. This experiment is isolated:
        # a temporary tag and proxy cannot affect a stored indexer.
        assert api('GET','indexer')==[]
        before_tags=api('GET','tag');before_proxies=api('GET','indexerproxy')
        # Production unsaved draft Test has no Android connect precondition.
        # Prove both ordinary success and failure, preserving indexers, tags,
        # proxies and route state. The actual external endpoint is synthetic.
        d=count(OTHER,443);p=count(OTHER,4443)
        java('draft-test-ok',0,0,journal)
        assert count(OTHER,443)>d and count(OTHER,4443)==p
        assert api('GET','indexer')==[] and api('GET','tag')==before_tags and api('GET','indexerproxy')==before_proxies
        blocked=True
        try:
            d=count(SOURCE,443);p=count(SOURCE,4443)
            java('draft-test-fail',0,0,journal)
            assert count(SOURCE,443)>d and count(SOURCE,4443)==p
            assert api('GET','indexer')==[] and api('GET','tag')==before_tags and api('GET','indexerproxy')==before_proxies
        finally:
            blocked=False
        print('Unsaved draft: real ordinary Test success/failure, no Save or route changes',flush=True)
        probe=candidate('NODE01 Fixture',SOURCE);blocked=True
        d=count(SOURCE,443);p=count(SOURCE,4443)
        try:
            api('POST','indexer/test',probe)
        except RuntimeError as exc:
            assert 'HTTP 400' in str(exc),str(exc)
        else:raise AssertionError('Unreachable fresh source unexpectedly passed ordinary Test')
        assert count(SOURCE,443)>d and count(SOURCE,4443)==p and api('GET','indexer')==[]
        tag=None;provider=None;created=None
        try:
            marker='node01-fixture-preadd-'+secrets.token_hex(8)
            tag=api('POST','tag',{'label':marker})
            assert tag['id']>0
            fields=[{'name':'host','value':'127.0.0.1'},
                {'name':'port','value':proxy.server_address[1]},
                {'name':'username','value':USER},{'name':'password','value':PASS}]
            provider=api('POST','indexerproxy',{'name':marker,'implementation':'Socks5',
                'configContract':'Socks5Settings','fields':fields,'tags':[tag['id']]})
            assert provider['id']>0 and api('GET','indexer')==[]
            probe['tags']=[tag['id']]
            d=count(SOURCE,443);p=count(SOURCE,4443)
            tested=True
            try:api('POST','indexer/test',probe)
            except RuntimeError as exc:
                assert 'HTTP 400' in str(exc),str(exc)
                tested=False
            direct_delta=count(SOURCE,443)-d;proxy_delta=count(SOURCE,4443)-p
            assert api('GET','indexer')==[]
            if tested and proxy_delta>0 and direct_delta==0:
                # A separate standard Save, and then real scoped search.
                # Both are allowed only in this synthetic namespace.
                d=count(SOURCE,443);p=count(SOURCE,4443)
                try:
                    created=api('POST','indexer',probe)
                except RuntimeError as exc:
                    assert 'HTTP 400' in str(exc),str(exc)
                    print('Pre-add evidence: tagged Test succeeded via proxy; standard Save refused. No forceSave.',flush=True)
                else:
                    assert created['id']>0 and created['tags']==[tag['id']]
                    assert count(SOURCE,443)==d
                    assert result_ok(search(created['id']))
                    assert count(SOURCE,4443)>p and count(SOURCE,443)==d
                    print('Pre-add evidence: tagged unsaved Test, standard Save and selected search via relay; no direct fallback',flush=True)
            elif not tested and direct_delta>0 and proxy_delta==0:
                print('Pre-add limitation: pinned indexer/test ignored temporary tag on unsaved definition; no Save attempted',flush=True)
            elif not tested and proxy_delta>0 and direct_delta==0:
                print('Pre-add limitation: pinned indexer/test used proxy but failed validation; no Save attempted',flush=True)
            else:
                # Ambiguous tests must never be interpreted as passing.
                print(f'Pre-add inconclusive: test={tested}, direct={direct_delta}, proxy={proxy_delta}; no Save attempted',flush=True)
        finally:
            # No pre-existing sources; require exact known ID/marker and remove
            # only fixture-owned objects, in dependency order.
            if created is not None:api('DELETE','indexer/'+str(created['id']))
            if provider is not None:api('DELETE','indexerproxy/'+str(provider['id']))
            if tag is not None:api('DELETE','tag/'+str(tag['id']))
            blocked=False
        assert api('GET','indexer')==[] and api('GET','tag')==before_tags and api('GET','indexerproxy')==before_proxies
        print('Pre-add fixture cleanup confirmed: no indexer, tag or proxy left',flush=True)
        # Production SourceSetup reads the real offered definition, picks the
        # alternate from indexerUrls, and uses ordinary Test/Save, no forceSave.
        # No external connection, no download, and no primary-host HTTP request.
        d=count(SOURCE,443);o=count(OTHER,443)
        java('alternate-add',0,0,journal)
        alternate_rows=api('GET','indexer')
        assert len(alternate_rows)==1 and alternate_rows[0]['definitionName']=='node01alternate'
        assert next(x for x in alternate_rows[0]['fields'] if x['name']=='baseUrl')['value']=='https://'+OTHER+'/'
        assert result_ok(search(alternate_rows[0]['id'])) and count(OTHER,443)>o and count(SOURCE,443)==d
        api('DELETE','indexer/'+str(alternate_rows[0]['id']))
        assert api('GET','indexer')==[] and api('GET','tag')==before_tags and api('GET','indexerproxy')==before_proxies
        print('Declared alternate: real Prowlarr Test/Save/search at catalog address, no primary request, clean fixture rollback',flush=True)
        saved=add('NODE01 Alternate',SOURCE)
        saved_id=saved['id']
        before_saved=api('GET','indexer/'+str(saved_id))
        before_saved.pop('status',None)
        d=count(SOURCE,443);o=count(OTHER,443)
        java('alternate-saved-check',saved_id,0,journal)
        after_saved=api('GET','indexer/'+str(saved_id))
        after_saved.pop('status',None)
        assert before_saved==after_saved
        assert len(api('GET','indexer'))==1 and count(OTHER,443)>o and count(SOURCE,443)==d
        assert api('GET','tag')==before_tags and api('GET','indexerproxy')==before_proxies
        # Despite both using the same alternate hostname, the unsaved
        # default Test must not inherit another source's tagged relay.
        scoped_other=add('NODE01 Other',OTHER)
        direct_before=count(OTHER,443);source_before=count(SOURCE,443)
        java_multi(saved_id,scoped_other['id'],journal,'alternate')
        after_scoped=api('GET','indexer/'+str(saved_id));after_scoped.pop('status',None)
        assert before_saved==after_scoped and count(OTHER,443)>direct_before and count(SOURCE,443)==source_before
        assert api('GET','tag')==before_tags and api('GET','indexerproxy')==before_proxies and not journal.read_text()
        api('DELETE','indexer/'+str(scoped_other['id']))
        api('DELETE','indexer/'+str(saved_id))
        print('Saved alternate: real unsaved Test against exact declared address, original source unchanged',flush=True)


        other=add('NODE01 Other',OTHER)
        # Exercise the production provisional journal and saved-ID transition,
        # not just the previous manual API feasibility check.
        pidfile=root/'native.pid';candidate_file=root/'candidate.json'
        candidate_file.write_text(json.dumps(candidate('NODE01 Fixture',SOURCE)))
        native_profile=98;native_pid_file=pidfile;blocked=True
        try:
            java_native(3,0,other['id'],0,journal,pidfile,preadd=candidate_file)
            with LOCK:observed=[(host,path,owned) for q,host,path,owned in native_hits if q==98]
            assert sum(host==SOURCE and path=='/search' and owned for host,path,owned in observed)>=2,observed
            assert (OTHER,'/search',False) in observed and not any(host in (SOURCE,VALID) and not owned for host,path,owned in observed),observed
            saved_rows=api('GET','indexer')
            saved=[x for x in saved_rows if x.get('name')=='NODE01 Fixture']
            assert len(saved)==1 and saved[0]['tags']==[] and len(saved_rows)==2
            assert not pidfile.exists() and not journal.read_text()
            # Fixture cleanup only. Production route.revert never deletes the source.
            api('DELETE','indexer/'+str(saved[0]['id']))
            remaining=api('GET','indexer')
            assert len(remaining)==1 and remaining[0]['id']==other['id'] and remaining[0]['tags']==other['tags']
            print('Durable pre-add: production transaction Test/Save and authorized search after renewal; rollback preserved saved source and unrelated source',flush=True)
        finally:native_pid_file=None;blocked=False
        # Exact pre-add while another managed source remains assigned;
        # use production API, relay and registry, not a second fake parser.
        before_tags=api('GET','tag');before_proxies=api('GET','indexerproxy')
        d,p=count(SOURCE,443),count(SOURCE,4443)
        java_multi(0,other['id'],journal,candidate_file)
        assert not journal.read_text()
        assert count(SOURCE,443)==d and count(SOURCE,4443)>p
        saved=[x for x in api('GET','indexer') if x.get('name')=='NODE01 Fixture']
        assert len(saved)==1 and saved[0]['tags']==[]
        assert api('GET','tag')==before_tags and api('GET','indexerproxy')==before_proxies
        api('DELETE','indexer/'+str(saved[0]['id'])) # fixture cleanup, never production
        selected=add('NODE01 Fixture',SOURCE)
        i=selected['id'];j=other['id']
        assert selected['implementation']=='Cardigann' and selected['privacy']=='public'
        assert 'https://'+SOURCE+'/' in selected['indexerUrls']
        saved_selected=next(row for row in api('GET','indexer') if row['id']==i)
        default_field=next(field for field in saved_selected['fields'] if field['name']=='baseUrl')
        assert default_field.get('value') is None, 'Synthetic fresh source must exercise Prowlarr null-default field'
        print('Pinned API fresh Cardigann default source: baseUrl null/omitted',flush=True)
        assert result_ok(search(i)) and result_ok(search(j))
        assert count(SOURCE,443)>0 and count(OTHER,443)>0
        # Same run, not a combination of green independent fixtures. Seeder emits
        # the magnet used by this source, then Java selects the real search result.
        subprocess.run(['/usr/bin/python3','test/real_torrserver_fixture.py',str(pathlib.Path(NATIVE).parent/'TorrServer'),CP],
                       env=dict(env,NODE01_CHAIN_LINK=str(chain_link),NODE01_CHAIN_KEY=KEY),check=True,timeout=140)
        soak_path=os.environ.get('NODE01_SEARCH_SOAK_DIR')
        if soak_path:
            # One long-lived JVM, genuine API and two local indexers. Unique
            # queries defeat cache reuse; each operation has at least one source hit.
            dest=pathlib.Path(soak_path).resolve()
            assert dest.is_dir()
            mode=os.environ.get('NODE01_SEARCH_SOAK_MODE','full')
            assert mode in ('smoke','full','both','paired')
            def run_soak(mode,output_dir):
                assert mode in ('smoke','full','paired')
                output_dir.mkdir(exist_ok=True)
                expected={'smoke':2,'paired':55,'full':100}[mode]
                required_seconds=3600 if mode=='full' else 0
                with LOCK:soak_hits.clear();extra_hits.clear();paired_hosts.clear()
                (output_dir/'search-ready').touch()
                if mode=='full':
                    (dest/'search-full-prepared.ok').touch()
                    deadline=time.monotonic()+300
                    while not (dest/'tv-full-prepared.ok').exists():
                        if (dest/'tv-full.failed').exists() or time.monotonic()>=deadline:
                            raise AssertionError('TV full preparation failed')
                        time.sleep(.2)
                before=count(SOURCE,443)+count(OTHER,443)
                command=['java','-ea','-cp',CP,'dev.hck.homecinema.SearchSoak',str(chain_link),mode,str(dest)]
                start=time.monotonic()
                with (output_dir/'search.log').open('w',encoding='utf-8') as output:
                    child=subprocess.Popen(command,env=dict(env,NODE01_CHAIN_KEY=KEY),stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,bufsize=1)
                    def capture():
                        with (output_dir/'search-events.jsonl').open('w',encoding='utf-8') as events:
                            for raw in child.stdout:
                                output.write(raw);output.flush()
                                match=re.fullmatch(r'(SEARCH|EXTRA)(_BEGIN)? (\d+) (\d+)(?: (\d+) (\d+) (PASS|FAIL)(?: .*)?)?\n?',raw)
                                if match:
                                    events.write(json.dumps({'mono':time.monotonic(),'phase':match[1],'kind':'begin' if match[2] else 'end','seq':int(match[3]),'jvmElapsedMs':int(match[4]),'result':match[7]})+'\n');events.flush()
                    reader=threading.Thread(target=capture);reader.start()
                    try:
                        while child.poll() is None:
                            with (output_dir/'search-service-proc.jsonl').open('a') as trace:
                                entry={'elapsed':time.monotonic()-start,'provider_hits':count(SOURCE,443)+count(OTHER,443)-before}
                                for name,pid in [('prowlarr',proc.pid),('jvm',child.pid)]:
                                    status=pathlib.Path(f'/proc/{pid}/status')
                                    try:
                                        entry[name]={'status':{k:v.strip() for line in status.read_text().splitlines() if ':' in line for k,v in [line.split(':',1)] if k in ('VmRSS','VmHWM','Threads','VmSize')},'fds':len(list(pathlib.Path(f'/proc/{pid}/fd').iterdir()))}
                                        for probe in ('stat','io','smaps_rollup'):
                                            try:entry[name][probe]=pathlib.Path(f'/proc/{pid}/{probe}').read_text()
                                            except OSError as err:entry[name][probe+'_unavailable']=type(err).__name__
                                    except OSError:entry[name]={'unavailable':True}
                                trace.write(json.dumps(entry)+'\n')
                            time.sleep(.5 if mode=='paired' else 2 if mode=='smoke' else 20)
                        assert child.returncode==0
                    finally:
                        if child.poll() is None:
                            child.terminate();child.wait(8)
                        reader.join(8)
                        assert not reader.is_alive()
                physical=count(SOURCE,443)+count(OTHER,443)-before
                lines=(output_dir/'search.log').read_text().splitlines()
                passed=[line for line in lines if re.fullmatch(r'SEARCH [0-9]+ [0-9]+ [0-9]+ [0-9]+ PASS',line)]
                info={'mode':mode,'operations':len(passed),'physical_search_requests':physical,'physicalBySequence':soak_hits,'supplementalPhysicalBySequence':extra_hits,'startMono':start,'endMono':time.monotonic(),'seconds':time.monotonic()-start}
                if mode=='paired':info['modelSourceHits']=paired_hosts
                (output_dir/'search-summary.json').write_text(json.dumps(info))
                assert len(passed)==expected and physical>=expected and set(soak_hits)==set(range(1,expected+1)) and info['seconds']>=required_seconds,info
                extras=[line for line in lines if re.fullmatch(r'EXTRA [0-9]+ [0-9]+ [0-9]+ [0-9]+ PASS',line)]
                assert set(extra_hits)==set(range(1,len(extras)+1))
                if mode in ('smoke','paired'):assert not extras
                if mode=='paired':
                    assert physical==expected*2 and all(paired_hosts.get(i)=={SOURCE:1,OTHER:1} for i in range(1,expected+1))
                print('Dedicated local search '+mode+':',info,flush=True)
            if mode=='paired':run_soak('paired',dest)
            if mode in ('smoke','both'):
                run_soak('smoke',dest/'smoke')
                (dest/'search-smoke.ok').touch()
            if mode=='both':
                # Independent emulator smoke must pass before any long phase.
                deadline=time.monotonic()+600
                while not (dest/'tv-smoke.ok').exists():
                    if (dest/'tv-smoke.failed').exists() or time.monotonic()>=deadline:
                        raise AssertionError('TV smoke failed or did not finish in time')
                    time.sleep(1)
            if mode in ('full','both'):
                run_soak('full',dest)
            # Remaining ordinary regressions run separately in mandatory CI.
            sys.exit(0)
        chain_link.unlink()
        print('Pinned real Prowlarr direct synthetic search: selected and independent indexes return one legal fixture item',flush=True)
        java('check-direct',i,proxy.server_address[1],journal)
        # A simulated Android TCP refusal is not evidence against the real
        # Prowlarr path. Require a fresh actual direct request at the synthetic
        # server, not merely a returned or cached row; no route mutation.
        direct_before, relay_before, other_before=count(SOURCE,443),count(SOURCE,4443),count(OTHER,443)
        comparison_tags, comparison_proxies=api('GET','tag'),api('GET','indexerproxy')
        java('check-direct-comparison',i,proxy.server_address[1],journal)
        assert count(SOURCE,443)>direct_before and count(SOURCE,4443)==relay_before and count(OTHER,443)==other_before
        assert not journal.read_text() and api('GET','tag')==comparison_tags and api('GET','indexerproxy')==comparison_proxies
        print('Real Prowlarr comparison: synthetic Android TCP failure, explicit direct query reached local fixture, no route mutation',flush=True)
        java('apply',i,proxy.server_address[1],journal)
        # Confirm Prowlarr's actual SOCKS connection validation uses domain form and standard path.
        assert (VALID,443) in proxy_hits,proxy_hits
        assert count(VALID,4443,'/v1/ping')>0,hits
        d=count(SOURCE,443);p=count(SOURCE,4443);o=count(OTHER,443)
        assert result_ok(search(i))
        assert count(SOURCE,4443)>p and count(SOURCE,443)==d
        assert (SOURCE,443) in proxy_hits and not any(x[0]=='NON_DOMAIN' for x in proxy_hits),proxy_hits
        assert result_ok(search(j)) and count(OTHER,443)>o and (OTHER,443) not in proxy_hits
        java('check-embedded',i,proxy.server_address[1],journal)
        print('REAL provider validation and selected search used authenticated SOCKS DOMAIN form, no unrelated index route',flush=True)
        java('revert',i,proxy.server_address[1],journal)
        assert not journal.read_text()
        d=count(SOURCE,443);assert result_ok(search(i)) and count(SOURCE,443)>d
        # Prove two concurrent independent assignments through real Prowlarr.
        # The production relay gates authenticate separately; the synthetic
        # endpoint records direct vs relay traffic on distinct ports.
        snapshot_tags=api('GET','tag');snapshot_proxies=api('GET','indexerproxy')
        d1=count(SOURCE,443);p1=count(SOURCE,4443);d2=count(OTHER,443);p2=count(OTHER,4443)
        java_multi(i,j,journal)
        assert not journal.read_text()
        java_multi(j,i,journal) # Reverse both assignment and rollback order.
        assert not journal.read_text()
        assert count(SOURCE,443)>d1 and count(SOURCE,4443)>p1 and count(OTHER,443)>d2 and count(OTHER,4443)>p2
        assert api('GET','tag')==snapshot_tags and api('GET','indexerproxy')==snapshot_proxies
        pidfile=root/'native.pid'
        # Each real engine profile must deliver one authorized synthetic result.
        # Reject any unowned direct fallback while that native profile is active.
        for profile in range(5):
            native_profile=profile;native_pid_file=pidfile
            try:
                java_native(profile,i,j,0,journal,pidfile)
                with LOCK: observed=[(host,path,owned) for q,host,path,owned in native_hits if q==profile]
                assert (VALID,'/v1/ping',True) in observed,observed
                assert (SOURCE,'/search',True) in observed,observed
                assert (OTHER,'/search',False) in observed,observed
                assert not any(host in (SOURCE,VALID) and not owned for host,path,owned in observed),observed
                assert not any(host==OTHER and owned for host,path,owned in observed),observed
                assert not pidfile.exists() and not journal.read_text()
                print(f'Real Prowlarr profile {profile}: native-owned TLS validation and search socket proved, unrelated direct, rollback clean',flush=True)
            finally:native_pid_file=None
            d=count(SOURCE,443);assert result_ok(search(i)) and count(SOURCE,443)>d
        # Verify the same saved Prowlarr profile survives a controlled renewal.
        native_profile=99;native_pid_file=pidfile
        try:
            java_native(3,i,j,0,journal,pidfile,managed=True)
            with LOCK:observed=[(host,path,owned) for q,host,path,owned in native_hits if q==99]
            assert sum(host==SOURCE and path=='/search' and owned for host,path,owned in observed)>=2,observed
            assert (OTHER,'/search',False) in observed and not any(host in (SOURCE,VALID) and not owned for host,path,owned in observed),observed
            assert not pidfile.exists() and not journal.read_text()
            print('Managed native relay renewal: actual native sockets, no direct fallback, cleanup verified',flush=True)
        finally:native_pid_file=None
        # Real Prowlarr Test/Search through production scoped DNS dial; the
        # resolver answer is synthetic and the fixture has no default route.
        for profile in (6,7):
            native_profile=profile;native_pid_file=pidfile
            try:
                java_native(profile,i,j,0,journal,pidfile)
                with LOCK:observed=[(host,path,owned) for q,host,path,owned in native_hits if q==profile]
                assert (VALID,'/v1/ping',True) in observed,observed
                assert (SOURCE,'/search',True) in observed,observed
                assert (OTHER,'/search',False) in observed,observed
                assert not any(host in (SOURCE,VALID) and not owned for host,path,owned in observed),observed
                assert not any(host==OTHER and owned for host,path,owned in observed),observed
                assert not pidfile.exists() and not journal.read_text()
                print(f'Real Prowlarr scoped DNS {profile}: synthetic DNS, actual numeric relay sockets, unrelated direct, rollback clean',flush=True)
            finally:native_pid_file=None
            d=count(SOURCE,443);assert result_ok(search(i)) and count(SOURCE,443)>d
        # A real local trusted SOCKS relay with no authentication, matching the
        # external UI path. Observe distinct port, independent source and rollback.
        d=count(SOURCE,443);p=count(SOURCE,4443);o=count(OTHER,443);v=count(VALID,4443,'/v1/ping')
        java_native(-1,i,j,external.server_address[1],journal,pidfile)
        assert count(SOURCE,443)==d and count(SOURCE,4443)>p and count(OTHER,443)>o and count(VALID,4443,'/v1/ping')>v
        assert not journal.read_text()
        print('Real Prowlarr external trusted SOCKS5: validation/search via relay, independent direct, rollback clean',flush=True)
        d=count(SOURCE,443);assert result_ok(search(i)) and count(SOURCE,443)>d
        blocked=True
        # A local simulated upstream failure, not a real provider or content request.
        rows=search(i);assert not result_ok(rows)
        status=api('GET','indexerstatus')
        affected=[x for x in status if x.get('indexerId')==i]
        print('Real direct failure status: indexer backoff row='+str(bool(affected)),flush=True)
        assert affected and any(x.get('disabledTill') for x in affected),affected
        # Log DB writes are asynchronous in pinned Prowlarr (500 ms
        # batches). Wait only for this synthetic warning's local record; no
        # additional indexer request or recovery is performed.
        deadline=time.monotonic()+8
        while True:
            records=api('GET','log?page=1&pageSize=32&sortKey=time&sortDirection=descending&level=warn').get('records',[])
            if any('Unable to connect to NODE01 Fixture at [' in x.get('message','') and
                   x.get('exceptionType')=='NzbDrone.Common.Http.HttpException' and '[503:ServiceUnavailable]' in x.get('exception','')
                   for x in records):break
            assert time.monotonic()<deadline,'Missing asynchronous fixture HTTP 503 warning'
            time.sleep(.2)
        d=count(SOURCE,443);p=count(SOURCE,4443)
        java('check-backoff',i,proxy.server_address[1],journal)
        assert count(SOURCE,443)==d and count(SOURCE,4443)==p
        java('apply',i,proxy.server_address[1],journal)
        try:
            before=count(SOURCE,4443)
            try:
                rows=search(i)
                raise AssertionError('Prowlarr unexpectedly searched blocked indexer')
            except RuntimeError as expected:
                assert 'HTTP 400' in str(expected) and 'all selected indexers being unavailable' in str(expected),str(expected)
            assert count(SOURCE,4443)==before
            print('Real existing backoff blocked search even with assigned route; HTTP 400, no proxy source hit',flush=True)
            java('check-embedded-backoff',i,proxy.server_address[1],journal)
            assert count(SOURCE,4443)==before
            # Only a known synthetic 503 (not 429), with reachable fixture via
            # profile. Exercise supported manual Test endpoint; no DB writes,
            # forced Test, Save, automatic retries or cooldown removal.
            saved=next(row for row in api('GET','indexer') if row['id']==i)
            api('POST','indexer/test',saved)
            assert count(SOURCE,4443)>before
            assert not any(x.get('indexerId')==i for x in api('GET','indexerstatus'))
            print('Supported Prowlarr Test with same saved definition succeeded via selected SOCKS and cleared synthetic 503 backoff',flush=True)
            assert result_ok(search(i))
            java('check-embedded',i,proxy.server_address[1],journal)
        finally:java('revert',i,proxy.server_address[1],journal)
        assert not any(x[1]=='/never-download' for x in hits)
        print('Real Prowlarr authenticated scoped A/B and verified rollback PASS (no real tracker/media or internet)',flush=True)
    except Exception:
        print(log.read_text(errors='replace')[-14000:].replace(KEY,'[redacted]').replace(PASS,'[redacted]').replace(USER,'[redacted]'),flush=True)
        raise
    finally:
        proc.terminate()
        try:proc.wait(5)
        except subprocess.TimeoutExpired:proc.kill();proc.wait(5)
        for srv in services:srv.shutdown();srv.server_close()
