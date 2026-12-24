"""Local deterministic tests of retry and digest enforcement; no network."""
import hashlib
import io
import sys
import tempfile
from contextlib import redirect_stdout
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]/"tools"))
from fetch_pinned import MAVEN, MAVEN_MIRROR, download_pinned

payload=b"pinned fixture"
digest=hashlib.sha256(payload).hexdigest()
with tempfile.TemporaryDirectory() as tmp:
    target=Path(tmp)/"fixture.jar"
    url=MAVEN+"org/example/fixture.jar"
    calls=[]
    def mirror(args,check):
        calls.append(args[-3])
        Path(args[-1]).write_bytes(b"partial" if len(calls)==1 else payload)
        return SimpleNamespace(returncode=22 if len(calls)==1 else 0)
    with patch("fetch_pinned.subprocess.run", side_effect=mirror), redirect_stdout(io.StringIO()):
        download_pinned(url,digest,target)
    assert calls==[url,MAVEN_MIRROR+"org/example/fixture.jar"]
    assert target.read_bytes()==payload
    assert not Path(str(target)+".part").exists()
    target.unlink()
    calls.clear()
    def wrong_hash(args,check):
        calls.append(args[-3])
        Path(args[-1]).write_bytes(b"wrong")
        return SimpleNamespace(returncode=0)
    with patch("fetch_pinned.subprocess.run",side_effect=wrong_hash):
        try:
            download_pinned(url,digest,target)
            raise AssertionError("Digest mismatch accepted")
        except ValueError:
            pass
    assert calls==[url] and not target.exists() and not Path(str(target)+".part").exists()
    target.write_bytes(payload)
    with patch("fetch_pinned.subprocess.run") as run:
        download_pinned(url,digest,target)
        run.assert_not_called()
print("Pinned download: official mirror fallback, exact digest, no fallback on mismatch, cache verified")
