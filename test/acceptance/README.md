# Test-only long acceptance harness
Run only after candidate source is frozen. Integrate the test harness before the
final SHA is selected; both code and tests are on that same immutable SHA.
Use workflow dispatch with expected_sha, or an approved matching test branch;
the checkout HEAD must equal the actual GitHub SHA.
The default workflow independently verifies both short smokes before full:
2 real provider searches with original tracker and actual GETs; 2 TV native
playback cycles with ≥5s position progression, 2 local reconnects and 10
production TvRemoteSession/CLI dispatches. Both write separate smoke evidence
and success markers. If either fails, neither hour-long phase is admitted.
For isolated manual smoke-only commands use the already booted, local-only
emulator with `python3 test/acceptance/tv_soak.py smoke` and the loopback
fixture wrapper `bash tools/real-prowlarr-fixture.sh ABS_EVIDENCE_DIR smoke`
(the directory must exist). The default CI also runs the existing real native
rate and pause/seek test. Smoke never satisfies the full evidence gate.

Scope:
- 100 sequential distinct local searches at 45s cadence, one persistent JVM,
  production ParserSearch and TorrentCandidates with real pinned Prowlarr; each
  query has a matching actual HTTP GET at a synthetic indexer, original magnet
  including tracker and distinct alternate hash selected through candidate ID.
  The existing real local TorrServer/libtorrent/full decoded reference-frame
  chain runs before this experiment. TorrServer is **not** active for the whole
  experiment; the long playback uses a separate pinned HTTPS phone fixture.
- 50 TV Debug APK MediaPlayer cycles (same app sources; not a signed APK), each
  actual first-frame event + 360p + media ranges + position advancement >=75s
  without seeking + terminal report + actual foreground exit. Real observed
  first-frame-to-progress wall interval >=74s and cumulative >=3600s; video
  105s. Errors fail, no hidden retries. One initial existing pinned native rate,
  playback pause/seek/resume test. No native 4K or physical 4K claim.
- 30 local ADB reverse route removals/restores, old production TvRemoteSession
  epoch rejected, next native playback proves fresh route. Not Wi-Fi reconnect,
  native phone TCP ADB or an actual router.
- 1000 numbered real CLI ADB keyevent dispatches through production
  TvRemoteSession, one command per accepted sequence, including six selected
  real visible focus samples; CLI command completion, not panel HTTP ACK or
  physical TCL latency. Focus dump time is an upper bound, not precise latency.
- Android emulator RAM requested 2048 MiB; image/API/ABI/MemTotal preserved.
  Raw dumpsys meminfo/cpuinfo/gfxinfo, disk usage, proc status/io/stat/fd, logs,
  partial operation traces. Native phone runtime and ARM64 JNI are not covered.
  For permission-denied/missing metrics mark unavailable. Separate search JVM
  and Prowlarr raw Linux RSS/PSS/threads/fds/io/stat. Do not equate host timings
  or Android AVD with real Mi8, TCL or real network provider.
- The full phases synchronize after preparation. Every real provider search
  begin/end and TV frame/position report has a host monotonic timestamp; 100
  mandatory operations are then followed, only if TV is still active, by
  up to 20 separately counted real supplementary local searches at the same
  cadence. Fail if TV hasn't finished by then. Setup+long phase is bounded by
  existing workflow caps. The gate checks no search gap >75s, no TV cycle gap
  >90s, exact raw operation IDs, and both actual wall overlap and conservative
  cumulative position-confirmed TV overlap with the sustained local workload
  ≥3600s. Idle pacing is not itself active progress. This is not a continuous
  hour of decoded frames nor a continuous hour of overlapping search RPCs.

Existing four standard CI and their 3× acceptance remain independent; this
experiment is one extra test-only job (120 minute cap, long step 98m). Artifacts
upload on partial failure, with SHA256 and raw output. No signing/release.
All runtime media is generated locally, no audio, tests bind loopback-only
network namespaces with no default route; download of build tools and pinned
dependencies is before isolated runtime. No external service stress.

Host preflight is required (KVM, SDK packages and exact AVD). ARM64 phone APK
is not attempted on x86; phone runtime stays gray until compatible ARM Android
is actually available. Search and remote samples produce nearest-rank p50/p95
and p99 only with enough observations; playback 50 cannot provide a reliable
p99. Resource samples are timestamped, not arbitrary synthetic numbers.
