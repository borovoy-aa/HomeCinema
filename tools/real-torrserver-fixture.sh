#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
d="$PWD/build/real-torrserver"
mkdir -p "$d/classes"
python3 tools/fetch_pinned.py https://github.com/YouROK/TorrServer/releases/download/MatriX.152/TorrServer-linux-amd64 0bb8209079ce8a4babe0ff07f3b92cea01bfe93c8741ecdc1b62d6e250e457bb "$d/TorrServer"
chmod +x "$d/TorrServer"
python3 tools/fetch_pinned.py https://repo.maven.apache.org/maven2/org/json/json/20250517/json-20250517.jar 3ea61b2a06e31edf1c91134fe9106b0ebb16628be169f3db75bc7a2b06b45796 "$d/json.jar"
a=android/app/src/main/java/dev/hck/homecinema
javac -cp "$d/json.jar" -d "$d/classes" "$a"/{PhoneCandidateFormat,TorrentCandidates,TorrentLocalApi,MediaRange,PlaybackContent,PlaybackCommandStore,QualityAdvisor}.java shared/src/main/java/dev/hck/diag/{ReadBudget,PlaybackTiming}.java test/RealTorrServerFixture.java
# No default routes, physical interfaces, external DNS or public trackers.
printf '%s\n' '127.0.0.1 localhost' '11.255.255.254 fixture.invalid' '::1 localhost' >"$d/hosts"
sudo unshare --net --mount --propagation private bash -euc '
  ip link set lo up
  ip address add 11.255.255.254/32 dev lo
  ip address add 11.255.255.253/32 dev lo
  test -z "$(ip route show default)"
  test -z "$(ip -6 route show default)"
  test "$(ip -brief link | wc -l)" -eq 1
  mount --bind "$1" /etc/hosts
  exec /usr/bin/python3 test/real_torrserver_fixture.py "$2" "$3"
' -- "$d/hosts" "$d/TorrServer" "$d/classes:$d/json.jar"
