# Build 31 independent review follow-up

Scope: verify evidence first, then fix search/protocol/status, then quality and buffering. No publication or owner signing. Tests use permitted synthetic material; the entire physical F01–F08 matrix remains open.

| Finding | Candidate implementation | Verification / outstanding |
|---|---|---|
| 01 | [Torrent projection and bounded continuation](https://github.com/borovoy-aa/HomeCinema/commit/250576f28ffb7799ea64ca792a7e9b779a37be24) | Attached four-case projection plus 10-row fixture in both orders, widget counts and one-shot scoped continuation. Android CI pending; real Hub full search and exact cooldown deadline not yet proved. |
| 02/03 | [Session protocol, pause heartbeats, freshness/order](https://github.com/borovoy-aa/HomeCinema/commit/7106551512c2f3f4a53b072e82bc1574915946e2) | JVM store assertions and production bridge JS simulation passed locally for 9/11/20 minute pauses, sequence rejection, backwards seek and stale control. Legacy six-field reports do not prove ordering or heartbeat; update both APKs. Physical lock/Wi-Fi and long pause not verified. |
| 04/05/08 | [Independent search lifecycle and shared playback status](https://github.com/borovoy-aa/HomeCinema/commit/2209a61fcf12ed4580054df584534701541210e9); [bounded missing status correction](https://github.com/borovoy-aa/HomeCinema/commit/54156de633d510d8940d201fb3e212dfbd2b5abc) | Initial Android run 52079863657 exposed deadline regression; corrected while retaining one-shot status read and no replay. Final combined CI pending. Failure labels remain allowlisted; source-specific evidence and physical reproduction required. |
| 06/07 | Quality and buffer separate candidate | Pending current rendition provenance, reset of sampling windows, honest buffer vs applied telemetry. |
| 09 | [TV exit logic](https://github.com/borovoy-aa/HomeCinema/commit/7106551512c2f3f4a53b072e82bc1574915946e2) | Android task behavior implemented; physical exit and prior-task behavior not yet verified. |
| 10 | [Real route fixture](https://github.com/borovoy-aa/HomeCinema/commit/8b2cd59416a59d89b05583e8948192ee160f9cb3) | [CI 52080077525](https://github.com/borovoy-aa/HomeCinema/actions/runs/52080077525): 69/69 actual marked requests, both rollback orders (15 remaining managed and 15 direct each), exact server/port/session socket. HTTP/1.1 client Connection: close on every request; repeated socket reuse is UNVERIFIED, original anomaly cause unknown. Initial fixture run retained, no retry suppression. Clean lock and both module lint required; Rust ignored test is explicit microbenchmark, no timing assertion on CI. |

Integration candidate [54156de6](https://github.com/borovoy-aa/HomeCinema/commit/54156de633d510d8940d201fb3e212dfbd2b5abc). Exact final candidate CI to be inserted when complete. Do not treat a nonzero/green count alone as playback proof.

## Next stage only (not implemented here)

- User-friendly reason why playback did not start; compare phone and TV source availability.
- Device compatibility score, before/after resource measurements and privacy-safe diagnostic export.
- AirPlay, direct browser-to-TV streaming, external-source history/tracks remain independent features with separate hardware and acceptance tests.
- Windows, iOS and SIM remain deferred.
