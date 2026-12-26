# NODE01 — проверка подключения, этапы после alpha.15

26 декабря 2026. Основа: выпущенная сборка 22 и предоставленные NODE01-Route.pdf / NODE01-RouteLab.zip. Цель — один понятный сценарий диагностики, не связанный с VPS, root или настройкой роутера. Не считать успех TLS или HTTP контрольного узла работающим поиском, источники должны быть разрешены владельцу.

## Этап 1: жизненный цикл, реальные результаты (кандидат, не опубликован)

- Движок встроенного соединения теперь привязан к процессу/Hub, а не к Activity. Закрытие/пересоздание экрана не останавливает выбранную сессию. При остановке Hub пытаемся снять только собственный профиль до выключения Prowlarr. Если API недоступен, журнал остаётся для безопасной сверки в следующем запуске.
- Перед реальным поиском из ТВ и телефона проверяем подтверждённое владение и живую сессию. Не начинаем поиск, если осталось менее 30 секунд жизни встроенного процесса. Если собственный просроченный профиль удалось откатить с проверкой, сообщаем об этом и не отправляем исходный запрос другим путём автоматически. Следующий поиск — отдельное явное действие. При конфликте или неуспешном откате ни одного внешнего запроса через NODE01; чужие теги не удаляются. Обычный путь без журнала не делает дополнительных HTTP-запросов.
- Положительный count-only результат показывает число строк и число уникальных уже имеющихся ссылок (без запроса метаданных по ссылке). Фильтр совпадает с начальной проекцией основного ParserSearch; счётчик не обещает количество переданных на ТВ строк, наличие пиров или запуск видео. Пустой ответ Prowlarr сам по себе не доказывает доступность источника. Диагностика отделяет старый маршрут, откат, конфликт и реальный поиск.
- Это ещё не постоянный локальный шлюз: ограничение времени дочернего процесса сохраняется, проверка перед запросом не исключает внезапного падения во время запроса. Ручная настройка стороннего Prowlarr не проходит через проверку NODE01. Подбор и автоматическая ротация — следующие этапы.

## Этап 2: устойчивый шлюз и автоматическая проверка
- Сначала обеспечить устойчивую локальную точку входа с аутентификацией, изоляцией выбранного источника и восстановлением состояния. Только разрешённые домены, штатная проверка сертификата, без случайных прокси. Проверить длинную сессию, закрытие UI, смену сети, остановку Hub, сбой на каждом шаге и отсутствие запросов при конфликте.
- Сравнить прямое соединение и встроенные варианты только в условиях явного разрешения владельца, не отменять ограничения источника, не перебрасывать запрос на другой маршрут после отказа доступа или лимита. Проверка DNS/TCP/TLS — отдельная от результата Prowlarr. Подтверждение результата через реальные разрешённые метаданные. Без фонового перебора. Не сохранять рабочий режим между сетями без повторной проверки.
- Тестировать добавление нового источника на pinned Prowlarr с синтетическим определением. Никаких forceSave или прямой записи в БД; если штатная операция не поддерживает безопасный маршрут, объяснить ограничение.
- DoH в диагностике не является маршрутом: применять только подтверждённый адрес в фактическом сокете, оставить исходное TLS-имя и проверку сертификата, не менять Private DNS устройства. SIM — отдельный opt-in с лимитом, запретом роуминга, проверкой физического устройства; не связывать весь процесс с мобильной сетью. Нет обещания универсальной доступности.

## Этап 3: единая готовность к просмотру
- На экране «Кино» отдельно состояние Prowlarr, строки/ссылки, текущая передача TorrServer (пиры/байты), LAN и плеер ТВ; онлайн — доступ к данным и факт старта плеера отдельно. Не окрашивать весь экран в зелёный по одному контролю.
- Локальная проверка бесшумного HLS, затем закрытие/повторное открытие на ТВ, без внешнего медиа. Для внешнего плеера без обратной связи сообщать только «передано в плеер». Физический Mi8 + TCL и реальная сеть — обязательная приёмка. Никакого скрытого автотрафика и новых таймеров.

