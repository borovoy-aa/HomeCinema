# RouteLab: pre-add and stable endpoint component

26 December 2026. Base candidate e8c9ee9, Android/TV/Prowlarr CI green.
This proof is NOT merged into the APK and does not establish ISP behavior.

## Actual pinned Prowlarr unsaved indexer
[CI 51931332048](https://github.com/borovoy-aa/HomeCinema/actions/runs/51931332048), exact commit 262cd51ca7fbbdfba160fd657a8b62e78fcbde7e, successful.
Isolated Prowlarr 3.1.0.5799 with synthetic source:
- Ordinary unsaved /indexer/test fails on simulated local 503; the indexer list remains empty.
- With a temporary exact tag and authenticated loopback SOCKS proxy, unsaved /indexer/test succeeds, ordinary POST /indexer saves it with that tag, subsequent selected search reaches the synthetic source via the proxy. Distinct observed ports confirm no direct fallback.
- Synthetic indexer, proxy and tag removed; verified empty indexer list and unchanged prior tags/proxies. No media payload downloaded, no forceSave, no production source changes.

This resolves the API feasibility question from RouteLab. Production next: explicit user selected catalog item, verify exact definition and canonical origin, durable transaction before any change (including a provisional source identity without assigned Prowlarr ID), resolve assigned ID from unique owned marker; if conflict, refuse mutation, never delete the user's source. No blanket bypass of access denial, rate limiter, CAPTCHA, or credentials. Recover after every failure before admitting new search. Test process kill/lost responses/foreign changes, then full CI.

## Stable loopback endpoint component
ScopedRelay is a standalone Java component with an injected upstream connector, not wired into the app.
- IPv4 loopback only, per-session random credential shape, no-auth refused, exact approved DNS hostname and fixed Prowlarr validation hostname only at port 443, no numeric targets or arbitrary destinations. No DNS resolution, no TLS termination. Backend connector owns real DNS/IP policy and native process.
- Auth and request validation before connector invocation, constant-time credential comparison, bounded 4 concurrent connections, fixed-size buffers, absolute handshake deadline, bounded idle reads, closes sockets on stop. Worker threads can retire after idle, no polling or background route search.
- Host test exercises wrong credentials, nonselected host, disallowed port, numeric target, concurrent admission, transparent loopback transport, switching injected backends while old connection is open, stable front port, clean stop. No DNS/network access outside 127.0.0.1.
- Still required: native connector that authenticates to a checked child; drain active requests and rotate only at a safe boundary before deadline; cancellation/ownership of child on Hub stop; exact binding to saved source and verified network; real pinned Prowlarr fixture with same endpoint across simulated child expiry, lost process and restart; physical Android ARM64 performance. The relay is not yet a durable recovery mechanism. No claim of a finished autopicker.
