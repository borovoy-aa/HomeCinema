# Review 36 — P0 candidate (build 37)

Base: 774a9ae95f3f2eb9caeb851db19bebfe2554bdc2. The independent technical
specification is the roadmap, not a proof of provider access. This candidate
does not modify the device DNS, global proxy, indexer routes or trust settings.

## P0 changes
- Draft Test preserves bounded categories from the pinned local API, with
  local HTTP status distinct from a status reported in a known validation
  template. Unknown, stale, malformed, oversized and conflicting data remain
  unconfirmed. No Save or repeated Test. The catalog displays the active
  operation, then an explicit optional DNS-only comparison.
- DNS comparison resolves one confirmed catalog origin using the current
  Android Network and guest BusyBox; no HTTP, alternate resolver, proxy
  activation or search. Source and network are revalidated before and after;
  guest resolver file must exactly match the current permitted policy and
  revision. Raw addresses are short-lived in-memory comparison data and do
  not cross the UI or journal. A BusyBox observation is not the .NET resolver.
- Explicit inventory distinguishes NODE01 tags from the global Prowlarr
  proxy-enabled flag (the official local host config endpoint). Only a
  strict Boolean is reported, not credentials or host fields. Unknown
  remains unknown. No extra external I/O or periodic polling. The profile
  count is capacity, not a count of working sources. Pause freshness and
  local dispatch are displayed separately from remote evidence.
- Matched log evidence attributes an operation, not a confirmed socket
  endpoint; the role remains unknown. An ordinary route has no NODE01
  profile and is not proof of a direct internet path.

## Tests and open acceptance
SourceSetupTest checks local HTTP codes, bounded validation templates, DNS
reason, stale and malformed data, no Save/retry. GuestDnsPlanTest checks
resolver-file policy and categorical A/AAAA comparisons. ScopedMultiRouteTest
checks the three-state local host proxy read, zero assigned profiles,
unknown response, no changes or external search; ScopedProxyRouteTest and
ProwlarrFailureEvidenceTest check regression and unconfirmed external role.
Flutter tests exercise saved and unsaved explicit DNS diagnostics.
RealProwlarrFixture asserts the actual pinned host config flag.

These are targeted P0 changes. Integrated CI and physical acceptance remain
open until verified. P0 does not prove a successful query at the owner's
provider; use an authorized test source with known data and respect cooldowns.
The actual .NET DNS observation, P1 route chooser and P2P/online physical
acceptance, P2 local system / root routing studies remain separate work.
