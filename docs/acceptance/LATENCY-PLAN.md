# NODE01 — оптимизация задержек: план и единая матрица

> Регламент: AGENTS.md. Использовать Superpowers systematic-debugging, TDD, requesting/receiving-code-review, verification-before-completion. Три независимых домена и отдельный CodSpeed, встроенные Astra 6.2. Никаких Work/Codex/Astra 6.3, изменения main, подписи или релиза.

A = 6f7a59b3ab1a161266c6886a45f1c08f8800a3a6 (прошёл полную приёмку).
B = bf8ff98972111dbf9a067d75a2721cecb2d533e1, прямой потомок A (1 коммит, 10 файлов). Рабочая ветка fix/node01-build32-physical-recovery на момент старта = A. C фиксируется только после RED→GREEN + независимой проверки. Перед интеграцией проверить HEAD и merge base, не перезаписывать поздние изменения. Документационная ветка не является продуктовым SHA.

## Входные факты
В независимом TV job 164545090098 (run 53136708753) 3 попарных нативных first-frame измерения A [1097,865,1079] мс B [361,877,1065], окна navigation 4–8 валидных UI-кадров на запуск. B один из трёх раз медленнее. Никаких устойчивых p95/p99 из этой выборки. В A soak 1103/1488 janky UI frames (software AVD, составная нагрузка, не video frames). Контракты предыдущей приёмки в docs/acceptance/MATRIX.md, API-COMPATIBILITY.md, отчёт 8e11a07613bea01c4494f0d23213025f104e7f31.

## Матрица исполнения
| ID | Область и метод | Критерий / доказательства | Владелец |
|---|---|---|---|
| V1 | exact APK A/B/C, pinned SDK, AVD TV API34 2 GB, одинаковая конфигурация, interleaved Latin order; 30 process-cold launch каждой версии, warm отдельно | am start -W и приложение реально foreground, стадии start/first UI/first video, manifest SHA/version/ABI/env и сырые timestamp | TV |
| V2 | 50 playback start/stop каждой версии; одинаковые разрешённые synthetic clips 360/720/1080/4К, фиксированные честные доли, unsupported codec отдельно | HTTPS/range/first bytes, MediaPlayer callback, проверенный цветной frame/position, pause/seek/resume/recovery/terminal/release; no false ACK proof | TV |
| V3 | gfxinfo framestats, Perfetto/FrameTimeline, SurfaceFlinger, sched/GC, SurfaceView, MediaPlayer, CPU | split main/RenderThread/GPU/first creation/network/cold vs warm, frame counts and trace; actual UI vs SurfaceView video separated; trace only supported sources, missing explicit | TV |
| R1 | 1000 commands each A/B/C, real ADB, sequence and timing, queue/cold handshake/warm/ACK/visible focus/frame | p50/p95/p99/max/n/errors; 0 repeated uncertain actions; not equate ACK to visible; rapid/hold/switch/drop/background targets | Remote |
| R2 | 30 reconnect per SHA, targeted cancellation RED/green, lost ACK | Late connect cleanup, single press with exact scoped target, no blind retry; physical Wi-Fi distinct from AVD | Remote |
| P1 | Flutter widget rebuild counters, lifecycle/visible screens, timer, RPC, JSON/settings/log/JNI; Context7 pinned docs | RED only if unnecessary work proven, no stale/health regressions. ARM64 4GB & screen-off CPU unavailable until compatible hardware; do not claim host as phone | Phone |
| P2 | Real local pinned Prowlarr/.NET and existing SearchSoak, paired same runner 100 results each SHA, raw requests; separate Real TorrServer & HLS | Original trackers, hash/candidate IDs, actual useful bytes and decoded frame, DNS A/NXDOMAIN, empty/error/Retry-After, source selection unchanged | Phone/server |
| C1 | CodSpeed existing 17 same modes, base run ed25a7e / 6b3701ecef0423799b890292; A official 6b377c4fa1241ae3c1dacf16; B/C same runner | 5 CPU +5 heap+7 JMH, source and deps hash, 3-way alternating order, raw samples/profiles. If unsupported memory capability mark unavailable; no inference from old PR4/main. Exact C official run | CodSpeed |
| Q1 | Direct RED baseline → minimal fix → same tests green, bounded review | Each confirmed product change linked to repro and regression; no speculative redesign or Rust migration | All/root |
| Q2 | Final 3 full waves on unchanged C | Android, Real Prowlarr/DNS, Real TorrServer, TV Emulator all success on identical SHA; preserve F1–F4, original trackers, 18/7/12/660/73 incl prior gates; don't replace with A/B results | Root |
| Q3 | Final C 60+ min active soak, concurrent 100 search/50 playback/30 reconnect/1000 remote | Actual overlap and position, resource curves/CPU/FD, stalls/errors/ANR, keep raw partial on failure; no external service load | Root |
| Q4 | Final report | Exact A/B/C, samples/quantiles/max/error/distribution/CI links, traces and archive, rejected optimizations, physical pilot and GO conditions; no release/sign/main | Root |

## Methodology and targets
Separate instrumentation overhead from measurements, same AVD image/RAM/ABI/GPU, cold process vs warm vs device cold boot, same synthetic material/bitrate and order, preserve failure counts and no silent retries/success replacements. ADB CLI ACK is NOT complete phone-to-TV latency. FrameTimeline may not support SurfaceView, use actual synthetic color region or decoded reference and distinguish observation upper bound. On n<100 decline p99 or mark estimator instability. For external service no traffic. No claim physical Mi8 or TCL from host/AVD. Targets for physical pilot: warm remote p95 ≤150ms, p99 ≤250ms; local first displayed frame p95≤1.5s; warmed jank <5%; repeated commands/lost confirmed operations/ANR/crashes/confirmed resource leaks zero. Failure explained without changing thresholds. No code rewrite without measured effect; preserve legacy Java fallback and data.

## Review focus
- canceled handshake after old lease replaced, connect completes late, uncertain press: no stale action or double action;
- hidden player control timer while D-pad input/seek/pause and large font: preserve visible focus, navigation and accessible status;
- partial network/source error vs correct empty, duplicate IDs/different trackers, Retry-After: previous functional guards exact;
- warm repeated files update should not rerender identical UI but never suppress changed/error or restart;
- actual video/webview/decoder lifecycle during stop/restart, no leaked resources; ambiguous AVD GPU failure distinguished from product.

Run bounded preflight first, independent executor test branches do not alter primary. After C freeze, do not modify product from noise; preserve raw and rerun only explained failures. Existing full acceptance prior archive preserved separately.