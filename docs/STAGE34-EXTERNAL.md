# Stage 34 — ordinary authorized media search (candidate)

The owner chooses a TV and explicitly submits a query. Search candidates are scoped to that TV's binding, network epoch, client generation and a two-minute lease. The UI receives an opaque result ID, display name, source name and available public size/seed count only. No search is started when opening the page or typing.

The owner separately confirms fetching torrent metadata. The pinned TorrServer MatriX.152 API is called at the owned local endpoint with `action:add`, `save_to_db:false`. Repeat metadata checks use `action:get`; selecting one video uses the exact positive file index returned by the server. After a separate playback confirmation, the existing authenticated TV command and byte-range channel carries the selected content. A legacy TV without the new capability is asked to update. No external source list is added, and no public proxy or media account is provisioned.

The adapter checks exact ranges, length, local authentication, stale scope and revocation; no magnet or key is rendered, sent to TV, or intentionally logged. The source leg is not measured by the local range meter. Search success is not evidence of bytes or decoded frames.

Local synthetic loopback JVM source-launcher: passed (generation, duplicate, wrong TV, opaque result, exact metadata and range, malformed range, revoked access). Flutter widget/Android/TV CI and real authorized torrent transfer: pending. Ordinary external online playback and physical Mi8/TCL/provider checks: pending. This is not a beta readiness claim.
