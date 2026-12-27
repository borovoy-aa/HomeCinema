# NODE01 Beta 1 acceptance (working evidence, not a release)

Build 31 independent review baseline: `266fdfdba6b30d7f732fbf2d2b4d6b76c674d1dc`; Android 52065482687, TV 52065482679, TorrServer 52065482713, Prowlarr 52065482726 (passed on retry after anomalous CONNECT counter). The candidate is not a release. Review fixes are tracked separately; no unverified physical acceptance promoted.

| ID | Evidence available | Still required |
|---|---|---|
| 31 | Network diagnostics, authenticated source search and route tests; real Prowlarr isolated fixture passes | Actual provider and selected network field checks |
| 32 | TV memory/release and phone lifecycle bench tests | Physical PSS/RAM, temperature, battery, codec checks |
| 33 | Home/navigation, source-private journal and selected TV contract; emulator layout and D-pad | TCL remote/real latency, accessibility inspection |
| 34 personal | Native exact HTTPS range, local synthetic video frame and control tests | Physical player/TV, transfer/continue between two real TVs |
| 34 torrents | Ordinary phone search/selection, exact file index through pinned MatriX.152; isolated real seed sent 524,288 bytes; 32,812 exact range bytes verified, metadata, revocation; TV emulator and Android CI pass | Actual provider, authorized field torrent, decoded playback at intended quality, sustained 15-min sessions |
| 34 online | Candidate 71c5ff7d: 147 Flutter tests, exact HTTPS protocol, TV emulator and real bundled Lampa silent 360p owner token/decoded frame/pause/resume passed (Android 52058753417, TV 52058753422); source-leg candidate f913ad0d passed Android 52059775593 and TV 52059775560 | Build31 combined source-rate CI passed; actual VK/Rutube/provider and device playback |
| 35 | Native useful LAN rate and actual controlled trend (10.82 → 3.25 → 11.29 Mbps), timing and monitor bench | Separate source-to-TV HLS payload meter in candidate; controlled actual HLS rate and online timing are under CI. Run 52060587796 failed the actual three-window assertion: pinned hls.js emits completed data as fragment.stats and payload, not event.stats. Corrected to require independently matching payload length and fragment loader stats; incomplete/aborted/audio/duplicate samples still excluded. Local JS regression passes; real browser rerun 52062598407 decoded actual video and confirmed controls but still had no complete rate windows. The pinned demux worker can detach the ArrayBuffer before later listeners; accept a demonstrably detached ArrayBuffer only with exact positive completed loader counts, never an empty or mismatched intact payload. Unit regression passes; real browser with raw numeric event diagnostics is required. Torrent source-to-phone unknown. Physical CPU/RAM/power/disk/quality tests pending. |
| 36 Drop/queue | HTTPS browser-to-phone queue, explicit manifest, bounded hash, exact bytes, integration green | Large-file/disk reserve on Mi8, physical iPhone/TV transfer; direct browser-to-TV without storage is not implemented (use file queue then play from phone) |
| 36 AirPlay | Separate GPLv3 source candidate, API30 IPC tests, dependency checks; no shipped companion | Separate corresponding-source/license audit, hardware decode/mDNS/PIN/revoke and iPhone/TCL physical compatibility |

## F01–F08 — field acceptance (all not run on owner's devices)

Record build, TV client version, Android/TV model, network band and selected player; never include passwords, raw media URLs, query titles or source tokens in reports. Use a permitted control material. Mark PASS / FAIL / BLOCKED / N/A and one clear reason.

- F01: update phone over the previously installed signed build, old TV client then TV update. Check pairing, configuration, profile, and version compatibility.
- F02: direct local network check and diagnostic silent test clip; record LAN direction, actual decoded resolution and first frame.
- F03: same permitted search on phone and TV, compare per-source counts and failure reasons.
- F04: three authorized torrent trials, each 15 minutes, log peers/useful bytes/first frame/stall count, stop/seek/pause.
- F05: three authorized online trials, each 15 minutes, record main program (not advertisement), chosen/decoded quality, seek and playback stability. Separate external-player evidence if no telemetry.
- F06: lock phone for 11 minutes during viewing; no duplicate server or re-issued old probe, playback stays stable.
- F07: change Wi-Fi and come back, restart phone with requested startup option, verify selected TV, stale route cancellation and no unintended launch.
- F08: one-screen remote, exit paths, replacement and control on selected TV only; second TV if available.
- Resource comparison: idle, launch, 15-minute playback, background and recovery, CPU/RAM/temperature, useful bytes and disk writes; compare to prior signed build on the same hardware and identical material.

## Candidate boundaries

The unified current-playback screen (phone) does not need a personal folder to show an active torrent/online/personal session; the actual command and session are still checked by the existing owner channel. Test for the new screen is included in candidate CI.

The candidate version is 0.2.0-alpha.24+31, not published, not Beta 1. External audio/track switching and cross-TV resume for external sources are not claimed; local opt-in history and physical field checks remain distinct. No direct browser live stream is presented as available. Source-to-phone transfer per selected torrent is unknown rather than estimated from a global daemon counter. AirPlay is separately disabled.

## Release rule

Beta is blocked until primary claimed functions have verified F01–F08 and no unresolved data-loss/security/reproducible main-path issues. The owner-signing pipeline, original certificate, APK hash and update path must be validated **after** separate owner release authorization. No public signing or publication from an unverified candidate. Retain the prior signed APK and profile backup; never promise downgrade compatibility.

Tracking links: [integration CI](https://github.com/borovoy-aa/HomeCinema/commit/0c518e4795764a0e2a71e8a5ec1a8c2e79027e95), [real isolated torrent](https://github.com/borovoy-aa/HomeCinema/actions/runs/52056036707), [AirPlay source candidate](https://github.com/borovoy-aa/HomeCinema/commit/4ca9698e07b99b7ce595816d279411383fbd5ea1).

## Independent build 31 review

Regression candidate branch `fix/node01-review31-integrated`. See [review evidence](https://github.com/borovoy-aa/HomeCinema/blob/f1d44308b7bb02f35e1fcb57855f2b46d4e38985/docs/REVIEW31-FOLLOWUP.md). New features do not belong to this regression stage. Physical F01–F08 remain NOT RUN.

## Stage 37 — verified bench candidate

Exact 91d19436be857ca953798276325d65000c728faf; all four CI runs passed. Five enhancements and remote timing breakdown are described in [STAGE37-FINAL-REPORT.md](STAGE37-FINAL-REPORT.md). F01–F08 remain NOT RUN; physical before/after and visible remote effect not measured. Not published.
