# NODE01 TV: native home screen

The existing `dev.hck.tv` package gets a native D-pad front door. It is not a replacement launcher, not an extra install, and does not request HOME handling. One app icon opens the hub, then the Cinema card starts the existing Lampa Activity. The phone's existing direct `am start --user current -n dev.hck.tv/.Cinema` route stays unchanged. The separate standalone Lampa app/data are untouched.

## Design and behavior

- Three real actions: **Кинотеатр**, **Файлы** and **На главный экран ТВ**. No inactive demo destinations. The Files route starts its own nonexported Activity in the Hub task and Back returns to this screen. See [private TV file receipt](TV-FILES.md) for the separate consent/transfer/viewer flow.
- The screen uses the existing NODE01 icon, Onest font with its SIL OFL notice, violet focus contrast and safe margins. Native geometry adapts to 720p/1080p logical dimensions; the screen scrolls only if the available height or enlarged fonts need it. Up/down select routes, center activates, Back goes to Android Home. Informational text isn't a dead focus target.
- Cinema and the hub use separate `singleTask` affinities. A non-sensitive origin hint records whether the user entered from the hub, survives Activity recreation, and is replaced on each explicit re-launch (including the phone's direct command). A confirmed native exit from hub-origin Cinema returns to the hub; direct Cinema exit returns to Android Home. No media authorization derives from this hint.
- Hub is static native views with no WebView, server polling, overlay, receiver, process spawning, file scans or animations. No readiness claim before opening Cinema. Its bounded D-pad/click action traces go to the same TV journal, without personal input or manual trace mode. Existing Cinema link, playback and automatic TV logs remain unchanged.

## Proof and limits

The standard Android CI checks the packaged launcher, explicit legacy ADB component, separate tasks, navigation/geometry unit test, existing protocol and media tests. The isolated TV-emulator workflow additionally tries the shipped native Activity on an official Android TV image, with the emulator in a host network namespace without external access. It exercises app entry, D-pad focus, Cinema launch and native exit/task transitions; 720p/1080p screenshots are test artifacts. If the runner lacks a TV image under its existing SDK terms, it tries a generic AOSP emulator and labels the result as Activity/D-pad proof only, not Android TV launcher proof. Missing KVM is an explicit test blocker. The workflow never auto-accepts an additional SDK license. An emulator does not establish vendor-specific TCL behavior, Wi-Fi, video decoding or real remote latency.

## Physical acceptance

1. One NODE01 TV icon appears in Android TV's app drawer. Open with the real remote; initial focus on «Кинотеатр», down/up visible, center starts existing Cinema. Verify 720p/1080p readability and overscan.
2. Open Cinema by phone/ADB; no detour to hub. Verify profile/link and permitted local-video playback. Confirm Lampa exit goes to Android Home.
3. Open from hub; confirm Lampa exit returns there. Hub Back/exit goes to Android Home. Repeat, including a phone re-open while hub-origin Cinema is active. Check no duplicate icons/tasks, no surprise playback/restart.
4. Disconnect Mi8 while hub visible: no network polling or fake connected state; open Cinema and verify its existing local-profile fallback. Reconnect and verify recovery and the automatic local journal.
5. Test the integrated Files route with a permitted personal photo/video and explicit TV acceptance. AirPlay remains source-only and does not appear as a destination; the hub never starts a receiver automatically. A future companion uses its own signed authorization and TV-side decode, never a phone relay.
