#!/usr/bin/env bash
# Reproducible compatibility experiment, not a production module installer.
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
for arch in arm64 x64; do
    rid="linux-musl-$arch"
    DOTNET_CLI_TELEMETRY_OPTOUT=1 dotnet publish Core/Core.csproj \
        -c Release -r "$rid" --self-contained false \
        -p:PlaywrightPlatform="linux-$arch" -p:LAMPAC_VERSION=1.93.2 \
        '-warnaserror:NU1903;NU1904' -o "$root/$rid"
    file "$root/$rid/Core"
    readelf -l "$root/$rid/Core" | grep 'ld-musl'
done
# Core launch in Alpine x64. No providers/media access, no LAN port, no
# network during startup. This does not prove PRoot ARM on Android.
cd "$root/linux-musl-x64"
cat > base.conf <<'JSON'
{
  "listen": {"ip":"127.0.0.1","port":19118,"version":true},
  "BaseModule":{"LoadModules":[],"SkipModules":["Music","Online","SISI"]},
  "chromium":{"enable":false},"firefox":{"enable":false},
  "openstat":{"enable":false},"lowMemoryMode":true,"DynamicModule":false
}
JSON
cp base.conf init.conf
# Runtime packages come from Alpine's signed repositories.
docker build -t hc-lampac-alpine-probe - <<'DOCKER'
FROM alpine:3.25
RUN apk --no-cache --repository https://dl-cdn.alpinelinux.org/alpine/v3.25/community add aspnetcore10-runtime icu-libs icu-data-full ca-certificates fontconfig glib libjpeg-turbo libpng libwebp
ENV DOTNET_gcServer=0
DOCKER
cid="$(docker run -d --network none --mount "type=bind,source=$(pwd),target=/lampac" -w /lampac hc-lampac-alpine-probe dotnet Core.dll)"
trap 'docker logs "$cid" 2>&1 | tail -100; docker rm -f "$cid" >/dev/null 2>&1 || true' EXIT
for _ in {1..90}; do
    if body="$(docker exec "$cid" wget -qO- http://127.0.0.1:19118/version?type=name 2>/dev/null)" &&
       [[ "$body" == "LOTR: The Two Towers" ]]; then
        echo "Real Core responds inside Alpine musl x64, modules disabled"
        exit 0
    fi
    sleep 2
done
exit 1
