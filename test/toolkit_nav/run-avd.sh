#!/usr/bin/env bash
set -euo pipefail
test -c /dev/kvm; sudo chmod a+rw /dev/kvm
# Do not hide host memory starvation by silently testing on smaller virtual devices.
awk '/MemAvailable:/ {exit !($2 >= 7000000)}' /proc/meminfo
export ANDROID_AVD_HOME="$RUNNER_TEMP/toolkit-card-avd"
mkdir -p "$ANDROID_AVD_HOME"
S="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"; A="$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager"
tvimg='system-images;android-34;android-tv;x86'; phimg='system-images;android-34;google_apis;x86_64'
"$S" emulator "$tvimg" "$phimg" </dev/null
echo no | "$A" create avd --force -n toolkit_tv -k "$tvimg" -d tv_1080p
echo no | "$A" create avd --force -n toolkit_phone -k "$phimg" -d pixel_4
cp "$ANDROID_AVD_HOME/toolkit_tv.avd/config.ini" "$OUT/tv-config.ini"; cp "$ANDROID_AVD_HOME/toolkit_phone.avd/config.ini" "$OUT/phone-config.ini"
( lscpu; for f in /sys/fs/cgroup/cpu.max /sys/fs/cgroup/memory.max /sys/fs/cgroup/cpu/cpu.cfs_quota_us /sys/fs/cgroup/cpu/cpu.cfs_period_us /sys/fs/cgroup/memory/memory.limit_in_bytes /proc/self/cgroup; do if [[ -r "$f" ]]; then printf '%s: ' "$f"; cat "$f"; else printf '%s: unavailable\n' "$f"; fi; done; cat /proc/meminfo; "$ANDROID_HOME/emulator/emulator" -version; ffmpeg -version ) >"$OUT/host.txt" 2>&1
sudo ip netns add toolkit_card; sudo ip -n toolkit_card link set lo up
trap 'for p in $(sudo ip netns pids toolkit_card); do sudo kill "$p" 2>/dev/null || true; done; sudo ip netns del toolkit_card' EXIT
sudo ip netns exec toolkit_card sudo -u "$USER" env -i HOME="$HOME" USER="$USER" PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH" ANDROID_HOME="$ANDROID_HOME" ANDROID_AVD_HOME="$ANDROID_AVD_HOME" LAB="$LAB" OUT="$OUT" LAB_PHASE="$LAB_PHASE" GITHUB_WORKSPACE="$GITHUB_WORKSPACE" bash -ec '
  test -z "$(ip -4 route show default)" && test -z "$(ip -6 route show default)"
  adb start-server
  emulator -avd toolkit_phone -port 5554 -no-boot-anim -no-window -no-audio -no-snapshot -wipe-data -accel on -gpu swiftshader_indirect -cores 2 -memory 4096 >"$LAB/phone-emulator.log" 2>&1 &
  phone=$!
  emulator -avd toolkit_tv -port 5556 -no-boot-anim -no-window -no-audio -no-snapshot -wipe-data -accel on -gpu swiftshader_indirect -cores 2 -memory 2048 >"$LAB/tv-emulator.log" 2>&1 &
  tv=$!
  trap "kill $phone $tv 2>/dev/null || true; adb kill-server" EXIT
  for s in emulator-5554 emulator-5556; do timeout 300 adb -s "$s" wait-for-device; ANDROID_SERIAL="$s" timeout 300 python3 "$LAB/D/test/acceptance/boot_wait.py"; done
  python3 -B "$GITHUB_WORKSPACE/test/toolkit_nav/nav.py"
'
python3 - "$OUT" <<'PY'
import json,sys
from pathlib import Path
out=Path(sys.argv[1]);files=sorted(out.glob('g-*/nav-results.json'));assert len(files)==3
bad=False
for f in files:
 r=json.loads(f.read_text());print('HWUI_RESULT',f.parent.name,json.dumps(r['effects'],separators=(',',':')))
 bad |= any(k['decisions']!=['WITHIN_NAV_BUDGETS'] for k in r['effects'].values())
sys.exit(int(bad))
PY
