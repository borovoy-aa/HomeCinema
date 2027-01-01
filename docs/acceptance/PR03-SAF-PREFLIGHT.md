# PR-03: независимый локальный файл на Android TV — лабораторная приёмка

**Решение: технический кандидат для дальнейшей интеграции, НЕ релиз и НЕ итоговый GO.** Рабочая ветка продукта, main, ключи и физические устройства не изменялись. Все проверки выполнены на изолированных стендах, синтетический ролик без аудио. Не запрашивать физические тесты до общей приёмки.

- База D (точная): `0fb5028c8dd58440d74adbedc75b12876eba23a5`.
- Первоначальный UX / receiver: `8d17768c491b98f761088a89ff5ff4b7473ac766`, routed widgets `0843799e3448d03616ddb9cfe521383f3f0e4a9c`.
- Выбранный persisted SAF video: `267862d3ced9f750b6d1be2c797aa1b1e85081a3`.
- Раздельная отмена legacy receipt/SAF: `b1e2c32adb8019932bb8031bd0c10f04446b733a`.
- Реальный Android SAF→TV E2E: test-only `97cb93eca56675c6203c10148dc8f26e8db69e09` (все production blobs равны b1e2c32, добавлены лишь 3 fixture/workflow файла; test APK временно получил fixture Activity и x86_64 ABI).
- Финальный продуктовый набор для ревью: `ea8229e2517604b0ae50e80a8f18e1e1db53c58a` в lab/node01-toolkit-pr03-saf-status. От b1e2c32 только TvFileShare (статус, +35/-14), TvFiles (два текста, +2/-2), два теста и lab workflow. E2E не переносится формально на этот SHA; изменённая часть подтверждена отдельно.

## Что реализовано

Вход из «Личных медиа»: явный выбор локальной папки Android DocumentsUI, только прямой разрешённый видеодокумент в текущем результате сканирования, размер и отдельные действия «Смотреть с телефона» / «Сохранить на ТВ». Никакого произвольного пути, URI, provider URL или файлового доступа со стороны ТВ. После нажатия «Сохранить на ТВ» запрашивается телефонное подтверждение, метод принимает только выбранный TV ID, revision, index и confirmed. Действующий Hub проверяет выбранный сохранённый ТВ, gateway/key, deviceScope и network epoch; смена scope/ключа прекращает разрешение. TV Files показывает фактическую доступную ёмкость с резервом до подтверждения.

Реализован отдельный CopyFile через уже используемый PersonalMediaLibrary.PlaybackFile. Проверяется persisted read grant, поколение разрешения, тип, фиксированная длина открытого FD, наличие и метаданные документа. Проверка metadata не заменяется наличием открытого FD. Открытый FD повторно проверяется при чтении; возможный внешний отзыв выявляется ограниченной периодической проверкой 250 мс и перед подтверждением хеша. Передача без промежуточного телефонного файла, через существующий односотовый TvFileShare/Hub.API/TvFileInbox/Link, pinned HTTPS, одноразовый ticket, TTL, текущие ограничения 8 GiB/32 KiB блок, заголовок формата, совпадение SHA-256 и длины, атомарный приемник, reserve 512 MiB, очистка partial и отказ в перезаписи. Новый listener, сервис, polling timer и wake lock не добавлены. Явная отмена остаётся общей; удаление полученного NODE Drop receipt отменяет лишь receipt, отзыв SAF папки лишь SAF. После успешного сохранения и открытия локальной копии телефон не требуется; отзыв ссылки не удаляет существующую копию.