## Проверка перед CI кандидата
- RouteLab повторно запущен с базовым коммитом 8ace470: штатный локальный gate для профилей 0–4 и 9 экспериментальных сценариев совпали с эталоном. Не проверяет сеть провайдера и настоящий поиск.
- Локально с ECJ/JVM (Android-зависимости адаптеров заменены только в тестовом компиляционном окружении): ScopedProxyRouteTest, SearchResultsTest, SearchGateTest, SearchIsolationTest прошли. Изменённые Android/TV-обвязки и Rust/Dart ещё требуют полного CI. Добавлен протокольный тест отказа до отправки запроса.
- Не публиковать сборку 23 как завершённый автоматический подбор.

## Дополнение к этапу 3: отображение локального состояния
На экране проверки поиска добавлены отдельные строки онлайн-модуля и недавнего ответа телевизора. Они не подтверждают успешное воспроизведение. Сервис передачи показывает, что пиры и скорость проверяются отдельно. Данные только из существующего состояния Hub, без новых DNS/HTTPS/P2P-запросов или фонового опроса. Unit-тест RuntimeReadiness прошёл локально; добавлен Flutter-тест для UI без скрытых вызовов. Полный CI ещё требуется.


## Proof 26 декабря: устойчивый локальный вход (кандидат)
- Все три CI базового кандидата e8c9ee9 зелёные: Android 51930315633, TV 51930315645, Prowlarr 51930315651.
- [Proof pre-add и схема шлюза](ROUTE-PREADD-RELAY-PROOF.md): pinned Prowlarr 51931332048 подтвердил штатный unsaved Test, Save и выбранный поиск через временную метку без прямого запроса. Продуктовая транзакция добавления ещё не включена.
- ScopedRelay + ScopedChildPool теперь подключены к EmbeddedByeDpi для **явно назначенного отдельного источника**. Постоянный защищённый loopback endpoint остаётся тем же, короткий нативный дочерний процесс запускается только после проверенной аутентификации и разрешённого имени. Смена сети аннулирует сессию; не переключает маршруты автоматически на другой источник. При приближении срока жизни новый запрос ждёт освобождения текущих подключений (вместо убийства активного запроса); затем прежнее завершение подтверждается и создаётся новый child с отдельными секретами. Нейтральная ручная проба по-прежнему ограничена 10 минутами. Никаких фоновых запросов или сохранения секретов в журнале.
- Локальные JVM проверки EmbeddedByeDpiTest, ScopedRelayTest, ScopedChildPoolTest, ScopedProxyRouteTest прошли. Добавлен реальный isolated fixture на фактических нативных сокетах: с тем же портом Prowlarr и журналом после controlled renewal должен пройти новый поиск; ожидается CI. Физический ARM64 и длительный тест Mi 8 остаются обязательными.
- Ещё не готово: автоматический выбор способа по подтверждённому домену и состоянию сети, durable pre-add, DoH/SIM, фактический просмотр. Не выкатывать как завершённую реализацию всех шести пунктов.

