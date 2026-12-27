# Review 35: separate Android probe from Prowlarr search

Base: `89886f856c838af8028d2c4dd07e374edf11f04c` (alpha.28, build 35).
Candidate: alpha.29, build 36.

## Scope and rationale

An Android TCP connection check and a Prowlarr indexer request are different observations. The former uses Android DNS and bounded IPv4 sockets; the latter uses the indexer's configured transport and parser in the guest runtime. A failed Android preflight does not establish that Prowlarr ran a search or that a network operator blocked it.

For an existing permitted source, a verified direct TCP refusal now exposes a separate explicitly consented, count-only Prowlarr check. Route identity, consent, current network epoch, readiness, pause checks, TLS certificate validation and source scoping remain unchanged. It does not modify routes or learn route preferences. No automatic retry or download is added. Failure categories describe socket exceptions, not a confirmed cause or an observed RST. The categories contain no addresses or exception text.

For HLS, complete main media fragment evidence is required before accepting program frame evidence. Initialization/audio/subtitle/partial/aborted and incomplete fragments cannot fulfil the condition. Rate measurement retains its independent time conditions. Playing acknowledgement is not a claim that a visible frame has been verified.

For an unsaved catalog source, an independent draft Test is available before adding it. The fresh provider definition and selection token must agree, the source must not already exist, and the ordinary route must be isolated. The only write-shaped request is POST to the official Prowlarr Test endpoint. No indexer save, route preference, proxy change or search is performed. On failure or changes during the operation, no success is reported. The normal Test-and-Save path still requires its original checks.

## Verification

- `SourceRouteChoiceTest`: bounded categorized synthetic exceptions, direct-only evidence, selection limits.
- `ScopedProxyRouteTest`: explicit direct comparison, existing pause and changed identity, no route mutations.
- `scoped_proxy_widget_test.dart`: consent/cancel, source and epoch mismatch, pause, timeout, wrong reply and other boundary conditions.
- `content_playback_client_test.js`: incomplete/wrong fragment and old-session events cannot certify HLS; valid main fragment and frame evidence remain separate.
- `SourceSetupTest` and `widget_test.dart`: explicit draft Test only, no Save, cancel, stale or installed source, duplicates, route conflict and network/schema-change handling.
- `RealProwlarrFixture` / `real_prowlarr_fixture.py`: ordinary draft Test success/failure at the real isolated API without saving the source.
- `RealProwlarrFixture` / `real_prowlarr_fixture.py`: simulate Android TCP failure; real pinned, isolated Prowlarr must issue an actual direct query to the local synthetic source, retain tags/proxies, and leave another source untouched. A synthetic preflight failure is not an external network test.

CI must pass for the exact candidate; Android device and TV playback acceptance remain separate. No claim of external provider availability, torrent loading, external online video, or stable 4K follows from these tests.
