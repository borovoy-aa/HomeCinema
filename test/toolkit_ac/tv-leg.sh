#!/usr/bin/env bash
set -euo pipefail
test -z "$(ip -4 route show default)" && test -z "$(ip -6 route show default)"
dir=build/acceptance-soak
# All observations below precede product installation. No inherited tokens or
# full process environment, keys, device identity, raw app log or packet data.
stage(){ printf '%s %s\n' "$(date -u +%FT%TZ)" "$*" >>"$dir/boot-stages.txt"; }
stage "namespace-ready"
for var in ANDROID_HOME ANDROID_SDK_ROOT ANDROID_AVD_HOME; do
  dirpath=${!var:-}
  if [[ -d "$dirpath" ]]; then stage "$var=directory"; else stage "$var=missing"; fi
done
# Explicitly prove SDK root lookup + actual avd index path.
test -d "$ANDROID_AVD_HOME/node01_pair.avd"
emulator -list-avds >"$dir/avd-list.local"
if ! grep -Fxq node01_pair "$dir/avd-list.local"; then stage "avd-not-visible"; exit 1;fi
stage "avd-visible"
test -r "$ANDROID_SDK_ROOT/system-images/android-34/android-tv/x86/package.xml"
stage "sdk-image-present"
stage "namespace-kvm uid=$(id -u) $(stat -c 'mode=%a owner_uid=%u owner_gid=%g' /dev/kvm)"
if [[ -c /dev/kvm && -r /dev/kvm && -w /dev/kvm ]]; then stage "namespace-kvm-rw=yes"; else stage "namespace-kvm-rw=no"; exit 11; fi
if emulator -accel-check >"$dir/accel-check.local" 2>&1; then stage "accel-check-exit=0"; else rc=$?; stage "accel-check-exit=$rc"; exit "$rc";fi
adb start-server
stage "adb-server-started"
emulator -avd node01_pair -wipe-data -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot -accel on -cores 2 -memory 2048 > "$dir/emulator.log" 2>&1 &
emu=$!
cleanup_emu(){
  rc=$?; trap - EXIT; set +e
  stage "tv-leg-exit=$rc"
  if kill -0 "$emu" 2>/dev/null; then stage "emulator-live-at-exit"; kill "$emu" 2>/dev/null; wait "$emu" || true
  else wait "$emu"; ec=$?; stage "emulator-exit=$ec"; fi
  adb kill-server
  exit "$rc"
}
trap cleanup_emu EXIT
check_live(){
 if ! kill -0 "$emu" 2>/dev/null; then
   ec=0; wait "$emu" || ec=$?; stage "emulator-exited phase=$1 exit=$ec"
   return 1
 fi
}
# Tight timeouts identical to the former wait-for-device/boot_wait (240 s each).
# Poll the ADB state explicitly to distinguish an offline process from a live
# emulator stuck in Android startup. Save bounded allowlisted states only.
stage "emulator-started"
end=$((SECONDS+240)); last=unset
while true; do
  check_live adb-discovery
  devs=$(timeout 5 adb devices 2>/dev/null || true)
  count=$(printf '%s\n' "$devs" | grep -Ec '^emulator-[0-9]+[[:space:]]+(device|offline|unauthorized)$' || true)
  [[ "$count" -le 1 ]] || { stage "multiple-emulators"; exit 1; }
  state=absent
  if grep -Eq '^emulator-[0-9]+[[:space:]]+device$' <<<"$devs"; then state=device
  elif grep -Eq '^emulator-[0-9]+[[:space:]]+offline$' <<<"$devs"; then state=offline
  elif grep -Eq '^emulator-[0-9]+[[:space:]]+unauthorized$' <<<"$devs"; then state=unauthorized;fi
  if [[ "$state" != "$last" ]];then stage "adb-state=$state";last=$state;fi
  [[ "$state" != device ]] || break
  [[ "$SECONDS" -lt "$end" ]] || { stage "timeout=adb-discovery"; exit 124; }
  sleep 2
done
stage "adb-device"
end=$((SECONDS+240)); last=unset
while true; do
  check_live android-boot
  response=$(timeout 5 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)
  case "$response" in 1) state=1;; 0|'') state=pending;; *) state=unexpected;; esac
  if [[ "$last" != "$state" ]]; then stage "boot_completed=$state"; last=$state;fi
  [[ "$state" != 1 ]] || break
  [[ "$SECONDS" -lt "$end" ]] || { stage "timeout=android-boot"; exit 124; }
  sleep 2
done
stage "android-boot-complete"
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
test "$(adb shell getprop ro.product.cpu.abi | tr -d '\r')" = x86
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 34
adb shell input keyevent 82
adb shell wm size 1280x720; adb shell wm density 213
# Pin actual deployed binaries per product. Separate debug test APK never installed on an owner device.
stage "validated-emulator-identity"
adb install -r -t tv/build/outputs/apk/debug/tv-debug.apk
stage "product-installed"
adb install -r -t tv/build/outputs/apk/androidTest/debug/tv-debug-androidTest.apk
stage "fixture-installed"
( adb shell getprop ro.build.fingerprint; adb shell wm size; adb shell wm density; adb shell cat /proc/meminfo; adb shell dumpsys SurfaceFlinger | grep -E 'GLES:|refresh-rate|Refresh.rate|fps=' | head -80 || true; adb shell cat /sys/devices/system/cpu/online ) > build/acceptance-soak/bench-environment.txt
# Same short warm-up in every leg. Separate warm-up data is never mixed into full metrics.
if [[ "$MODE" = trace ]]; then export NODE01_DIAG_CONFIG="$TRACE_CONFIG"; fi
stage "tv-smoke-start"
python3 -B test/acceptance/tv_soak.py smoke
stage "tv-smoke-complete"
if [[ "$MODE" = trace ]]; then adb pull /data/misc/perfetto-traces/node01-ac.pftrace build/acceptance-soak/smoke/startup.pftrace && test -s build/acceptance-soak/smoke/startup.pftrace; fi
touch build/acceptance-soak/tv-smoke.ok
if [[ "$MODE" = full ]]; then
  timeout 600 python3 test/acceptance/smoke_wait.py
  python3 -B test/acceptance/tv_soak.py full
fi
