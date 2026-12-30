"""CI-only actual Prowlarr DNS evidence, in a loopback-only namespace.
No external hosts, no actual media, no user IPs, no credentials logged.
"""
import http.server
import ipaddress
import json
import os
import pathlib
import secrets
import socket
import socketserver
import ssl
import struct
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

OK = 'node01-dns-ok.test'
MISSING = 'node01-dns-missing.test'
IP = '11.255.255.254'  # assigned only to lo inside isolated namespace
TITLE = 'NODE01 synthetic DNS evidence'
KEY = secrets.token_hex(16)
DNS_HITS = []
HTTP_HITS = []
LOCK = threading.Lock()


def dns_response(data):
    """Minimal deterministic DNS responder for this isolated resolver only."""
    if len(data) < 17:
        return None
    ident, flags, questions, _, _, _ = struct.unpack('!6H', data[:12])
    if flags & 0x8000 or questions != 1:
        return None
    i = 12
    labels = []
    while i < len(data):
        n = data[i]
        i += 1
        if n == 0:
            break
        if n > 63 or i + n > len(data):
            return None
        try:
            labels.append(data[i:i+n].decode('ascii').lower())
        except UnicodeDecodeError:
            return None
        i += n
    if i + 4 > len(data):
        return None
    host = '.'.join(labels)
    qtype, qclass = struct.unpack('!HH', data[i:i+4])
    question = data[12:i+4]
    answer = b''
    # AAAA NODATA for positive name, NXDOMAIN for negative and other names.
    positive = host == OK and qclass == 1
    if positive and qtype == 1:
        answer = b'\xc0\x0c' + struct.pack('!HHIH', 1, 1, 0, 4) + socket.inet_aton(IP)
    code = 0 if positive else 3
    if host in (OK, MISSING):
        with LOCK:
            DNS_HITS.append((host, qtype, code, bool(answer)))
    return struct.pack('!6H', ident, 0x8480 | (flags & 0x0100) | code,
                       1, int(bool(answer)), 0, 0) + question + answer


class DnsHandler(socketserver.BaseRequestHandler):
    def handle(self):
        data, sock = self.request
        response = dns_response(data)
        if response:
            sock.sendto(response, self.client_address)


