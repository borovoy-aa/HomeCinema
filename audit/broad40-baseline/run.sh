#!/usr/bin/env bash
set -euo pipefail
src="$PWD/audit/broad40-baseline"
out="$PWD/build/broad40-baseline-evidence"
mkdir -p "$out/classes"
d=build/java-test
j=build/intermediates/javac/release/compileReleaseJavaWithJavac/classes
sdk="${ANDROID_JAR:-$ANDROID_HOME/platforms/android-35/android.jar}"
cp="$d:android/app/$j:tv/$j:$d/json.jar:$d/nano.jar:android/binaries/bcprov-jdk15to18-1.81.jar:$sdk"
test -f "$d/dev/hck/homecinema/Audit525.class"
javac -encoding UTF-8 -cp "$cp" -d "$out/classes" "$src"/*.java
dir="$(mktemp -d ./broad_XXXXXX)"
trap 'rm -f "$dir/broad_test.dart"; rmdir "$dir"' EXIT
cp "$src/broad_test.dart" "$dir/broad_test.dart"
for i in 1 2 3; do
  for s in NetworkMatrix:network TvProjection:tv MediaMatrix:media RepeatHub:repeat; do
    java -ea -cp "$out/classes:$cp" "dev.hck.homecinema.${s%:*}" >"$out/${s#*:}$i"
    cat "$out/${s#*:}$i"
  done
  node "$src/tv_more.js" | tee "$out/js$i"
  rc=0
  flutter --no-version-check test --no-pub -r expanded "$dir/broad_test.dart" >"$out/ui$i" 2>&1 || rc=$?
  echo "$rc" >"$out/ui$i.rc"
  cat "$out/ui$i"
  test "$(grep -c '^OBS ' "$out/ui$i")" = 34
  HC_LAMPA_SOURCE=1 python3 "$src/lampa_edge.py" | tee "$out/lampa_edge$i"
done
cp "$out/lampa_edge1" "$out/lampa_edge"
for i in 2 3; do cmp "$out/lampa_edge1" "$out/lampa_edge$i"; done
rc=0
python3 "$src/gate.py" "$out" >"$out/gate" || rc=$?
cat "$out/gate"
# Expected gate red is evidence, not a passing production build. Check exact known failure count and comparable trials.
test "$rc" = 1
grep -Fx 'Failed checks incl. repeats: 59' "$out/gate"
test "$(grep -c '^PASS 3 comparable runs ' "$out/gate")" = 6
printf '%s\n' 'All original observations reproduced (expected baseline failures).'
