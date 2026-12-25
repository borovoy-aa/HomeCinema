# Guided setup / recovery — public-beta prototype

Scope: existing Android app, no additional wizard, launcher, root, service or permission. Current empty install screen guided discovery, but first server readiness was not a clear prerequisite. Confirmed TV/profile led to extensions even when both source routes were unconfigured. This candidate adds:

- A first-run card with one recommended next action, driven by the real fresh state; find-TV and manual-IP remain accessible.
- Optional **Путь к просмотру** on the TV page. It shows the local server, saved versus recently responding TV, current profile receipt, configured source API route, and a separate unverified playback row. It is not a persistent onboarding flag: it remains useful during recovery, and existing users need not open it.
- For confirmed TV/profile, when no source route is ready, the primary action opens source settings; extensions remain available. If the current profile reports an application error, the primary action opens its extension settings. Neither path modifies anything until a user explicitly chooses an action there.
- The guide reuses the existing client/version/repair/refresh actions. Before invoking the selected action, the dashboard verifies that the selected TV, next stage and action label still match the snapshot. No automatic scans, service starts or permissions.
- Online API readiness or enabled search indexers plus responding Prowlarr/TorrServer count as local route configuration only, not a film or remote indexer test. Playback remains marked unverified. Uses existing periodic state snapshot; no new polling. Stale ACK/connection cannot turn rows green.

Pure Dart state reducer and small widget; no native/runtime protocol changes, no new background tasks. Dynamic status is projected in O(1) from existing state and the selected TV. Rust/JNI is not useful for this presentation-only calculation.

Acceptance: unit coverage for unknown and stale state, waiting server, saved TV, profile, zero/unknown sources, independent routes; actual dashboard widget flow on narrow screens; full Android CI. Physical setup on Mi8/TCL remains unverified. QR pairing and alternative TV enrollment protocols intentionally not included.
