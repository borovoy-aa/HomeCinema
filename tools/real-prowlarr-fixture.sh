#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
d="$PWD/build/real-prowlarr"
mkdir -p "$d/classes" "$d/stubs/dev/hck/homecinema" "$d/stubs/android/content/pm" "$d/stubs/android/os" "$d/bin"
python3 tools/fetch_pinned.py https://github.com/Prowlarr/Prowlarr/releases/download/v3.1.0.5799/Prowlarr.master.3.1.0.5799.linux-core-x64.tar.gz e9c66fd3d2c5e94ca51e2495eb9e99ee16004dc396cac4e74905d1408fe31767 "$d/prowlarr.tar.gz"
tar -xf "$d/prowlarr.tar.gz" -C "$d/bin"
exe="$(find "$d/bin" -type f -name Prowlarr -print -quit)"
test -x "$exe"
# Compile the exact pinned production-form native engine for this Linux host.
# Separate from APK/NDK output, no NODE01_TEST and no external runtime traffic.
python3 tools/prepare-byedpi.py
src=build/byedpi-source
files=(packets.c main.c conev.c proxy.c desync.c mpool.c extend.c node01_gate.c)
args=(); for f in "${files[@]}"; do args+=("$src/$f"); done
native="$d/native-byedpi-host-proof"
cc -D_DEFAULT_SOURCE -I"$src" -std=c99 -O2 -Wall -Wextra -Wno-unused -Wno-unused-parameter -pedantic "${args[@]}" -o "$native"
test -x "$native"
python3 tools/fetch_pinned.py https://repo.maven.apache.org/maven2/org/json/json/20250517/json-20250517.jar 3ea61b2a06e31edf1c91134fe9106b0ebb16628be169f3db75bc7a2b06b45796 "$d/json.jar"
# Test-only Android platform adapters; compile real route, SourceSetup and HTTP/API implementation.
rm -f "$d/stubs/dev/hck/homecinema/SourceSetup.java"
# Only Android platform access is stubbed; the scoped DNS connector is real.
rm -f "$d/stubs/dev/hck/homecinema/EmbeddedByeDpi.java"
printf '%s\n' 'package android.content.pm; public class ApplicationInfo {public String nativeLibraryDir="/nonexistent";}' >"$d/stubs/android/content/pm/ApplicationInfo.java"
printf '%s\n' 'package android.content; public class Context {public Context getApplicationContext(){return this;} public android.content.pm.ApplicationInfo getApplicationInfo(){return new android.content.pm.ApplicationInfo();}}' >"$d/stubs/android/content/Context.java"
printf '%s\n' 'package android.os; public class SystemClock {public static long elapsedRealtime(){return System.nanoTime()/1000000;}}' >"$d/stubs/android/os/SystemClock.java"
printf '%s\n' 'package dev.hck.homecinema; final class NetworkDoctor {static int stamp(android.content.Context context){return 1;}}' >"$d/stubs/dev/hck/homecinema/NetworkDoctor.java"
printf '%s\n' 'package dev.hck.homecinema; final class LocalProxyProbe {static final String CONTROL_HOST="dl-cdn.alpinelinux.org";}' >"$d/stubs/dev/hck/homecinema/LocalProxyProbe.java"
read_budget="$(find . -path '*/dev/hck/diag/ReadBudget.java' -print -quit)"
test -n "$read_budget"
javac -cp "$d/json.jar" -d "$d/classes" "$read_budget" $(find "$d/stubs" -name '*.java') android/app/src/main/java/dev/hck/homecinema/{EmbeddedByeDpi,DohProbe,SourceRouteChoice,SourceConnectionCheck,SourceSetup,SavedSourceAlternate,ProwlarrFailureEvidence}.java android/app/src/main/java/dev/hck/homecinema/ScopedProxyRoute.java android/app/src/main/java/dev/hck/homecinema/{SearchResults,PhoneCandidateFormat}.java android/app/src/main/java/dev/hck/homecinema/ScopedRelay.java android/app/src/main/java/dev/hck/homecinema/ScopedChildPool.java android/app/src/main/java/dev/hck/homecinema/ScopedEnginePool.java android/app/src/main/java/dev/hck/homecinema/ScopedRouteSlots.java android/app/src/main/java/dev/hck/homecinema/ScopedMultiRoute.java test/RealProwlarrFixture.java test/NativeProwlarrFixture.java test/MultiProwlarrFixture.java
# Compile the production search -> phone selection -> local stream path.
printf '%s\n' 'package dev.hck.homecinema; final class PhoneTrace { static void log(String e,long a,long b,long c){} }' >"$d/PhoneTrace.java"
a=android/app/src/main/java/dev/hck/homecinema
javac -cp "$d/classes:$d/json.jar" -d "$d/classes" "$d/PhoneTrace.java" "$a"/{ParserSearch,TorrentMagnet,NativeTorrent,TorrentCandidates,TorrentLocalApi,MediaRange,PlaybackContent,PlaybackCommandStore,QualityAdvisor}.java shared/src/main/java/dev/hck/diag/PlaybackTiming.java test/{RealTorrServerFixture,RealSearchSelection,RealSelectedRecovery}.java
if [[ -n "${1:-}" ]]; then
    javac -cp "$d/classes:$d/json.jar" -d "$d/classes" test/acceptance/SearchSoak.java
fi
python3 tools/fetch_pinned.py https://github.com/YouROK/TorrServer/releases/download/MatriX.152/TorrServer-linux-amd64 0bb8209079ce8a4babe0ff07f3b92cea01bfe93c8741ecdc1b62d6e250e457bb "$d/TorrServer"
chmod +x "$d/TorrServer"
# No default route, no physical NIC, localhost-only fixture hosts.
printf '%s\n' '127.0.0.1 localhost indexers.prowlarr.com' '11.255.255.254 fixture.invalid authorized.example.org independent.example.org prowlarr.servarr.com' '::1 localhost' >"$d/hosts"
sudo unshare --net --mount --propagation private bash -euc '
  ip link set lo up
  ip address add 11.255.255.254/32 dev lo
  ip address add 11.255.255.253/32 dev lo
  test -z "$(ip route show default)"
  test -z "$(ip -6 route show default)"
  mount --bind "$1" /etc/hosts
  export NODE01_SEARCH_SOAK_DIR="$5"
  export NODE01_SEARCH_SOAK_MODE="$6"
  exec python3 test/real_prowlarr_fixture.py "$2" "$3" "$4"
' -- "$d/hosts" "$exe" "$d/classes:$d/json.jar" "$native" "${1:-}" "${2:-full}"