class HTTP(http.server.BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'
    def do_GET(self):
        host = self.headers.get('Host', '').split(':')[0]
        path = urllib.parse.urlsplit(self.path).path
        if host == OK and path == '/search':
            with LOCK:
                HTTP_HITS.append(host)
            status, kind = 200, 'text/html'
            body = ('<table><tr class="fixture"><td><a class="title" href="/details">'
                    + TITLE + '</a><a class="download" href="/never-download">fake</a></td></tr></table>').encode()
        elif host == 'indexers.prowlarr.com' and path == '/master/12':
            status, kind, body = 200, 'application/json', b'[]'
        else:
            status, kind, body = 404, 'text/plain', b'no external request'
        self.send_response(status)
        self.send_header('Content-Type', kind)
        self.send_header('Content-Length', str(len(body)))
        self.send_header('Connection', 'close')
        self.end_headers()
        self.wfile.write(body)
        self.close_connection = True
    def log_message(self, *_):
        pass


DEFINITION = '''id: {id}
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
'''


def api(method, path, data=None, timeout=50):
    req = urllib.request.Request('http://127.0.0.1:9696/api/v1/' + path,
        data=None if data is None else json.dumps(data).encode(), method=method,
        headers={'X-Api-Key': KEY, 'Content-Type': 'application/json'})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as response:
            body = response.read(8 * 1024 * 1024)
            return response.status, json.loads(body) if body else None
    except urllib.error.HTTPError as error:
        return error.code, None


def ready():
    for _ in range(120):
        try:
            status, data = api('GET', 'system/status', timeout=2)
            if status == 200 and data.get('version') == '3.1.0.5799':
                return
        except (OSError, ValueError):
            pass
        time.sleep(.5)
    raise AssertionError('Pinned Prowlarr not ready')


def validate_evidence(events, pid, positive_host, missing_host, positive_dns, negative_dns, hits):
    assert events and events[0]['kind'] == 'hook', 'StartupHook missing'
    assert all(x['pid'] == pid for x in events), 'Unexpected process in event trace'
    starts = [x for x in events if x['kind'] == 'dns-start']
    assert all(x.get('host') in (positive_host, missing_host) for x in starts)
    def correlated(host, failed):
        for start in starts:
            if start['host'] != host or start['activity'] == '00000000-0000-0000-0000-000000000000':
                continue
            pos = events.index(start)
            related = [e['kind'] for e in events[pos+1:] if e.get('activity') == start['activity']]
            if 'dns-stop' in related and ('dns-failed' in related) == failed:
                return True
        return False
    assert positive_dns, 'Positive A DNS answer not observed'
    assert negative_dns, 'NXDOMAIN not observed'
    # ActivitySource in pinned .NET 10 returns the actual DNS answer array.
    # EventSource may lack an activity ID with certain async execution paths;
    # it is supplementary, not a substitute for this in-process return value.
    answers = [e for e in events if e['kind'] == 'dns-answer']
    assert any(e['host'] == positive_host and e['count'] >= 1 and e['expected'] == e['count']
               and e['failed'] is False and e['error'] is None for e in answers), 'Actual CLR positive DNS answer not proven'
    assert any(e['host'] == missing_host and e['count'] == 0 and e['expected'] == 0
               and e['failed'] is True and e['error'] == 'host_not_found' for e in answers), 'Actual CLR NXDOMAIN failure not proven'
    # IPv4 mapped IPv6 is possible in the socket stack; normalize both.
    def expected_address(address):
        try:
            parsed = ipaddress.ip_address(address)
            return str(getattr(parsed, 'ipv4_mapped', None) or parsed) == IP
        except ValueError:
            return False
    assert any(e['kind'] == 'connection' and e['host'] == positive_host and expected_address(e.get('address', '')) for e in events), 'No matching .NET HTTP connection destination'
    assert not any(e['kind'] == 'connection' and e['host'] == missing_host for e in events), 'Negative source unexpectedly connected'
    assert hits > 0, 'No synthetic positive server requests'
    return correlated(positive_host, False), correlated(missing_host, True)


def start(server):
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server


def main():
    exe, hook = map(lambda x: pathlib.Path(x).resolve(), sys.argv[1:3])
    assert socket.if_nameindex() == [(1, 'lo')]
    with tempfile.TemporaryDirectory(prefix='node01-dotnet-dns-') as name:
        root = pathlib.Path(name)
        data = root / 'data'
        custom = data / 'Definitions' / 'Custom'
        custom.mkdir(parents=True)
        for ident, label, host in [('node01dnsok', 'NODE01 DNS Positive', OK), ('node01dnsmissing', 'NODE01 DNS Negative', MISSING)]:
            (custom / (ident + '.yml')).write_text(DEFINITION.format(id=ident, name=label, host=host))
        ca, cakey, cert, key, csr, ext = (root / x for x in ('ca.pem','ca.key','cert.pem','server.key','server.csr','server.ext'))
        ext.write_text('subjectAltName=DNS:' + OK + ',DNS:indexers.prowlarr.com\nextendedKeyUsage=serverAuth\n')
        def run(*args):
            subprocess.run(args, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        run('openssl','req','-x509','-newkey','rsa:2048','-nodes','-days','1','-keyout',str(cakey),'-out',str(ca),'-subj','/CN=NODE01 DNS fixture CA','-addext','basicConstraints=critical,CA:TRUE')
        run('openssl','req','-newkey','rsa:2048','-nodes','-keyout',str(key),'-out',str(csr),'-subj','/CN='+OK)
        run('openssl','x509','-req','-in',str(csr),'-CA',str(ca),'-CAkey',str(cakey),'-CAcreateserial','-days','1','-extfile',str(ext),'-out',str(cert))
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(cert, key)
        services = [start(socketserver.UDPServer(('127.0.0.1', 53), DnsHandler))]
        for address in ('127.0.0.1', IP):
            server = http.server.ThreadingHTTPServer((address, 443), HTTP)
            server.socket = context.wrap_socket(server.socket, server_side=True)
            services.append(start(server))
        (data / 'config.xml').write_text('<Config><BindAddress>127.0.0.1</BindAddress><Port>9696</Port><ApiKey>'+KEY+'</ApiKey><AuthenticationMethod>External</AuthenticationMethod><AuthenticationRequired>DisabledForLocalAddresses</AuthenticationRequired><LaunchBrowser>False</LaunchBrowser><LogLevel>Info</LogLevel><UpdateMechanism>External</UpdateMechanism></Config>')
        trace = root / 'evidence.jsonl'
        empty = root / 'empty-certdir'
        empty.mkdir()
        env = dict(os.environ, SSL_CERT_FILE=str(ca), SSL_CERT_DIR=str(empty), DOTNET_STARTUP_HOOKS=str(hook), NODE01_DNS_EVIDENCE=str(trace))
        for k in ('http_proxy','https_proxy','all_proxy','HTTP_PROXY','HTTPS_PROXY','ALL_PROXY'):
            env.pop(k, None)
        with (root / 'prowlarr.log').open('wb') as out:
            proc = subprocess.Popen([str(exe), '-nobrowser', '-data='+str(data)], env=env, stdout=out, stderr=subprocess.STDOUT)
        try:
            ready()
            code, schema = api('GET', 'indexer/schema')
            assert code == 200
            code, profiles = api('GET', 'appprofile')
            assert code == 200 and profiles
            def candidate(label):
                row = next(x for x in schema if x.get('name') == label)
                row.pop('id', None)
                row.update(name=label, enable=True, tags=[], appProfileId=profiles[0]['id'])
                for field in row['fields']:
                    if field['name'] == 'baseUrl':
                        field.pop('value', None)
                return row
            code, saved = api('POST', 'indexer', candidate('NODE01 DNS Positive'))
            assert code in (200, 201) and saved['id'] > 0, 'Positive source save failed'
            code, rows = api('GET', 'search?' + urllib.parse.urlencode({'query': 'NODE01 synthetic', 'type':'search','indexerIds':saved['id']}))
            assert code == 200 and any(x.get('title') == TITLE for x in rows), 'Positive source search failed'
            code, _ = api('POST', 'indexer/test', candidate('NODE01 DNS Negative'))
            assert code == 400, f'Negative source not rejected: HTTP {code}'
            code, stored = api('GET','indexer')
            assert code == 200 and len(stored) == 1 and stored[0]['id'] == saved['id']
            events = [json.loads(line) for line in trace.read_text().splitlines()]
            with LOCK:
                positive_dns = (OK, 1, 0, True) in DNS_HITS
                negative_dns = any(h == MISSING and c == 3 for h, _, c, _ in DNS_HITS)
                hits = len(HTTP_HITS)
            correlated_events = validate_evidence(events, proc.pid, OK, MISSING, positive_dns, negative_dns, hits)
            print("CLR returned fixture address; CLR negative host_not_found; EventSource correlated success/failure:", *correlated_events, flush=True)
            print('Actual pinned Prowlarr/.NET DNS evidence: positive A and negative NXDOMAIN, actual CLR DNS return values and error, observed connection destination, real search, no negative candidate persisted', flush=True)
            print('Evidence scope: isolated synthetic Linux namespace only; no Android/ISP claims.', flush=True)
        finally:
            proc.terminate()
            try:
                proc.wait(timeout=10)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()
            for server in services:
                server.shutdown()
                server.server_close()


if __name__ == '__main__':
    main()
