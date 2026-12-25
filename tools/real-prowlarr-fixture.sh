#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
d="$PWD/build/real-prowlarr"
mkdir -p "$d/classes" "$d/stubs/dev/hck/homecinema" "$d/bin"
python3 tools/fetch_pinned.py https://github.com/Prowlarr/Prowlarr/releases/download/v3.1.0.5799/Prowlarr.master.3.1.0.5799.linux-core-x64.tar.gz e9c66fd3d2c5e94ca51e2495eb9e99ee16004dc396cac4e74905d1408fe31767 "$d/prowlarr.tar.gz"
tar -xf "$d/prowlarr.tar.gz" -C "$d/bin"
exe="$(find "$d/bin" -type f -name Prowlarr -print -quit)"
test -x "$exe"
python3 tools/fetch_pinned.py https://repo.maven.apache.org/maven2/org/json/json/20250517/json-20250517.jar 3ea61b2a06e31edf1c91134fe9106b0ebb16628be169f3db75bc7a2b06b45796 "$d/json.jar"
# Test-only adapters for the process and shared lock. Real production route
# source, ReadBudget and HTTP/API implementation compiled unchanged.
printf '%s\n' 'package dev.hck.homecinema; final class SourceSetup {static final Object MUTATION=new Object();}' >"$d/stubs/dev/hck/homecinema/SourceSetup.java"
printf '%s\n' 'package dev.hck.homecinema; final class EmbeddedByeDpi {static final int MAX_PROFILE=4; static boolean validProfile(Object v){return v instanceof Number&&((Number)v).doubleValue()>=0&&((Number)v).doubleValue()<=4&&((Number)v).doubleValue()==((Number)v).intValue();}}' >"$d/stubs/dev/hck/homecinema/EmbeddedByeDpi.java"
read_budget="$(find . -path '*/dev/hck/diag/ReadBudget.java' -print -quit)"
test -n "$read_budget"
javac -cp "$d/json.jar" -d "$d/classes" "$read_budget" "$d"/stubs/dev/hck/homecinema/*.java android/app/src/main/java/dev/hck/homecinema/ScopedProxyRoute.java test/RealProwlarrFixture.java
# No default route, no physical NIC, localhost-only fixture hosts.
printf '%s\n' '127.0.0.1 localhost authorized.example.org independent.example.org prowlarr.servarr.com indexers.prowlarr.com' '::1 localhost' >"$d/hosts"
sudo unshare --net --mount --propagation private bash -euc '
  ip link set lo up
  mount --bind "$1" /etc/hosts
  exec python3 test/real_prowlarr_fixture.py "$2" "$3"
' -- "$d/hosts" "$exe" "$d/classes:$d/json.jar"
