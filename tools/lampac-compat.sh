#!/usr/bin/env bash
# Reproducible trimmed online runtime and isolated compatibility test.
# The upstream Core is AGPL-3.0; source revision and patch are printed below.
set -euo pipefail
cd "$(dirname "$0")/.."
root="$(pwd)/build/lampac-compat"
revision=98ea4bd3fab8f308feddd2769b732078d5978498
mkdir -p "$root"
if [[ ! -d "$root/upstream/.git" ]]; then
    git clone --no-checkout --filter=blob:none https://github.com/lampac-nextgen/lampac.git "$root/upstream"
fi
cd "$root/upstream"
git fetch --depth=1 origin "$revision"
git checkout --detach "$revision"
git restore Directory.Packages.props
test "$(git rev-parse HEAD)" = "$revision"
# GHSA-r5w3-c3gf-w53h: 18.1.2 is the first fixed release.
# Patch only this dependency in the compatibility source; never suppress audit.
python3 - <<'PY'
from pathlib import Path
p=Path('Directory.Packages.props')
s=p.read_text()
old='<PackageVersion Include="YamlDotNet" Version="18.1.0" />'
assert s.count(old)==1
p.write_text(s.replace(old,'<PackageVersion Include="YamlDotNet" Version="18.1.2" />'))
PY
git diff -- Directory.Packages.props > "$root/dependency.patch"
echo "Core source: $revision; patch: YamlDotNet 18.1.0 -> 18.1.2"
arches=(arm64 x64)
if [[ "${1:-}" == --package-only ]]; then arches=(arm64); fi
for arch in "${arches[@]}"; do
    rid="linux-musl-$arch"
    DOTNET_CLI_TELEMETRY_OPTOUT=1 dotnet publish Core/Core.csproj \
        -c Release -r "$rid" --self-contained false \
        -p:PlaywrightPlatform="linux-$arch" -p:LAMPAC_VERSION=1.93.2 \
        '-warnaserror:NU1903;NU1904' -o "$root/$rid"
    file "$root/$rid/Core"
    readelf -l "$root/$rid/Core" | grep 'ld-musl'
    python3 "$root/../../tools/package-online.py" "$root/$rid" "$root/trim-$rid" "$root/upstream/LICENSE" "$revision" "$root/dependency.patch"
    if [[ "$arch" == arm64 ]]; then
        assets="$root/../../android/binaries/assets/runtime"
        mkdir -p "$assets"
        python3 - "$root/trim-$rid" "$assets" <<'PYZIP'
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import sys, hashlib
source, assets=map(Path,sys.argv[1:])
archive=assets/'lampac-core.zip'
with ZipFile(archive,'w',ZIP_DEFLATED,compresslevel=5) as z:
    for p in sorted(source.rglob('*')):
        if p.is_file(): z.write(p,p.relative_to(source))
(assets/'lampac-core.sha256').write_text(hashlib.sha256(archive.read_bytes()).hexdigest()+'\n')
print(f'Online ARM package: {archive.stat().st_size/1048576:.1f} MB')
PYZIP
    fi
done
if [[ "${1:-}" == --package-only ]]; then exit 0; fi
# Test precisely the installed subset, without external network or media.
cd "$root/trim-linux-musl-x64"
# Runtime packages come from Alpine's signed repositories.
docker build -t hc-lampac-alpine-probe - <<'DOCKER'
FROM alpine:3.25
RUN apk --no-cache --repository https://dl-cdn.alpinelinux.org/alpine/v3.25/community add aspnetcore10-runtime icu-libs icu-data-full ca-certificates fontconfig glib libjpeg-turbo libpng libwebp
ENV DOTNET_gcServer=0 DOTNET_GCConserveMemory=7 DOTNET_GCHeapHardLimit=0x18000000
DOCKER
# Generate the same private local credential shape as ManagedRuntime, not
# a shared key or provider account. Do not include it in packaged assets.
python3 - <<'PYAUTH'
from pathlib import Path
import secrets
p=Path('passwd')
p.unlink(missing_ok=True)
p.touch(mode=0o600)
p.write_text(secrets.token_hex(32))
PYAUTH
cid="$(docker run -d --network none --mount "type=bind,source=$(pwd),target=/lampac" -w /lampac hc-lampac-alpine-probe dotnet Core.dll)"
trap 'docker logs "$cid" 2>&1 | tail -100; docker rm -f "$cid" >/dev/null 2>&1 || true; rm -f passwd' EXIT
for _ in {1..90}; do
    if body="$(docker exec "$cid" wget -qO- http://127.0.0.1:19118/version?type=name 2>/dev/null)" &&
       [[ "$body" == "LOTR: The Two Towers" ]]; then
        docker exec "$cid" wget -qO /tmp/online.js http://127.0.0.1:19118/online.js
        docker exec "$cid" test -s /tmp/online.js
        # The protected route must fail for an unregistered anonymous TV ID
        # and respond to an authenticated local request. No film/IDs/network.
        docker exec "$cid" wget -qO- 'http://127.0.0.1:19118/externalids?serial=0&uid=node01-selftest' |
          python3 -c 'import json,sys; j=json.load(sys.stdin); assert j["accsdb"] and "init.conf" in j["msg"]'
        docker exec "$cid" sh -c 'wget -qO- --header="lcrqpasswd: $(cat passwd)" "http://127.0.0.1:19118/externalids?serial=0&uid=node01-selftest"' |
          python3 -c 'import json,sys; j=json.load(sys.stdin); assert not j.get("accsdb") and str(j["kinopoisk_id"]) == "0"'
        docker stats --no-stream --format "{{.MemUsage}} / CPU {{.CPUPerc}}" "$cid"
        echo "Real trimmed Core, online.js and protected local session respond inside Alpine musl x64"
        exit 0
    fi
    sleep 2
done
exit 1
