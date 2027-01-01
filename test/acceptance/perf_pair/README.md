# NODE01 paired comparison — no extra paid runner
Historical baseline A is ed25a7ed94cdb3316bea58381a53baca0677e0c6, final code B
must be the exact checked-out GitHub SHA. Include this test-only workflow in
the final immutable acceptance SHA. It runs once on an approved branch matching
test/node01-acceptance-soak-* or explicit workflow_dispatch(expected_sha=…).
It does NOT launch for main, ordinary working-branch changes, or red probes.
One ubuntu-24.04 runner; 30m job cap, 25m measurement/preparation cap. Do not
run other benchmark commands concurrently in this job. Setup and dependencies
are the same pinned versions as docs/PERFORMANCE.md; no Macro Runner, no uploads
from the paired experiment, no signatures or releases.

The current official CodSpeed comparison of A vs 3b6f77a is
https://app.codspeed.io/borovoy-aa/HomeCinema/runs/compare/6b3701ecef0423799b890292..6b3776785437090e1f30caef .
10 Rust scenarios unchanged; 7 apparent JVM regressions all affected by changed
CPU (Xeon 6975P-C → 8573C); no causal performance regression established.
Verified git diff between those commits: no changes in bench, native/metrics
or the six measured Java source files. At the final SHA, run the existing
ordinary NODE01 performance workflow and use **CodSpeed list_runs/get_run/
compare_runs** on the exact final commit and the above baseline run. Retain all
17 official values, profile issues and environment mismatches, inspect changed
functions and allocation breakdown via official tools. Do not compare old main
or PR #4. The paired job controls CPU identity for the supplemental comparison,
but shared VM neighbors, caches, GC, OS remain possible sources of variance.
No significance claims based on two run medians.

Pinned source evidence (official providers):
- https://github.com/CodSpeedHQ/action/blob/01e9a8a1ba73bc29137fe35fcee980e6c565fe16/.codspeed-runner-version
  points to CLI 5.8.3, the same version as docs/PERFORMANCE.md; corresponding
  action installer SHA file pins 4caae47433db30b62081e63f792d2749eec935b06b5b5f5ce1727f4bb062a35d.
- https://github.com/CodSpeedHQ/codspeed/blob/v5.8.3/src/cli/shared.rs
  declares --profile-folder and hidden --skip-upload for diagnostics.
- https://github.com/CodSpeedHQ/codspeed-jvm/blob/af05f6f316a9f520ef3d7f57bee4438ce30c6191/jmh-fork/jmh-core/src/main/java/io/codspeed/result/CodSpeedResultCollector.java
  writes a PID-specific JSON profile from instrumented run result.
  Its sibling WalltimeBenchmark.java stores summary (round count,
  min/max/mean/stdev and quartiles) but NOT individually addressable round
  durations. No p95/p99 can be reconstructed; report only actual min, median
  and quartiles. The official CodSpeed walltime headline is minSeconds;
  the paired report preserves minimum and median for every run separately.
- The CLI's profile folder is user-selected and archived raw. If skip-upload
  fails, leaves no profile, or the seven pinned URIs/JSON schema are missing,
  report partial/unverified. No fallback to uninstrumented gradle jmh timings.

The A/B source trees are separate, with explicit git and content SHA256 manifests
for all benchmark files, native and six measured Java files. Bench tree drift
blocks a matched comparison. Rust instrumentation uses the exact pinned
codspeed-bencher-compat 6.2.0 build and local CLI for simulation and memory, A/B.
The same native .so is compiled per SHA; JMH fixture setup itself checks
Java/JNI output equality for both metadata sizes. No standalone measurements
are promoted to performance evidence. Walltime uses ABBA, same JMH config
and full warmup per execution, one benchmark process at a time. Each case must
have seven distinct matched URI results and successful exit. The order and
timestamps are preserved. Report absolute values in ns (or explicit µs/ms
conversion), relative deltas, and each sequence's paired deltas. Compare raw
Rust profile artifacts only via supported semantic tooling; the paired job
does not invent CPU time or allocation metrics by parsing undocumented files.
Use official CodSpeed plugin metrics for the five simulation and five memory
cases. No result or physical Mi8/TCL performance measured here yet.

Local reproduction after installation of same Rust/JDK/Gradle/CodSpeed:
  git worktree add --detach /tmp/node01-perf-A ed25a7e...
  bash test/acceptance/perf_pair/run.sh /tmp/node01-perf-A "$PWD" "$(git rev-parse HEAD)" "$PWD/build/paired-performance"
  python3 -B test/acceptance/perf_pair/report.py build/paired-performance
Fresh output dir required. Missing privileges for eBPF or perf → recorded failure,
not converted into successful measurements. Artifact includes logs, raw profiles,
exact code and runtime hashes, environment and paired summary.
