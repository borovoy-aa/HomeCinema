"""Download pinned build dependencies; use only the documented Maven Central mirror as fallback."""
import hashlib
import subprocess
import sys
from pathlib import Path

MAVEN = "https://repo.maven.apache.org/maven2/"
MAVEN_MIRROR = "https://maven-central.storage-download.googleapis.com/maven2/"

def checksum(path):
    h = hashlib.sha256()
    with Path(path).open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()

def download_pinned(url, digest, path):
    target = Path(path)
    if target.exists():
        if checksum(target) != digest:
            raise ValueError("Checksum mismatch " + str(target))
        return
    temp = Path(str(target) + ".part")
    maven = url.startswith(MAVEN)
    candidates = [url, MAVEN_MIRROR + url[len(MAVEN):]] if maven else [url]
    try:
        for i, candidate in enumerate(candidates):
            args = ["curl", "-fLsS", "--retry", "1", "--retry-max-time", "12",
                    "--connect-timeout", "10", "--max-time", "60"] if maven else ["curl", "-fLsS", "--retry", "3"]
            temp.unlink(missing_ok=True)
            result = subprocess.run(args + [candidate, "-o", str(temp)], check=False)
            if result.returncode:
                if i+1 == len(candidates):
                    raise subprocess.CalledProcessError(result.returncode, args)
                print("Maven Central download unavailable; trying documented mirror", flush=True)
                continue
            # Never silently accept a different artifact, or fall back on a digest mismatch.
            if checksum(temp) != digest:
                raise ValueError("Checksum mismatch " + str(target))
            temp.replace(target)
            return
    finally:
        temp.unlink(missing_ok=True)

if __name__ == "__main__":
    if len(sys.argv)!=4:
        raise SystemExit("Usage: fetch_pinned.py URL SHA256 PATH")
    download_pinned(sys.argv[1], sys.argv[2], sys.argv[3])
