# L07 / P1 — recovery after metadata ADD refusal

**Baseline confirmed**: product source `3b6f77a592c7ab371701c1224099471164049c53`; remote test-only SHA `fda556251aaec81c1e4f532c7c5ca12e5b3bfa0e`, its tree equals local `cd88f77962db2687de14b62168fc6d366ad8a738` (`82b34750344de6be5ae08a410206c9fc8c483d28`), remote product diff zero. [Dedicated expected-RED workflow](https://github.com/borovoy-aa/HomeCinema/actions/runs/53122517031): real phone and TV release Java compilation, [Gateway job](https://github.com/borovoy-aa/HomeCinema/actions/runs/53122517031/job/164500805965) exactly 1 red + five green controls. [Pinned real TorrServer daemon job](https://github.com/borovoy-aa/HomeCinema/actions/runs/53122517031/job/164500806164): authenticated valid absent hash `404` + zero-length body, zero ADD. Green workflow status means expected defect evidence only.

## Root cause and minimal fix

`Hub.API.torrentMetadata` marks an exact selection before ADD, but any failing ADD leaves selected hash unavailable and all repeated confirmations can only query it. First explicit ADD may succeed despite lost response; blindly clearing the selection and resending ADD would introduce duplicate mutations. Only `TorrentLocalApi.MissingTorrent` (direct owned authenticated `/torrents` POST **action=get** with exact hash, HTTP 404 and provably empty body in a current allowed operation) proves missing. Other 404 bodies, ADD404, transport, 401/403/429/503 and timeout are not evidence. No retries on such conditions; refresh stays read-only.

`Hub` now allows at most one explicit ADD after freshly verified absence, with exact selection/scope/epoch/key/permission/server recheck before connecting and writing, and rechecks result before publication. Keeps original canonical magnet and trackers, never persists to DB. Gate is an AtomicBoolean for one in-flight metadata action, not a blocking UI lock. Exact regenerated candidate object within the same active lease/result ID/hash/magnet/title/size is rebound to its previous read-only selection (no new initial ADD); nonidentical or stale scope remains refused. Snapshot cleared only for matching missing selection; actual playback remains under existing independent authorization. No new timer, automatic retry or search rerun. Actual real local fixture now also checks typed missing before explicit add and unchanged original tracker/metadata/bytes chain thereafter.

## Evidence comparison

| Condition | Baseline full Hub RED | Local after-fix narrow proof |
|---|---|---|
| First ADD 503 pre-commit, read-only refresh missing, explicit repeat | `metadata_error` throughout; wire `[add,get,get]`, ADD count 1 (FAIL) | `metadata_error, metadata_error, files_ready`; wire `[add,get,get,add]`, ADD 2 total (one retry only after empty404) |
| ADD committed but ACK lost | read/retry ready; wire `[add,get,get]` PASS | unchanged, ADD count 1 PASS |
| 401/503/nonempty 404/transport lost on read | no additional ADD (4 PASS) | unchanged, plus 403/429/timeout all no additional ADD (7 controls) |
| Epoch/auth/service invalidated during missing proof | new tests | stale/metadata_error/torrent_unready, one ADD before revoke, no further mutation (3 PASS) |
| Concurrent initial and recovery confirmations | new tests | duplicate `busy` before wire; one initial ADD or one recovery ADD (2 PASS) |
| Same-ID canonical equivalent projection rebuilt | new regression caught during patch (`stale` read/retry) | both known reads ready, no duplicate; ADD 1, GET 2 (PASS) |

Actual host `FunctionalEdge` new typed absence test failed as expected before change (`trusted empty 404 was not classified`), then **36/36 local observations PASS** under JRE21 (not Android). Previous nearby `TorrentLocalApiTest`, `MediaRangeTest`, `PlaybackCommandStoreTest`, `OnlineOwnerSearchTest`, `OnlineRelayTest` all printed successful assertions. Full exact `Hub.API.torrentMetadata`/`TorrentSelection` source-slice with fixed admission and actual production `TorrentLocalApi`/loopback HTTP: **15/15 after**. This diagnostic is not full Hub green, not Prowlarr/TV physical confirmation. Final standard Android gate requires all 36+15 each of three inner passes; all prior gates remain. Real fixture tests typed missing with pinned binary and actual synthetic bytes; runtime result pending final CI.

Full integrated candidate cannot be declared ready until actual same-SHA CI, whole-project acceptance and required resource/UI proofs. No owner-signed publication or physical-device action authorised here.
