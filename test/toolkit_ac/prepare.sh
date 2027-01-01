#!/usr/bin/env bash
set -euo pipefail
test -c /dev/kvm; sudo chmod a+rw /dev/kvm
mkdir -p "$LAB" "$OUT" "$ANDROID_AVD_HOME"
sudo apt-get update -qq
sudo apt-get install -y --no-install-recommends python3-libtorrent ffmpeg openssl
S="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
image='system-images;android-34;android-tv;x86'
"$S" "platforms;android-35" "build-tools;35.0.0" "platform-tools" "emulator" "$image" </dev/null
test -s "$ANDROID_HOME/system-images/android-34/android-tv/x86/package.xml"
echo no | "$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" create avd --force --name node01_pair --package "$image" --device tv_1080p
test -e "$ANDROID_AVD_HOME/node01_pair.avd/config.ini"
cp "$ANDROID_AVD_HOME/node01_pair.avd/config.ini" "$OUT/avd-config.ini"
( lscpu; uname -a; nproc; for f in /sys/fs/cgroup/cpu.max /sys/fs/cgroup/memory.max /sys/fs/cgroup/cpu/cpu.cfs_quota_us /sys/fs/cgroup/cpu/cpu.cfs_period_us /sys/fs/cgroup/memory/memory.limit_in_bytes /proc/self/cgroup; do if [[ -r "$f" ]]; then printf '%s: ' "$f"; cat "$f"; else printf '%s: unavailable\n' "$f"; fi; done; cat /proc/meminfo; "$ANDROID_HOME/emulator/emulator" -version; ffmpeg -version; dpkg-query -W python3-libtorrent; java -version; gradle --version ) >"$OUT/host.txt" 2>&1
cp "$ANDROID_HOME/system-images/android-34/android-tv/x86/package.xml" "$OUT/image-package.xml"
printf '%s\n' "$GITHUB_SHA" > "$OUT/controller-sha.txt"
ffmpeg -hide_banner -loglevel error -f lavfi -i testsrc2=size=640x360:rate=15 -t 105 -an -c:v libx264 -preset ultrafast -crf 25 -pix_fmt yuv420p -g 15 -threads 2 -movflags +faststart "$LAB/fixed.mp4"
(cd "$LAB" && sha256sum fixed.mp4) > "$OUT/media.sha256"
ffprobe -v error -show_streams -of json "$LAB/fixed.mp4" > "$OUT/media.json"
for v in A C; do
  var=CONTROL_$v; rev=${!var}; d="$LAB/$v"
  git worktree add --quiet --detach "$d" "$rev"
  test "$(git -C "$d" rev-parse HEAD)" = "$rev"
  (cd "$d"
    # Refresh the identical test-only controller, never production sources.
    git restore --source="$CONTROL_C" --worktree -- test/acceptance test/tv-native-playback-emulator.py test/real_prowlarr_fixture.py
    # Guard the unmodified production tree, ignoring independently supplied test inputs.
    git diff --exit-code HEAD -- android/app/src shared/src tv/src lib native tools
    python3 "$GITHUB_WORKSPACE/test/toolkit_ac/wire_media.py" test/acceptance/tv_soak.py
    python3 -B test/acceptance/test_overlap_gate.py
    python3 tools/prepare.py --lampa-only
    (cd android && gradle --no-daemon :tv:assembleDebug :tv:assembleDebugAndroidTest)
    mkdir -p build/acceptance-classes
    javac -d build/acceptance-classes android/app/src/main/java/dev/hck/homecinema/TvRemoteSession.java test/acceptance/RemoteSoak.java
    "$ANDROID_HOME/build-tools/35.0.0/aapt" dump badging tv/build/outputs/apk/debug/tv-debug.apk | grep "^package: name='dev.hck.tv'"
    sha256sum tv/build/outputs/apk/debug/tv-debug.apk tv/build/outputs/apk/androidTest/debug/tv-debug-androidTest.apk > "$OUT/$v-apk.sha256"
    # Reference-by-path rather than overlaying changed production files.
    sha256sum test/acceptance/{tv_soak.py,boot_wait.py,RemoteSoak.java,SearchSoak.java,summarize.py,smoke_wait.py,test_overlap_gate.py} test/{real_prowlarr_fixture.py,tv-native-playback-emulator.py,RealSearchSelection.java,RealProwlarrFixture.java,RealTorrServerFixture.java} tools/{real-prowlarr-fixture.sh,fetch_pinned.py} > "$OUT/$v-harness.sha256"
    printf '%s\n' "$rev" > "$OUT/$v-product-sha.txt"
  )
done
cmp "$OUT/A-harness.sha256" "$OUT/C-harness.sha256"
# Diagnostic observers are identical across revisions and run outside measured samples.
T=6a6cb566f16fecb1c2662b261a7d51c23459fca0
mkdir -p "$LAB/trace"
for f in startup.pbtxt analyze_trace.py matrix_rules.py frames.sql slices.sql scheduler.sql loss.sql; do git show "$T:test/latency/$f" > "$LAB/trace/$f"; done
curl -fsSL 'https://commondatastorage.googleapis.com/perfetto-luci-artifacts/v47.0/linux-amd64/trace_processor_shell' -o "$LAB/trace/tp"
echo "832425c3c7934904d1e0ec1721beb51423de7dbcf399a899973f2b6b464603fa  $LAB/trace/tp" | sha256sum -c -
chmod u+x "$LAB/trace/tp"
(cd "$LAB/trace" && sha256sum * ) > "$OUT/trace-tools.sha256"
