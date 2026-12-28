# Review 38 / candidate build 39 — repeated regression and P2 assessment

Base: published alpha.31+38 (`da0d6ad76f9a2da4ec5a83e3ef49b59ce500cd73`).
This is a candidate: CI and physical acceptance are not implied by this document.

## Defect found by cross-layer audit

PhoneTrace emits bounded ordinary search status 10–13 and scoped search status 14–19.
Rust accepted ordinary 10/11 and all scoped 14–19, but the Java Pulse report
decoder silently discarded them. Ordinary 12/13 were also discarded in Rust.
Consequently a user could see warnings or error counts but no corresponding
card. Restore the exact documented labels at both boundaries. Reject unknown
numeric codes; neither expose raw error text nor change search/route settings.
Test all ten through Java projection and the real Rust JNI report; test
unknown out-of-range codes. No new polling, network requests or UI redesign.

## Repeated tests and minimum acceptance

The full Android, real pinned Prowlarr, isolated TorrServer and TV emulator
pipelines must all pass on this candidate. Protocol/runtime test scripts repeat
the critical suites two additional times (three clean-process rounds total,
fail-fast, no real external content). The targeted rounds include source
configuration/pause, independently owned routes, child lifecycle, useful P2P
bytes, online descriptor and frame evidence, HLS, guest DNS and recovery.
The existing build 38 report remains the baseline, not a result of this candidate.

| TZ scenario | Evidence to inspect in CI | Physical / coverage limitation |
|---|---|---|
| R01 | ScopedProxyRouteTest, RealProwlarrFixture direct comparison, widget scenarios | Mi 8 actual Prowlarr/TV result outstanding |
| R02 | GuestDnsPlanTest, network lifecycle | BusyBox != .NET; exact Android network and destination need physical test |
| R03, R04 | ScopedProxyRouteTest, SourceSetupTest, ProwlarrFailureEvidenceTest | actual provider pause and draft Test require device |
| R05, R06 | ScopedRelayTest, ScopedMultiRouteTest, ScopedProxyRouteTest, UI lifecycle | actual Android process kill/network transition remains open |
| R07 | ScopedChildPoolTest, ScopedEnginePoolTest, real native fixture renewal | simulated expiry is not a continuous 11-min Mi 8 trial |
| R08 | P2pMeasureTest, real TorrServer, content_playback_client_test, HLS/TV fixtures | 60 s actual TCL frame/sound, cold cache and external authorized materials not yet proven |
| R09 | ScopedMultiRouteTest global proxy inventory | user's global proxy state unknown |
| R10 | synthetic validation failure / rollback | exact remote DNS failure role still unconfirmed |
| R11 | pinned Prowlarr socket evidence | if no reused socket observed, keep reuse unverified |
| R12 | local timeout, cancellation, recovery fixtures | device restart and unrelated settings check outstanding |

## P2-06 — measured comparison, no speculative migration

NativeMetrics already selects Rust CPU/RSS sampling or the Java fallback, not both
in production. The old timing smoke measured one 50-sample average. The host
benchmark now exercises the actual JNI and Java entry points in 3 paired
populations of 128 samples each, alternating order after warm-up; prints median
and p95, and verifies nonempty snapshots. CI timing is observational, not a
flaky pass/fail threshold. Do not equate x86 host latency with phone power,
whole-group PSS, heat or playback. No further migration without a measured
production bottleneck. Use native/metrics and the existing diagnostic screen to
collect three paired Mi 8 measurements in identical conditions: 10 min idle,
one diagnostic, 15 min playback; temperature, PSS/CPU, startup and pauses.
Retain Java fallback. Threshold in TZ: >=20% CPU or p95 improvement with no
memory/stability regression; never claim it until measured under the applicable
conditions.

## P2-07 — system networking and root gate

Manifest audit: no VpnService or VPN binding permission; Hub uses connectedDevice
foreground service. Existing optional root compatibility remains diagnostics,
not proof of a functioning or isolated external provider. See
[ROOT-COMPATIBILITY.md](ROOT-COMPATIBILITY.md). No new OS-wide network service,
root acquisition, firewall changes, default route or additional background
process in this candidate. A temporary system integration would require actual
reproducible target improvement, explicit consent, isolated traffic and verified
stop/revoke/unrelated apps and rollback on physical devices. No such evidence
yet. A TCP failure before TLS does not establish a TLS-fix opportunity. Do
not mark this conditional stage as implemented.

## User-facing physical acceptance A–D (morning)

1. Update phone and TCL together. Start NODE01 on the same home Wi-Fi.
2. On the phone, open Cinema → search check. Select a permitted source with a
   known record. Run exactly one search, then follow the reported action.
   Observe source state, whether a query was dispatched, row count, error stage
   and pause. Do not keep retrying while the source is paused. Compare the same
   record in NODE01 and on TCL when allowed. Repeat three separated sessions.
3. Separately test a controlled permitted torrent with a cold cache, metadata,
   actual bytes, 60 s playback/pause/seek. An empty result, cache target or peer
   count alone is not proof of playback.
4. Separately play permitted HLS 1080p and MP4, two starts each, 60 s picture and
   sound, repeat after restart. A separate 4K run is not implied by 1080p.
5. If an error appears use the existing anonymized report export; note which
   action produced the error. No credentials, full links or names in the report.
6. Only after these are observed record the actual A–D results, source-specific
   status and resource comparison. Until then beta and provider acceptance
   remain open.
