#!/usr/bin/env python3
"""Non-distributing proof: validate the pinned official release without executing or extracting it."""
import hashlib
import io
import struct
import subprocess
import tarfile

VERSION = "v1.0.9"
COMMIT = "7ed891086e276c9b749825d4d4b4d4e23180a593"
ARCHIVE = "00144e38f19ad1a82e5671310fcf854f0a27a7af3a17e2038b027336eb8caac6"
BINARY = "d64a6df602f3b155435df9bf12d5270de8c42b2733d4fed639829aa916baa654"
LICENSE = "d089978dd77d53cb6aa5dff51cfdbff617e52dd44af1ac44a6df02c6644f17d5"
URL = f"https://github.com/bol-van/zapret2/releases/download/{VERSION}/zapret2-{VERSION}.tar.gz"

def sha(value):
    return hashlib.sha256(value).hexdigest()

def verify(raw):
    if len(raw) != 9554240 or sha(raw) != ARCHIVE:
        raise ValueError("unexpected upstream release archive")
    with tarfile.open(fileobj=io.BytesIO(raw), mode="r:gz") as f:
        def member(name, size, digest):
            entry = f.getmember(f"zapret2-{VERSION}/{name}")
            if not entry.isfile() or entry.size != size:
                raise ValueError("unexpected member")
            payload = f.extractfile(entry).read()
            if sha(payload) != digest:
                raise ValueError("unexpected member digest")
            return payload
        binary = member("binaries/android-arm64/nfqws2", 602744, BINARY)
        license_text = member("docs/LICENSE.txt", 1069, LICENSE)
    if binary[:6] != b"\x7fELF\x02\x01" or struct.unpack_from("<HH", binary, 16) != (3, 183):
        raise ValueError("not ARM64 position-independent ELF")
    base = struct.unpack_from("<Q", binary, 32)[0]
    size, count = struct.unpack_from("<HH", binary, 54)
    interpreters = []
    for i in range(count):
        hdr = base + i * size
        if struct.unpack_from("<I", binary, hdr)[0] == 3:
            offset = struct.unpack_from("<Q", binary, hdr+8)[0]
            length = struct.unpack_from("<Q", binary, hdr+32)[0]
            interpreters.append(binary[offset:offset+length])
    if interpreters != [b"/system/bin/linker64\x00"] or not license_text.startswith(b"MIT License"):
        raise ValueError("not expected Android executable or license")
    print("Official Zapret2 ARM64 artifact verified: SHA256, ELF, Android loader and MIT license; not executed or packaged")

if __name__ == "__main__":
    # Maximum output size and walltime; do not store or run any binary.
    result = subprocess.run(["curl","-fLsS","--max-time","60","--max-filesize","16777216",URL],
                            check=True,stdout=subprocess.PIPE,timeout=65)
    verify(result.stdout)