Панель статуса ранее выполняла синхронный Binder-equivalent вызов на platform main thread: MethodChannel state → MainActivity.state → Hub.tvFileInfo → synchronized info → expire → current.fresh (route stamp, persisted grant, getType, metadata query). Обычная частота 15 с (1 с при adbInstalling) и дополнительные ручные refresh, т.е. до 20 обращений за 5 минут ожидающего предложения, либо до 300 при 1 с. При active BODY monitor удерживался периодической проверкой provider и мог заблокировать info. Исправлено: volatile immutable проекция последнего состояния, target и монотонный срок; info без source/provider, без transfer monitor, pending не является подтверждением доступности. При внешнем отзыве в ожидающем offer фактическая проверка выполняется при следующем offer/open, а не из UI; explicit revoke публикует реальный cancel. При передаче проверки body/watch и verify сохранены. Истечение видно без I/O, а network action всё равно проверяет реальный срок и доступ до выдачи байтов. Не заявлять измеренную задержку UI всего приложения: fixture доказал локальную причину и устранение этой причины. Синхронный explicit cancel при потенциально блокированном provider остаётся отдельным риском измерения, не изменён в этой задаче.

## Доказательства и CI

| Проверка / точная ревизия | Результат |
|---|---|
| D-compatible receipt `8d17768` [run 53206792958](https://github.com/borovoy-aa/HomeCinema/actions/runs/53206792958) | Real wire/cancel boundaries PASS; actual TV 4/4 stores, 8/8 offline 1080p opens after restart/reboot, zero additional reachable-offline GETs; analyzer job RED solely because lab initially made existing informational diagnostics fatal. |
| Routed widget `0843799e` [run 53207481689](https://github.com/borovoy-aa/HomeCinema/actions/runs/53207481689) | 58/58 D0 and 58/58 D1; prior seven obsolete D1 top-level button locators reproduced, navigated actual Details → Connection, old assertions retained. |
| SAF action RED `ba9b7e4` [run 53208231615](https://github.com/borovoy-aa/HomeCinema/actions/runs/53208231615) | 2 actual widget failures: missing «Сохранить на ТВ» at 360dp, 1.0x/1.3x. |
| Scoped source RED `654c26c` [run 53208766953](https://github.com/borovoy-aa/HomeCinema/actions/runs/53208766953) | Runtime AssertionError: TvFileShare only accepts File receipts. |
| SAF initial GREEN `267862d` [run 53209245693](https://github.com/borovoy-aa/HomeCinema/actions/runs/53209245693) | Source contract PASS; Flutter 9/9 each D0 and D1 incl both REDs, analyzer standard passed (126 existing info); Android compile and real prior 70 MiB pinned TLS PASS; cancellation at 0%, ~50% (4,210,688 B), after verify before commit PASS. |
| Cancel scope RED `7826ceb` [run 53210322112](https://github.com/borovoy-aa/HomeCinema/actions/runs/53210322112), GREEN `b1e2c32` [run 53210458537](https://github.com/borovoy-aa/HomeCinema/actions/runs/53210458537) | Before: missing receipt-scoped cancel; after: active/offer both kinds independent, global cancel retained. |
| Android SAF E2E setup `2398ab2` [53210057250](https://github.com/borovoy-aa/HomeCinema/actions/runs/53210057250) | RED test-only Java shadowed variable; no device test. |
| Android SAF E2E setup `1141309` [53210696645](https://github.com/borovoy-aa/HomeCinema/actions/runs/53210696645) | Android APKs and two guest boots/installations PASS; test not started due missing ffmpeg executable. |
| Android SAF E2E `97cb93e` [run 53211463460](https://github.com/borovoy-aa/HomeCinema/actions/runs/53211463460), job 164781049341 | PASS. ffmpeg 6.1.1-3ubuntu5 explicitly verified. See artifact below. |
| Status / prompts RED `e0c770f` [run 53212949787](https://github.com/borovoy-aa/HomeCinema/actions/runs/53212949787) | 20 provider + 20 route callbacks in 20 state polls; active provider holds status monitor over 250 ms, expired poll still calls provider once; both empty TV prompts mention only NODE Drop. |
| Incremental `674d674` [53213376067](https://github.com/borovoy-aa/HomeCinema/actions/runs/53213376067) | JVM source/cancel/status GREEN (0 callbacks, 0 ms measured), static phrase RED for grammatical «Личных медиа» rather than exact section title. |
| Incremental `7a94c32` [53213521495](https://github.com/borovoy-aa/HomeCinema/actions/runs/53213521495) | TV prompt text GREEN; added test tail failed Java effectively-final compilation (test only). |
| Final `ea8229e` [run 53213736590](https://github.com/borovoy-aa/HomeCinema/actions/runs/53213736590), job 164788287336 | All JVM source/cancel/status contracts PASS, including actual terminal snapshot transitions, verify timeout, zero provider/route calls on 20 status polls and no lock wait, text-only TV hints PASS. Also independently compiled/run in Dot cloud using the installed Java 21 jdk.compiler module once the test-local variable was fixed. |

### Actual Android SAF E2E proof

Two disposable Android API34 VMs, isolated host namespace with only loopback. x86_64 phone harness and x86 2GiB TV, 1280×720 UI font 1.3. First real DocumentsUI persisted read grant, actual OS grant release during local phone descriptor read → revoked; repeated system picker and real persisted grant. Existing streaming descriptor opens actual video header. Stale revision/foreign entry ID denied. Actual source via production TvFileShare + Hub.API pinned TLS to actual TV Link and Files/D-pad confirmation. Receiver stores **4,980,381 bytes**, source and TV file SHA-256 `9afd4f24c18fdc242ee5dffd18c736727880202f22821c6a51db9f9b54d0821c`. After successful transfer, separate local read with actual open SAF FD, real source deletion from disposable phone, provider confirms missing source and read fails; folder forgotten. Server stopped, phone emulator shut down, ADB forward and reverse absent. TV process restart and actual reboot (different boot ID), both real decoded red/blue/yellow 1080p frames, timeline advancement, pause/seek and completion; stored file digest identical after each. The synthetic clip is H.264 silent 1920×1080 15fps, 40s. Actual owner Hub.offerPersonalFile / method channel route is compiled, UI payload and scopes unit-tested, but fixture intentionally starts the existing Hub.API directly with a test binding (does not start phone production media server/Flutter). Actual provider checks on phone and TV wire tested together, full owner UX on a real device not established. Actual zero/50/precommit wire cancellation/disk limits previously tested on receipt path sharing the same receiver; do not claim every negative scenario repeated across two guests.

Artifact: [NODE01-PR03-real-SAF](https://github.com/borovoy-aa/HomeCinema/actions/runs/53211463460/artifacts/18429624630) 72,010 B. SHA-256 `59bf755bafd2aa30fab77926d9ca1759a79d8dc34272c19f63f90b4b4219488b` verified independently by downloading to Dot cloud (matches GitHub), ZIP CRC all 8 entries OK. proof.json result PASS, exact 97cb93e. Test APK SHA256: phone `438e18a66a6c33a9fffaae0cf28f693330dfa22896c8b06e130fd1e2e4d80049`, TV `8717eb0ddff50cccb3c9a43f58229e826b6e140f03c0b304516a952b06edae66`, TV fixture `ea3d0582fa249c40c87f775aaae4335ca5a0ee3ba109b57e859ab170dcef303e`. Debug test APKs only, not owner-signed release.

## Измерения и допуски

Bounded same-guest comparison of actual in-process source + offer + body + hashing + verify, identical 4,980,381 bytes; receipt baseline from private regular File and SAF from Android external-storage provider, alternating sequence A B B A A B. Not a Wi-Fi throughput benchmark, not cold/app startup, n=3 each. Source modes differ; **D0 flag does not disable PR03**, so not an equivalent D0/U regression comparison.

| Metric | Receipt | SAF |
|---|---:|---:|
| Wall time (ms), all 3 | 82.9466 / 31.7798 / 38.2042 | 986.1166 / 370.1827 / 253.6809 |
| median (ms) | 38.2042 | 370.1827 |
| approximate median throughput (MiB/s) | 124.3 | 12.8 |
| Sampled PSS KiB (not peak), all 3 | 43099 / 43537 / 43701 | 46287 / 43373 / 44126 |
| median PSS / difference | 43537 | 44126 (+589 KiB = 0.575 MiB) |

SAF elapsed median ~9.69× receipt; expected different path requiring provider/descriptor/permission+metadata checks and emulated storage. Exact attribution of runtime overhead (FUSE vs Binder vs Java) was not measured; do not claim caused by a particular function, do not use Rust without profiling evidence. Lowest observed SAF throughput ≈4.82 MiB/s; this is offline copy, not streaming video bitrate. PSS ranges overlap, no stable peak or sustained RAM claim. Snapshot fix directly removes repeated provider calls measured separately: 20→0 provider callbacks, 20→0 route callbacks, expired poll 1→0; controlled active provider causes status ≥250 ms wait before, 0 observed ms after, not measured actual Android frame timing. New final SHA not re-run on two AVDs: only status projection and two hint literals changed, direct contracts executed.

TV local playback: first red upper bound including >400ms position and screenshot was 2,125 ms after process restart, 2,916 ms after reboot; sampled TV PSS 29,399 / 30,430 KiB. Not direct first-frame measurements and not p95. Preceding paired stock/copy-label receiver D/P test n=4 each: D restart/reboot 2,486/2,935 ms @1x, 1,957/2,216 ms @1.3x; P 2,234/2,180 and 2,076/2,863 ms. No robust noninferiority or speedup (directions differ, tiny samples). 

Original PR01/PR02 threshold interpretation:
- **YELLOW** Off/idle: inspection shows no new listener, background job, timer, wake lock. 10-minute actual traffic/idle comparison of integrated candidate not performed.
- **GRAY** After close ΔPSS ≤5 MiB at 2/10 min and 50-cycle resource stability not measured in this PR03 preflight.
- **GRAY** 15-min active playback ΔPSS ≤32 MiB / CPU ≤10% one core not tested; short PSS snapshots/transfer not replacement.
- **GRAY** p95 +5% / heavy frames +1 percentage point: no matched final integrated UI/player/remote traces; comparing new SAF to legacy receipt is different work, not acceptance; 1.5 s visible frame goal not established.
- **GRAY** Real Mi 8 → TCL 20/35/60 Mbit/s, jitter, 4K hardware, thermal and home network not evaluated.

No new Rust or JNI implementation/benchmarks; existing 17 CodSpeed measurements untouched. CodSpeed numerical baselines do not measure this Android provider path. Context7 Android DocumentsUI/ContentResolver docs confirm persisted URI may be lost when moved/deleted and getStatSize -1 if not a fixed file. Superpowers RED/green, diagnosis and verification used; Figma not required for these limited text/actions, no new external library. Existing Android/Flutter architecture/seven prior CI paths not weakened.

## Integration manifest (relative to exact D)

**Seven production files** (fetch exact content from `ea8229e2517604b0ae50e80a8f18e1e1db53c58a`, not overwrite later unrelated working branch changes; merge and test):
| Path | Git blob SHA |
|---|---|
| `android/app/src/main/java/dev/hck/homecinema/Hub.java` | `ed64f208b9764b62e04c9db56529d158b7a93dde` |
| `android/app/src/main/java/dev/hck/homecinema/MainActivity.java` | `49e27d61646a63bfdd95ff34531e63006620ae7c` |
| `android/app/src/main/java/dev/hck/homecinema/PersonalMediaLibrary.java` | `71de5da644bbe306dba042db72b0e9ae9b8a266e` |
| `android/app/src/main/java/dev/hck/homecinema/TvFileShare.java` | `8a7ae9bf75b5c1d4153a689e835822886afec2a4` |
| `lib/main.dart` | `6a353b40aefbb021aacd069377283381fb3217b5` |
| `lib/ui/personal_media.dart` | `0ae8dab4731f6bb078e659d54fb817642296140a` |
| `tv/src/main/java/dev/hck/tv/TvFiles.java` | `bbfbaa4400c61acf76513b81de8deb66682a6d42` |

**Permanent focused test candidates** (register with existing mandatory CI, do not use branch-specific workflow filters):
| Path | Git blob SHA |
|---|---|
| `test/Pr03CopyCancelScopeTest.java` | `ba6c0ea93357184ca8540be650128af29579d766` |
| `test/Pr03FileStatusSnapshotTest.java` | `6680f817ca361d6276803c4a24258bc24c504802` |
| `test/Pr03SafCopySourceTest.java` | `3ffe5191b82229d9de936ff10a60c570896cc99f` |
| `test/TvFileInboxBoundariesTest.java` | `3cf5b6b2f5ad68e2d009891e47af24715e3a6ac8` |
| `test/TvFileWireBoundariesTest.java` | `a36ce291eaf4f315a9362aa526f49a7cdfe2d7b7` |
| `test/personal_media_widget_test.dart` | `e8faee412059e7cfa1832f410232d0ce62a49c6b` |
| `test/pr03_saf_copy_widget_test.dart` | `3fdc68626e5288cf3dd0fe83637b5471941b88af` |
| `test/pr03_tv_copy_prompts.py` | `97fcd6970b935e6ff3f140057a65100aba6fa6e3` |
| `test/widget_test.dart` | `1c7ba0a99afb914919acd3d0c1b347194fc06a48` |

**Existing lab integration fixture candidates**; TV instrumentation test-only, adapt controller to final SHA:
| Path | Git blob SHA |
|---|---|
| `test/tv-offline-receipt-emulator.py` | `594812db1416dfcf6599f8be00902daf7887f8fe` |
| `tv/src/androidTest/java/dev/hck/tv/test/HubInstrumentation.java` | `fb9104fc642938cf3f72bac5f9fad25912a63518` |
| `tv/src/androidTest/java/dev/hck/tv/test/TvOfflineFileProbe.java` | `1e9676799e3490536defd98c56665a7b915ee95b` |

**Lab-only workflow files; do NOT copy automatically to product**:
| Path | Git blob SHA |
|---|---|
| `.github/workflows/node01-pr03-routed-widgets.yml` | `4ed2bab4c8ccd666a022d727b1ec55755a079eb5` |
| `.github/workflows/node01-pr03-saf-cancel-scope.yml` | `46d94ac93dc257f28dedf090edd96bcd88b4e32e` |
| `.github/workflows/node01-pr03-saf-copy-preflight.yml` | `7f6d2116522d64c9fb29b4921f91939aace6bf16` |
| `.github/workflows/node01-pr03-saf-source.yml` | `280b26753d107da495abd3d70555836bda03b3f3` |
| `.github/workflows/node01-pr03-saf-status.yml` | `293c5e64160d77bf8558e0adeb846a7afa6f21da` |
| `.github/workflows/node01-toolkit-pr03-preflight.yml` | `d345884e3b816a5e2c924712c13cc160878bdc56` |

Additional E2E harness source from exact evidence SHA 97cb93e, separate from final candidate. These test-only files must remain outside released APK; adapt if used again:
| Path | Git blob SHA |
|---|---|
| `.github/workflows/node01-pr03-real-saf.yml` | `75ee99d8d1d32fda5416c5c20e137232d0a5777c` |
| `test/toolkit-saf/Pr03SafFixtureActivity.java` | `00a6d67bb953295903d01822983551d108d86468` |
| `test/toolkit-saf/real_saf_to_tv.py` | `438d5a0fa5584a29654eb863902bf61a2bba29b5` |

## Remaining integration gate

Preserve PR01/PR02 current scope/evidence and existing F1–F4, original trackers, 18 conditions, accepted regressions. Update docs/TV-FILES.md to describe both paths (old doc was NODE Drop-only); keep current production feature decisions. Use existing suite registration and rerun actual four required CI on one combined final SHA ×3 before advancing. Final status change does not modify source data transfer, TV local decoder or file format, but combined acceptance should exercise those paths. Do not start another giant E2E cycle per lab text change. Then check matched performance and TV physical pilot only by separate owner instruction. No install/sign/publish in this lab.
