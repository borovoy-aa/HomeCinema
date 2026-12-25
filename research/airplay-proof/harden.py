#!/usr/bin/env python3
"""Apply review-only patch to an exact public receiver checkout. No media/network/device access."""
import hashlib
import json
import pathlib
import shutil
import subprocess
import sys

UPSTREAM = "374f2545fbb0927c566921e76a03c68827dc93a1"
LINKS = {
    "UxPlay": "5f5f9357e4bf5d1c972fc2546ee247a231c6bc31",
    "alac": "c38887c5c5e64a4b31108733bd79ca9b2496d987",
    "libplist": "f41b1ea67045e0c09339974d83e389972d84f166",
    "openssl-cmake": "4edd36a8dab5f85a8f92650b5bdf6e0cab13aab8",
}
HERE = pathlib.Path(__file__).resolve().parent
ROOT = pathlib.Path(sys.argv[1]).resolve()
def head(path):
    return subprocess.check_output(["git", "-C", str(path), "rev-parse", "HEAD"], text=True).strip()
def blob(data):
    return hashlib.sha1(b"blob " + str(len(data)).encode("ascii") + b"\0" + data).hexdigest()
if head(ROOT) != UPSTREAM:
    raise SystemExit("Wrong upstream revision")
for name, sha in LINKS.items():
    if head(ROOT / "app/src/main/cpp/third_party" / name) != sha:
        raise SystemExit(f"Wrong dependency: {name}")
files = json.loads((HERE / "patch.json").read_text())
result = {}
for name, item in files.items():
    candidate = ROOT / name
    path = candidate.resolve()
    if not path.is_relative_to(ROOT) or candidate.is_symlink():
        raise SystemExit("Unsafe source path")
    data = path.read_bytes()
    if blob(data) != item["blob"]:
        raise SystemExit(f"Source blob mismatch: {name}")
    text = data.decode("utf8")
    for old, new in item["changes"]:
        if text.count(old) != 1:
            raise SystemExit(f"Patch anchor mismatch: {name}")
        text = text.replace(old, new, 1)
    result[path] = text.encode("utf8")

# Verify all preconditions before modifying any source file.
for path, data in result.items():
    path.write_bytes(data)
for cls in ("ReceiverPolicy.java", "TrustedKeyStore.java", "ControlProtocol.java", "CompanionControl.java", "MediaLimits.java"):
    dest = ROOT / "app/src/main/java/io/github/seancheung/airplayer/service" / cls
    dest.parent.mkdir(parents=True, exist_ok=True)
    if dest.exists():
        raise SystemExit(f"{cls} already exists")
    shutil.copyfile(HERE / cls, dest)
kotlin = ROOT / "app/src/main/kotlin/io/github/seancheung/airplayer/service/ReceiverLan.kt"
if kotlin.exists():
    raise SystemExit("ReceiverLan already exists")
shutil.copyfile(HERE / "ReceiverLan.kt", kotlin)
pin_header = ROOT / "app/src/main/cpp/third_party/UxPlay/lib/node01_pin_gate.h"
if pin_header.exists():
    raise SystemExit("native PIN gate already exists")
shutil.copyfile(HERE / "node01_pin_gate.h", pin_header)
for language, name in (("values","node01.xml"),("values-ru","node01-ru.xml")):
    dest = ROOT / "app/src/main/res" / language / "node01.xml"
    dest.parent.mkdir(parents=True, exist_ok=True)
    if dest.exists(): raise SystemExit("resource already exists")
    shutil.copyfile(HERE / name, dest)
notices=ROOT/"app/src/main/assets/node01-notices"
notices.mkdir(parents=True,exist_ok=False)
licenses={
    "AirPlayer-GPL-3.0.txt":ROOT/"LICENSE",
    "UxPlay-GPL-3.0.txt":ROOT/"app/src/main/cpp/third_party/UxPlay/LICENSE",
    "llhttp-MIT.txt":ROOT/"app/src/main/cpp/third_party/UxPlay/lib/llhttp/LICENSE-MIT",
    "libplist-LGPL-2.1.txt":ROOT/"app/src/main/cpp/third_party/libplist/COPYING.LESSER",
    "libplist-GPL-2.0.txt":ROOT/"app/src/main/cpp/third_party/libplist/COPYING",
    "ALAC-Apache-2.0.txt":ROOT/"app/src/main/cpp/third_party/alac/LICENSE",
    "openssl-cmake-MIT.txt":ROOT/"app/src/main/cpp/third_party/openssl-cmake/LICENSE",
    "OpenSSL-Apache-2.0.txt":HERE/"OPENSSL-LICENSE.txt",
    "SOURCE-MANIFEST.json":HERE/"SOURCE-MANIFEST.json",
    "COMPANION-NOTICE.md":HERE/"COMPANION-NOTICE.md",
}
for name,source in licenses.items():
    if not source.is_file() or source.stat().st_size==0: raise SystemExit("Missing notice: "+name)
    shutil.copyfile(source,notices/name)

# Source wiring checks, not a substitute for protocol/device tests.
service = (ROOT / "app/src/main/kotlin/io/github/seancheung/airplayer/service/AirPlayService.kt").read_text()
native = (ROOT / "app/src/main/cpp/native_bridge.cpp").read_text()
raop = (ROOT / "app/src/main/cpp/third_party/UxPlay/lib/raop_handlers.h").read_text()
assert "val requirePin = true" in service and "receiverLease.media(SystemClock.elapsedRealtime())" in service
assert "newWakeLock(" not in service and "setFullScreenIntent(" not in service and "notification_pin_text" not in service
assert "pin = 1234" not in native and "pin_4 = 1234" not in raop
assert "node01_pair_verified(conn->session)" in raop and "node01_pin_key_matches(conn->session,pk)" in raop
assert "hlsVideoPlayer.play(location" not in service
callbacks = (ROOT / "app/src/main/cpp/android_raop_callbacks.c").read_text()
assert "onTrustedKeyRegistered" in callbacks and "onTrustedKeyCheck" in callbacks
assert "registered_keys" not in callbacks and "trustedKeys.remember(publicKey)" in service
assert "trustedKeys.trusted(publicKey)" in service
netutils = (ROOT / "app/src/main/cpp/third_party/UxPlay/lib/netutils.c").read_text()
assert "INADDR_ANY" not in netutils and "in6addr_any" not in netutils
assert "android_setsocknetwork" in netutils and "node01_lan_snapshot()" in netutils
assert service.index("NativeBridge.nativeConfigureLan(") < service.index("NativeBridge.nativeStart(")
assert "registerDefaultNetworkCallback" in service and "unregisterNetworkCallback" in service
for lib in ("raop_rtp.c","raop_rtp_mirror.c","raop_ntp.c"):
    assert "node01_lan_same_peer" in (ROOT / "app/src/main/cpp/third_party/UxPlay/lib" / lib).read_text()
assert "node01_lan_control_peer" in (ROOT / "app/src/main/cpp/third_party/UxPlay/lib/httpd.c").read_text()
assert "node01_pin_gate_issue" in raop and "node01_pin_gate_live" in raop
assert "trust_committed" in raop and "node01_pin_gate_claim" in raop
assert "controlPhase=ControlProtocol.LISTENING" in service and "confirmedMedia()" in service
assert "ContextCompat.startForegroundService(this" not in service
print(f"Patched and verified {len(result)} exact upstream blobs; companion candidate not deployable without signing/physical gates")
