#!/usr/bin/env bash
set -euo pipefail
P="$RUNNER_TEMP/airplay-ipc"
adb shell pm list packages | grep -E 'dev.hck.(tv|airplay|other)' && exit 1 || :
trap 'adb uninstall dev.hck.tv || :; adb uninstall dev.hck.airplay || :; adb uninstall dev.hck.other || :; rm -rf "$P"' EXIT
perform() {
 local pkg="$1" mode="$2"
 adb shell am instrument -w -r -e mode "$mode" "$pkg/dev.hck.tv.CallerTest" | tee "$RUNNER_TEMP/ipc-result"
 grep -q AIRPLAY_IPC_PASS "$RUNNER_TEMP/ipc-result"
 ! grep -q AIRPLAY_IPC_FAIL "$RUNNER_TEMP/ipc-result"
}
adb install "$P/tv.apk"
perform dev.hck.tv missing
adb install "$P/companion.apk"
perform dev.hck.tv good
adb install "$P/other.apk"
perform dev.hck.other wrong-package
adb uninstall dev.hck.tv
adb install "$P/tv-foreign.apk"
perform dev.hck.tv wrong-signer
adb uninstall dev.hck.tv
adb uninstall dev.hck.airplay
adb install "$P/companion-foreign.apk"
adb install "$P/tv.apk"
perform dev.hck.tv wrong-provider