## Кандидат: подтверждённый подбор и добавление источника
- CI 51932820651 на 159c857 подтвердил реальный поиск Prowlarr после controlled renewal, прежний локальный порт и журнал, native-owned sockets, drain 0 мс на этом стенде; TV 51932820609 и Android 51932820618 успешно завершены. Реальный Mi 8 не проверен.
- v3 provisional journal: один явно выбранный публичный Cardigann из штатного каталога; token закрепляет определение, имя и объявленный HTTPS домен. До мутаций сохраняется намерение с source=0, затем строго собственный tag/proxy, штатный Test и один Save; по уникальной принадлежности тегу подтверждается выданный ID и превращается в прежний v2 журнал. При потерянном ответе Save не повторяется; при откате никогда не удаляется запись пользователя. При конфликте не переопределяются чужие теги. Локальные unit-тесты потерянного ответа, отказа Test/Save, конфликтов и чужого источника прошли. Добавлен настоящий fixture production pre-add и поиск после renewal, ожидается полный CI.
- В каталоге — явное подтверждение одной проверки и добавления. Если обычное TLS соединение успешно, выполняется стандартный Test; если подтверждён transport interruption именно на TLS, сравниваются встроенные профили 0/3/2/4/1 по ограниченному бюджету. DNS/TCP, сертификат, неизвестная ошибка или смена сети не запускают перебор. Положительный TLS подтверждает только соединение, окончательный выбор проверяет штатный Prowlarr Test/Save. Для уже сохранённого источника кнопка «Подобрать подключение» появляется после зафиксированной ошибки транспорта; назначение и один разрешённый поисковый запрос только после явного согласия. Пауза источника не сбрасывается. Не опрашиваем сеть на фоне и не включаем профиль автоматически для другого источника.
- Прямой диагностический сокет использует системный IPv4 и запрещает private/link-local/reserved. Нативный движок повторно проверяет своё разрешение имени и адрес, **единый зафиксированный IP во всех попытках пока не реализован**; TLS проверка не доказывает, что ответы DNS совпадают. Не отключается проверка сертификата.
- Пока один scoped source одновременно, другие можно добавлять обычным способом. DoH пока диагностический, SIM не интегрирована; автоматическое изменение сети/зеркал не реализовано. Не обещать поддержку всех провайдеров. Дальнейшие тесты: фактическая передача данных, запуск и первый кадр ТВ отдельно, физическая приёмка.

### Scoped DNS fallback (candidate)
* A guided action first checks ordinary DNS/TLS. Only an explicit DNS failure opens fixed Cloudflare / Google HTTPS DNS candidates, after the dialog discloses that the selected source's hostname is sent to the resolver. No resolver changes system-wide; no source URL, path, search string, credentials or media are transmitted by this diagnostic.
* DNS wire response must match the exact question; only A records attached to that name or a bounded CNAME chain are considered. Unrelated answers, bad pointers, conflicting aliases, loops and reserved/private IPv4 addresses cannot become a destination. The socket dials the verified numeric IPv4 without a second system resolution, preserving the original TLS host/SNI and certificate verification by the caller. The fixed Prowlarr validator still uses ordinary DNS. A network change prevents further scoped connections.
* Profile IDs 6/7 are internal, scoped DNS-only routes, not native ByeDPI CLI modes or an external proxy. The same authenticated one-source relay and durable ownership/rollback are used for real Prowlarr Test/Search. No background retries or fallback from a certificate, HTTP denial or rate-limit response. If the resolver itself is unavailable or an IPv6-only origin is encountered, the UI must not call the connection successful.
* Local wire, scoped-route/dial, profile journal and selector tests include two fixed providers, exact question, CNAME, unrelated A, reserved address, network change, cleanup. Physical provider and real remote DNS responses are not proven by these tests. The direct and native TLS trials still resolve independently; combined alternate DNS + native manipulation is not enabled.

### Real Prowlarr DNS fixture
The isolated CI fixture compiles the production DNS parser + scoped numeric dial and real Prowlarr transaction. For each DNS profile, injection supplies only a synthetic exact-name A response; the fixed validator uses ordinary name resolution. It proves the actual accepted HTTPS sockets belong to the scoped relay, the independent source remains direct, and rollback clears the journal. No remote resolver or provider is tested and no content is downloaded. Local compilation, DNS/selection/route tests and fixture syntax pass; full isolated pipeline pending.

### Distinct playback and transfer evidence
The network screen exposes current P2P throughput and peer count only when a successful measurement still matches the current network epoch. A stale result is hidden and asks for a new measurement. A local video-check guide points to the existing TV-side "NODE01 · Проверка видео" menu, explicitly distinguishing the synthetic clip from an external online source, actual playback from local API readiness, and P2P transfer from search. Existing offline browser playback smoke asserts actual decoded resolution and moving frames of locally synthesized silent HLS, segment retry and actual reported quality. Physical Mi 8 / TCL playback and remote content availability are not confirmed by the fixture.

