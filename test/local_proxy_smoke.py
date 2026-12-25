"""Run exact production curl argument builders via a loopback-only SOCKS5/TLS fixture.

Only the last fixed control URL is replaced inside this test. A reserved .invalid
host proves the SOCKS request carries the domain, and the mock maps only that
host/port to its own TLS server. Never connects to an external destination.
"""
import http.server
import os
import pathlib
import select
import socket
import socketserver
import ssl
import subprocess
import sys
import tempfile
import threading

cp = sys.argv[1]
java = os.environ.get("JAVA", "java")
fixture_host = "node01-fixture.invalid"
observations = []

def invoke(*args):
    return subprocess.check_output([java, "-ea", "-cp", cp, "dev.hck.homecinema.LocalProxyProbeTest", *map(str, args)], text=True)

def exact(sock, size):
    result = b""
    while len(result) < size:
        data = sock.recv(size - len(result))
        if not data:
            raise EOFError()
        result += data
    return result

class HttpsFixture(http.server.BaseHTTPRequestHandler):
    def do_HEAD(self):
        self.send_response(204)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def log_message(self, *_):
        pass

class SocksFixture(socketserver.BaseRequestHandler):
    def handle(self):
        conn = self.request
        conn.settimeout(3)
        ver, methods = exact(conn, 2)
        assert ver == 5 and 0 in exact(conn, methods)
        if self.server.reject:
            conn.sendall(b"\x05\xff")
            return
        conn.sendall(b"\x05\x00")
        ver, cmd, reserved, atyp = exact(conn, 4)
        assert (ver, cmd, reserved, atyp) == (5, 1, 0, 3)
        host = exact(conn, exact(conn, 1)[0]).decode("ascii")
        port = int.from_bytes(exact(conn, 2), "big")
        observations.append((host, port))
        if (host, port) != (fixture_host, self.server.target_port):
            conn.sendall(b"\x05\x02\x00\x01\x00\x00\x00\x00\x00\x00")
            return
        # The proxy cannot reach any destination except the owned loopback TLS fixture.
        with socket.create_connection(("127.0.0.1", self.server.target_port), timeout=2) as upstream:
            upstream.settimeout(3)
            conn.sendall(b"\x05\x00\x00\x01\x7f\x00\x00\x01\x00\x00")
            while True:
                ready, _, _ = select.select([conn, upstream], [], [], 3)
                if not ready:
                    return
                for sock in ready:
                    data = sock.recv(16384)
                    if not data:
                        return
                    (upstream if sock is conn else conn).sendall(data)

class Server(socketserver.ThreadingTCPServer):
    daemon_threads = True

def start(server):
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server

with tempfile.TemporaryDirectory(prefix="node01-socks-fixture-") as path:
    directory = pathlib.Path(path)
    cert, key = directory / "cert.pem", directory / "key.pem"
    subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-days", "1", "-nodes",
                    "-subj", "/CN="+fixture_host, "-addext",
                    "subjectAltName=DNS:"+fixture_host, "-addext", "basicConstraints=critical,CA:TRUE",
                    "-out", str(cert), "-keyout", str(key)], check=True, capture_output=True)
    tls = http.server.ThreadingHTTPServer(("127.0.0.1", 0), HttpsFixture)
    tls.daemon_threads = True
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.load_cert_chain(cert, key)
    tls.socket = ctx.wrap_socket(tls.socket, server_side=True)
    start(tls)
    proxy = Server(("127.0.0.1", 0), SocksFixture)
    proxy.reject, proxy.target_port = False, tls.server_port
    start(proxy)
    reject = Server(("127.0.0.1", 0), SocksFixture)
    reject.reject, reject.target_port = True, tls.server_port
    start(reject)
    # Bind a local port without listening to guarantee a local connection refusal.
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as closed:
        closed.bind(("127.0.0.1", 0))
        url = f"https://{fixture_host}:{tls.server_port}/"
        cases = [(9, proxy.server_address[1], True, 0, 1, 204),
                 (10, proxy.server_address[1], True, 0, 1, 204),
                 (10, proxy.server_address[1], False, 60, 6, 0),
                 (10, reject.server_address[1], True, 97, 11, 0),
                 (10, closed.getsockname()[1], True, 7, 4, 0)]
        try:
            for stage, port, trust, exit_code, result, detail in cases:
                cmd = invoke("command", stage, port).splitlines()
                assert cmd[-1].startswith("https://dl-cdn.alpinelinux.org/")
                cmd[-1] = url
                opts = ["--cacert", str(cert)] if trust else []
                if stage == 9:
                    opts += ["--resolve", f"{fixture_host}:{tls.server_port}:127.0.0.1"]
                # Fixture only: trust the ephemeral cert with normal validation.
                cmd[-1:-1] = opts
                process = subprocess.run(cmd, capture_output=True, text=True,
                                         env={"PATH":os.environ["PATH"], "LANG":"C.UTF-8"}, timeout=7)
                assert process.returncode == exit_code, (stage, process.returncode, process.stdout)
                invoke("check", stage, process.returncode, process.stdout, result, detail)
            assert observations == [(fixture_host, tls.server_port), (fixture_host, tls.server_port)], observations
        finally:
            for server in (proxy, reject, tls):
                server.shutdown()
                server.server_close()
print("Loopback-only production curl/SOCKS5 smoke: direct TLS, remote domain request, TLS rejection, SOCKS handshake rejection, closed local port")
