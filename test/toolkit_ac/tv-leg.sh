#!/usr/bin/env bash
set -euo pipefail
test -z "$(ip -4 route show default)" && test -z "$(ip -6 route show default)"
adb start-server
emulator -avd node01_pair -wipe-data -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot -accel on -cores 2 -memory 2048 > build/acceptance-soak/emulator.log 2>&1 &
emu=$!; trap 'kill "$emu" 2>/dev/null || true; wait "$emu" || true; adb kill-server' EXIT
timeout 240 adb wait-for-device; timeout 240 python3 test/acceptance/boot_wait.py
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
test "$(adb shell getprop ro.product.cpu.abi | tr -d '\r')" = x86
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 34
adb shell input keyevent 82
adb shell wm size 1280x720; adb shell wm density 213
# Pin actual deployed binaries per product. Separate debug test APK never installed on an owner device.
adb install -r -t tv/build/outputs/apk/debug/tv-debug.apk
adb install -r -t tv/build/outputs/apk/androidTest/debug/tv-debug-androidTest.apk
( adb shell getprop ro.build.fingerprint; adb shell wm size; adb shell wm density; adb shell cat /proc/meminfo; adb shell dumpsys SurfaceFlinger | grep -E 'GLES:|refresh-rate|Refresh.rate|fps=' | head -80 || true; adb shell cat /sys/devices/system/cpu/online ) > build/acceptance-soak/bench-environment.txt
# Same short warm-up in every leg. Separate warm-up data is never mixed into full metrics.
if [[ "$MODE" = trace ]]; then export NODE01_DIAG_CONFIG="$TRACE_CONFIG"; fi
python3 -B test/acceptance/tv_soak.py smoke
if [[ "$MODE" = trace ]]; then adb pull /data/misc/perfetto-traces/node01-ac.pftrace build/acceptance-soak/smoke/startup.pftrace && test -s build/acceptance-soak/smoke/startup.pftrace; fi
touch build/acceptance-soak/tv-smoke.ok
if [[ "$MODE" = full ]]; then
  timeout 600 python3 test/acceptance/smoke_wait.py
  python3 -B test/acceptance/tv_soak.py full
fi
