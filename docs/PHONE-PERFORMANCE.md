# NODE01 phone performance: safe measured first pass (alpha.13)

Objective: keep the existing foreground server responsive on an older Android
phone (Mi 8), while reducing work unrelated to search/playback, not hiding
errors, and without terminating user-selected modules.

Audit basis: Android's [memory guidance](https://developer.android.com/topic/performance/memory/manage-app-memory),
[foreground work versus wake locks](https://developer.android.com/blog/posts/battery-technical-quality-enforcement-is-here-how-to-optimize-common-wake-lock-use-cases)
and [Flutter's performance guidance](https://docs.flutter.dev/perf/best-practices).
These recommend reducing unnecessary allocations/rebuilds, releasing idle
resources, and limiting explicit power retention to actual user-visible work.
We use them to choose changes; they are not measurements of NODE01.

## 1. Background server: avoid parsing large plugin profiles for each TV poll

Previously Hub created a full JSONObject with all extension source strings and
arrays at *every* authorized profile/ACK/search/online request. Phone status
also reparsed it for each linked TV; browser status reparsed it once each poll.
Most requests actually need only the revision and managed-parser flag.

A single bounded, synchronized immutable header cache uses the exact raw
preferences value (not revision alone). A weak reference to the existing string
means a replaced profile can be reclaimed; no projected JSONObject or duplicated
extension tree is retained. Cache invalidates on any actual content change,
including same-revision edits. Malformed values are rejected without repeatedly
parsing the same malformed text. Large unusual values bypass caching, not the
existing request validation. A changed profile still uses a fresh local JSON tree
and per-TV ProfileProjection; another TV's overrides/keys never share mutable
state. Do not cache readiness, authentication or response results: service flags
are measured as previously, and every request retains the existing auth gates.

Deterministic protocol proof uses an actual locally pinned HTTPS Hub/Link
with a synthetic 48 KiB extension. After warming the saved profile, **40 actual
authenticated unchanged profile/ACK requests cause zero header parses and zero
full-profile parses**, versus one full parse per request in old code. Same-revision
managed-parser change is seen immediately; malformed profile fails closed.
Existing two-TV override isolation, online/auth/search/revision checks remain.

## 2. Foreground UI: no redraw for identical or hidden telemetry

MethodChannel reconstructs nested Maps/Lists every call. Previously shallow
equality treated those identities as changes; a saved TV link map could rebuild
the entire dashboard every 15 seconds even when its displayed state was unchanged.
Use value equality and coarse evidence age buckets with the existing 60/120/150s
boundaries. Health and Wi-Fi telemetry that only render on the monitor/settings
is kept current but does not redraw unrelated tabs. Visible readiness, connection,
file progress, operation states and unknown/error transitions still trigger
updates. Only known hidden fields are excluded, not a broad state suppression.

One refresh in flight and one coalesced trailing request for a real action,
navigation or resume. Periodic ticks do not queue behind the worker. When
backgrounded, the UI timer remains canceled, in-flight results cannot update
the visible snapshot, and resuming requests fresh data. Metrics are only
requested on existing metric screens; late results cannot draw a hidden
screen. No new animation, polling or background isolate.

Ordinary resume no longer forces a local Prowlarr source inventory request:
native one-shot gate is set only by the existing successful external parser
launch (including other screens that launch it), consumed on return, reset on
failure. Explicit source refresh remains available; the running parser's own
existing 45-second indexer check and startup policy remain unchanged.
One-shot check false returns without a second state refresh.

Proof: synthetic 100 stable visible status snapshots with changed nested object
identity and hidden telemetry yield zero visible-change decisions; actual
Flutter dashboard fixture compares rendered widget identity across an idle
poll, then verifies a changed service state rebuilds, and there are no phone
polls while paused. Real action/source gates and 150-second age transitions
remain tested.

## 3. Reclaim inactive Activity worker threads

Three existing serial lanes (commands, metrics, report) previously used
newSingleThreadExecutor, which kept their threads waiting for the lifetime of
the Activity after first use. Same queues/ordering and shutdown semantics,
now 20-second idle worker timeout and fresh thread on demand. No active command
is interrupted merely because its activity is in background; no new worker
or periodic task. Other existing network/media/remote executors already allow
idle timeout. Hub supervisor, daemon lifetimes, active file transfers and ADB
command semantics are unchanged. JVM test proves serial ordering, idle pool
size zero and restart on next task, using shorter test-only timeout. It also
checks 40 ordinary source-return checks -> zero actual parser inventory requests.

## Intentionally unchanged / next measured work

- No manual partial CPU wake lock was found in the audited phone code. Existing
  explicit OLED window keep-screen flag is only for foreground use and restores
  prior screen attributes on pause; NSD multicast acquisition is bounded to
  the actual discovery operation. Do not introduce a global wake lock.
- Hub already serializes supervisor work; keep its existing 8-second health
  and 48-second background metric cadence rather than delay network recovery
  or alter active media. Existing Rust process/CPU/RSS sampler and bounded
  journals remain. Java profile handling here avoids unnecessary JNI copies.
- Release already uses Flutter AOT, ARM64 native assets, no new dependency.
  Android R8 shrinking is currently off; enabling it blindly would risk
  Flutter/generated/JNI/reflective entrypoints and packaging. A separate
  candidate must prove keep rules, signed release functionality and actual
  APK/RSS improvement first. Long inventory lists already use caps; deeper
  lazy-list splitting/rebuild boundaries should follow DevTools/Perfetto
  traces, not cosmetic rewrites of the whole screen.
- No forced deactivation of phone apps, no router, VPN, DNS or source
  configuration changes, no permission/root change, no reduced playback
  throughput assumption.

**Physical gate**: same Mi 8, same Wi-Fi and battery conditions; compare release
build idle and active CPU/RSS/temperature/wake and responsiveness over >=60 min
screen off and open, search, playback, file transfers, controller and service
recovery. Fixture counts above show work eliminated but are not percentage
battery savings, FPS, RAM savings or physical ISP performance.
