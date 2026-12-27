# NODE01 build 32 — physical test follow-up (candidate)

## Mi 8 / TCL, 27 December 2026
- Physical Mi 8 on Android 15, phone APK 31. Confirmed USB ADB connection.
- Prowlarr search returns HTTP 200 with zero entries and subsequently marks all three sources unavailable. The diagnostic journal recorded 18 scoped checks with backoff; this does not imply 18 external requests.
- The local Prowlarr Events view supplied the original failure for each of the three configured sources: HttpRequestException wrapping SocketException errno 11, Resource temporarily unavailable, at System.Net.Dns.GetHostEntryOrAddressesCore. DNS lookup failed before TLS. This is evidence of resolution failure, not proof of ISP filtering specifically or confirmation that a different DNS resolver would solve it.
- Prowlarr also received a Cloudflare response for an unrelated metadata/background HTTP task. Do not conflate that with the indexer DNS errors.
- TCL version checked via the phone's existing ADB action: installed build 31. On reopening Cinema, TCL responded, profile revision 6 acknowledged, six selected extensions confirmed. This is connection/profile evidence, not proof of video playback.
- No router, Android DNS, source settings, protective source cooldown, or TV binding was intentionally changed during diagnostics.

## Implementation (not yet released)
- Separate local diagnostic reads one bounded warning page when a user explicitly checks a paused source; correlate recent error and uniquely verified source, emit only allowlisted category and action.
- Distinguish paused/skipped vs local search invocation, including pause expiry during diagnosis. Never make a search request from the diagnostic-only action.
- Simplify Cinema primary actions and update the selected TV card; reduce technical clutter. After the pause expires, an explicitly confirmed guided check may perform one authorized search when ordinary connection works, preserving server-side pause and existing scope checks.
- A confirmed DNS problem is presented as DNS, not as a need to run a TLS-control test.

## Acceptance
- JVM regression and fixture updates are in source. Exact integrated Android/Flutter and pinned real Prowlarr/TorrServer/TV emulator CI must pass before release.
- Physical external-source search, online video, P2P and 4K playback remain unverified; DNS diagnostics are not a fix for a provider or source-side restriction. No claim of a working beta.
