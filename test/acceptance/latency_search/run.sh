#!/usr/bin/env bash
# Synthetic data only. Download pinned build inputs before a loopback-only namespace.
set -euo pipefail
ROOT=$(pwd -P)
C=$(git rev-parse HEAD)
A=6f7a59b3ab1a161266c6886a45f1c08f8800a3a6
B=bf8ff98972111dbf9a067d75a2721cecb2d533e1
test "$C" = "${GITHUB_SHA:?}"
case "$C" in "$A"|"$B") echo 'Final revision missing'; exit 1;; esac
OUT="$ROOT/build/latency-search"; mkdir -p "$OUT"
python3 -B test/acceptance/latency_search/test_summary.py
for h in "$A" "$B"; do git fetch --no-tags --depth=1 origin "$h"; done
declare -A ids=([A]="$A" [B]="$B" [C]="$C")
# Copy only the two test harness files into each detached checkout; no product code.
for label in A B C; do
  path="$RUNNER_TEMP/search-target-$label"
  git worktree add --detach "$path" "${ids[$label]}"
  (cd "$path"
   test "$(git rev-parse HEAD)" = "${ids[$label]}"
   printf '%s %s\n' "$label" "$(git rev-parse HEAD)" >> "$OUT/versions.txt"
   for file in test/acceptance/SearchSoak.java test/real_prowlarr_fixture.py; do
      printf '%s %s %s\n' "$label" "$(git hash-object "$file")" "$file" >> "$OUT/harness-original.txt"
      cp "$ROOT/$file" "$file"
      cmp "$ROOT/$file" "$file"
   done
   git diff --exit-code -- android tv lib shared native bench tools
  )
done
sha256sum test/acceptance/SearchSoak.java test/real_prowlarr_fixture.py test/acceptance/latency_search/{run.sh,summary.py} > "$OUT/harness.sha256"
for entry in 1A 2B 3C 4C 5B 6A; do
  label=${entry:1}; path="$RUNNER_TEMP/search-target-$label"; dest="$OUT/$entry"; mkdir -p "$dest"
  (
   cd "$path"; test "$(git rev-parse HEAD)" = "${ids[$label]}"
   # Fresh Prowlarr DB and seeder each time; same pinned binaries and implementation
   # for that revision. Performance timing is in the JVM, not build time.
   bash tools/real-prowlarr-fixture.sh "$dest" paired 2>&1 | tee "$dest/fixture.log"
   grep -F 'identical bytes -> first decoded reference frame PASS' "$dest/fixture.log"
   if [[ ! -f "$OUT/DNS-$label.txt" ]]; then
     bash tools/prowlarr-dotnet-dns-fixture.sh 2>&1 | tee "$OUT/DNS-$label.txt"
     grep -F 'Actual pinned Prowlarr/.NET DNS evidence: positive A and negative NXDOMAIN' "$OUT/DNS-$label.txt"
     # Prepare pinned bundle outside namespace; fixture media is generated locally.
     python3 tools/prepare.py --lampa-only
     sudo unshare --net bash -euc '
       ip link set lo up
       test -z "$(ip route show default)"
       test -z "$(ip -6 route show default)"
       export HC_LAMPA_SOURCE=1
       exec "$1" test/hls_transport_smoke.py
     ' -- "$NODE01_PLAYWRIGHT_PYTHON" 2>&1 | tee "$OUT/HLS-$label.txt"
     grep -F 'HLS transport smoke passed without external network.' "$OUT/HLS-$label.txt"
   fi
  )
done
python3 -B test/acceptance/latency_search/summary.py "$OUT"
