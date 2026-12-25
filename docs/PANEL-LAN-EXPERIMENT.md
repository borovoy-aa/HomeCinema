# NODE Panel: experimental manual LAN test

**Status:** independent P2 prototype for review, not a release or new default.
The existing TV test remains. Both entry points share a single phone-process gate.

## What the browser measures

In the authenticated management-role browser, **Тест локальной сети →
Измерить LAN** requests exactly 8 MiB from the phone. The browser consumes
the response incrementally using ReadableStream; only an exact byte count and
EOF produce a value. Mbps = received bytes × 8 / elapsed milliseconds / 1000.
Elapsed time is measured from the start of fetch to confirmed EOF, including
HTTP/TLS/initial wait and browser delivery. It is not link rate, maximum Wi-Fi
capacity, internet speed, upload speed, TV speed or a long sustained benchmark.
A short test cannot alone prove 4K playback stability. No result for an
incomplete response, a timeout or cancellation. No storage of measurements
or telemetry to GitHub/cloud. Cancel or hide the browser tab to abort; the
start card warns the test can temporarily compete with playback.

## Scope and limits

- Fixed local POST `/panel/api/lan-test` on the existing HTTPS panel; the
  request is exactly an empty JSON object. Existing Host, Origin, role,
  session and CSRF checks apply; no GET, no query, no custom host/size, no
  anonymous access, no external internet connection or file access.
- No caching, no compression; the static 32 KiB synthetic block is reused.
  The browser discards incoming chunks as it counts them, not an 8 MiB blob.
- One active probe across the phone's TV and browser gateways, with an
  existing five-second minimum start interval. One connection slot is used.
- The server has a monotonic 15-second watchdog that closes the exact
  accepted probe socket if its write stalls; the stream closes and releases
  the gate. The normal socket cap is unchanged. No unrelated sockets close.
  The browser has an 18-second deadline covering request setup and download.
- Session validity is rechecked for every response chunk without hashing the
  token again; closing the panel/TV gateway closes the active socket. The
  watchdog is only scheduled for a probe, with cancellation on response
  closure and idle worker timeout. It is not a background test or timer loop.
- The panel's ordinary status polling pauses while measuring. No test starts
  automatically on page open, status refresh or device connection.
- Existing Java streaming and native platform TLS are reused: rewriting the
  same fixed-block copy in Rust adds JNI work without reducing the network
  transfer or memory requirements.

## Verification before release

Run the existing `PanelHttpTest` extended with authorization, exact 8 MiB
streaming, compression and shared gate assertions; `LanProbeTest` covers
close, deadline, auth cancellation and cooldown; `LanWatchdogTest` uses a
local non-reading socket and verifies that a separate status request works
and that the watchdog releases the stalled transfer. The actual bundled JS
handler is also exercised by `node test/panel_lan_client_test.js` with
streaming browser APIs and a mocked DOM. Browser smoke:
`CHROME=/path/to/chromium python3 test/panel_lan_smoke.py` (mocked local
API only). Real Android TLS behavior, browser compatibility (especially
Safari), and impact on playback should then be checked on the Mi8 before
integration/release.