### Final review: TV reopen and analyzer
On 1080p the emulator occasionally logged CENTER handled without HUB_FILES click after returning from Files. The retained instrumentation/journal and ActivityTaskManager logs showed no second Activity launch, not a failed DNS route. Hub now dispatches the initial remote CENTER/ENTER press to the current enabled route once; ignores repeats and release, with window/focus/lifecycle/launch guards. This is a production input-path change, not a retry or weakened test. Full repeated D-pad/Files proof required. The analyzer's unnecessary null-aware map accesses in the P2P card were corrected.

### Candidate 24 — cinema UX from both PDFs
Based on NODE01-Route.pdf pp. 1, 3, 5, 6 and NODE01-audit-22.pdf pp. 1–3. The cinema tab leads with a compact static status card rather than a server control; the service controls remain available underneath. The guided screen shares the visual vocabulary (indigo action, cyan confirmed evidence, amber warning, neutral unknown). Selection and explicit confirmation remain mandatory. For a verified selectable source, the first Cinema check uses the existing bounded connection preflight and sends one actual authorized search on the chosen connection (including the direct path). The more explicit Settings workflow remains available; no automatic external query on screen open. A valid count is separate from inline links and playback; a count-only test cannot send result rows to TV, so the next action opens the existing local-video check instructions, not a fictional "send results" operation. Historical unscoped search text is not a current success badge. Manual controls stay under disclosure in Cinema, readiness details remain separately accessible.

Next acceptance: CI including narrow/130%-scale UI, exact source and network invalidation, zero/exhausted/paused results, real Prowlarr and TV regression. After physical tests, SIM binding (opt-in, no roaming, limit, Wi-Fi TV retained), verified alternate addresses, and multi-source coverage remain separate pending tasks. No claim of external source or 4K availability from local fixtures.

Regression review: tested Settings as its own compact detailed entry (no altered evidence checks). Cinema's lightweight server controls wrap on narrow screens; screenshot proof explicitly captures the new guided Cinema card at 320 logical pixels / 130% text, not just the Settings page. Old published tag and signing key unchanged.

## Next stage: declared alternate origin (SIM deferred)
- For a fresh public Cardigann catalog selection only, after a confirmed DNS, TCP or exhausted TLS-transport preflight error, try at most one different HTTPS hostname already declared in that definition's ordered `indexerUrls`. The extra direct check has a four-second deadline. The user confirmation describes this behavior; no arbitrary URL, legacy mirror, redirect, credentials-in-URL or private address. Certificate/unknown/timeout/network-change conditions do not initiate alternate checks.
- If that local TLS check succeeds, fetch fresh schema, re-verify the original selection and exact alternate URL, then use the normal Prowlarr Test/Save transaction once. Failure of Test/Save does not trigger more attempts. Existing saved sources (including their tags and credentials) are not silently rewritten; an explicit safe migration of an existing source is still pending. No background traffic or protected content download.
- Local ECJ/JVM tests compile real SourceSetup, SourceConnectionCheck, ScopedProxyRoute and the real API test harness; SourceSetupTest, SourceRouteChoiceTest, ScopedProxyRouteTest passed. Added isolated pinned Prowlarr real-schema alternate Test/Save/search fixture; CI pending. Native Android and actual provider conditions require separate acceptance. SIM deferred at Artem's request (26 Dec 15:27 MSK).

### Explicit local TV playback proof (candidate)
The existing TV menu "NODE01 · Проверка видео" now offers 360p, 1080p or 2160p;
it requests one fresh, authenticated, short-lived gateway attempt and plays the
corresponding fixed silent synthetic HLS clip using the same bundled Lampa
player. The exact gateway must supply this attempt's matching manifest and a
segment. A playback report is sent only once, after distinct actual presented
frame callbacks with advancing media timestamps. On older WebView, a decoded
frame counter plus advancing media time is explicitly a lesser "decoded"
result. Playing/clock/HTTP alone, external-player handoff, mismatched quality or
route, seek, expired attempt, changed TV key, and replay cannot become positive
proof. No background network search, polling or new permanent timer; only a
32-second timeout while the user-requested local check is in progress. Results
are volatile, exact-TV/current-gateway scoped and expire in 150 seconds. The
phone displays fresh local evidence separately from search, online and P2P.
This is not confirmation of external source or real TV 4K performance.

