# Review 36 / P1 — search evidence and playback evidence (candidate build 38)

Base: published build 37 (5225392306db0840923bc9354e9529b5917afd70).
Scope: P1-04 and P1-05 of the independent technical review. P0 measurements and safeguards remain intact.

## P1-04 — distinguish an actual search from connection diagnostics

The normal action submits one explicit source-scoped Prowlarr search. A source
pause must be known, current and inactive before making the request. If the pause
state cannot be read, do not send the search; if it becomes unknown after a
response, do not present it as verified. HTTP status from the loopback API is
not the remote source's HTTP status. Local 401, 403, 429, 5xx and other rejection
codes, local timeout and transport failures are distinct evidence; do not infer
a block from them. Empty results, cooldown and unknown evidence do not justify
automatic repeated requests or persistent changes.

Connection diagnosis is separate, confirmed, bound to the same selection and
network epoch. The connection-only native path does not dispatch a new search
or assign a profile. A recommendation is not an applied configuration. Applying
a supported profile remains an explicit, source-specific confirmed operation.
No additional periodic load or new external relay is introduced.

## P1-05 — separate search, download and playback

The local TorrServer sampler compares two observations of exactly one active
transfer. If another transfer appears or the identity changes, do not combine
byte counters; do not claim throughput from unrelated tasks. No increase in a
short observation or reaching the preload target is not evidence that the remote
connection is blocked or that the entire file is cached. Measured bytes are
reported separately from an actual playback frame. The existing online and TV
frame check remains separate from torrent search and download. A neutral website,
HTTP response, selected source, or reported preload is not a displayed frame.

## Verification and limits

- ScopedProxyRouteTest: loopback status matrix, unavailable pause before and
  after dispatch, exact request counts, no mutations; passed locally.
- P2pMeasureTest: local loopback snapshots, multiple active streams, positive
  byte changes and no-progress/cached cases; passed locally.
- DotFailureCardTest: new bounded status codes; passed locally.
- Flutter UI and Rust regression tests, Android build, real local Prowlarr,
  TorrServer and TV emulator must pass in CI before signing this candidate.
- No physical Mi 8 / TCL confirmation from the published build 37 or this
  candidate yet. The user's provider and selected external authorized source
  require physical validation. P0's earlier timeout before TLS and a separate
  Prowlarr DNS error do not establish the precise failed destination or a
  universally effective network configuration.
- P2: evaluate a measured performance improvement in Rust only when the
  profiling identifies a meaningful bottleneck. Any system-level network
  integration needs separate evidence, permission, and testing; not included
  in this candidate. No claim of beta readiness.