Java pure evidence and Node bridge fixture tested locally, including wrong
route/quality, no frames, clock-only and cancellation. Pinned Lampa HLS policy
test passed. Actual browser smoke has been extended to assert the explicit
menu generates true frame evidence on synthesized media; local Chromium
binary was unavailable (browser installer was denied). Full Android CI must
run the real browser + pinned HTTPS protocol + Flutter/TV tests before release.
Physical Mi8/TCL and provider verification remain outstanding.

### Candidate 25 multi-source comparison
Read-only, bounded 2–3-source checks and independent journal foundation: see [ROUTE-MULTI-STAGE.md](ROUTE-MULTI-STAGE.md). Multi-profile simultaneous assignment is not enabled. SIM remains deferred.

### Existing-source declared-address recommendation (candidate)
A saved public Cardigann is eligible only when the fresh schema and exact saved
resource agree: one exact saved ID, Added/name/definition identity, same declared
HTTPS address list, no tags/assigned indexer proxies or cooldown, no custom
Cardigann fields (including seemingly empty cookie/credentials), and standard
field values identical to catalog defaults except the exact current declared
base URL. Catalog reads expose only a saved-source ID and opaque selection
token, not source settings. The explicit Catalog action "Включён · проверить
резерв" first checks ordinary TLS for that selected current host; only a fresh
DNS/TCP/TLS transport failure permits one ordinary TLS attempt against the
first different, exact HTTPS URL declared by the fresh schema; certificate,
unclassified, or timeout stops. Source, schema and network are reread before
the single unsaved Prowlarr Test and before displaying any result. The unsaved
test uses a fresh standard schema, no stored ID, credentials, tags, custom
settings or saved app profile. Test failure/429/lost response is not retried.
No source is persisted or switched. The UI displays the confirmed default Test
and exact alternate address only in the explicit result dialog, then offers
opening Prowlarr to change the address, Test and Save manually. Search success
is not inferred.

Reason for no automatic Save: pinned Prowlarr v3.1.0.5799, source
`src/Prowlarr.Api.V1/ProviderControllerBase.cs`, `UpdateProvider` performs a full
resource PUT, validates/tests, then updates without a conditional generation,
ETag or compare-and-swap. `ProviderResourceMapper.ToModel` maps all fields and
`SchemaBuilder.ReadFromSchema` can retain masked passwords from the existing
resource. A fresh client reread before PUT cannot prevent edits occurring
during another provider Test. We therefore refuse a full PUT and never use
forceSave, delete/recreate, database writes or proxy/tag changes, avoiding lost
source settings and transport of existing credentials. Broader safe mutation
is blocked until an atomic narrow update exists; manual Prowlarr Test/Save is
an explicit user decision.

Locally passed the JVM production SourceSetup and SavedSourceAlternateTest
loopback API fixtures (no PUT/Save, exact schema, rejection of custom fields,
tag, stale token, active proxy/cooldown/certificate, 429, network change).
Extended pinned real-Prowlarr CI with an unsaved synthetic Test at the alternate
address and exact original resource/tag/proxy comparison; extended Flutter
widget flow to verify explicit consent and unchanged source. Real CI remains
required; no physical provider behavior or copyrighted content was tested.

### Candidate 26: held saved-source alternate and multi-route coordinator
The new [multi-engine coordinator](ROUTE-MULTI-ENGINE.md) preserves the single-source public UI while adding independently scoped lease, combined ownership and bounded resource tests. More than one UI assignment remains gated pending the real pinned API fixture. The saved-source alternate diagnostic is read-only, explicitly authorized and does not write indexer settings. SIM is deferred.
