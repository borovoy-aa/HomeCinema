# NODE01 UX correction — план реализации
> Для исполнителей: subagent-driven-development, systematic-debugging, test-driven-development, проверка до завершения. 
**Цель:** устранить подтверждённые проблемы понятности/доступности и реализовать концепцию без изменения действующих протоколов и производительности.
**База продукта:** c0c6876e52599df78332ce305c85d423f69b0efc. **Спецификация:** [CONCEPT.md](CONCEPT.md), [MOBILE-AUDIT.md](MOBILE-AUDIT.md), [TV-AUDIT.md](TV-AUDIT.md), [WEB-AUDIT.md](WEB-AUDIT.md).
**Архитектура:** стабильные Omni-идентификаторы, текущие native View/Flutter/JS UI, существующие состояния. Независимые ветки, минимальный объём, единая интеграция после ревью. Не менять версии, подписи, разрешения, gateway/протоколы, F1–F4/трекеры, D1 default OFF, предыдущие тесты. Никакой публикации/merge main и физических устройств, никакого нового polling или Rust без замеров.

## A. Web, W1–W3
Файлы android/app/src/main/assets/panel/{index.html,app.js,style.css,cast.js}; новый тест test/ux_web_status* с фактическим JS и контролируемым DOM/HTTP. 
- [ ] До производственного изменения: 503 cold (показ CTA, GET при нажатии, POST0); 200→503 (все текущие статусы stale, timer cadence прежняя), admin stale cast (новый start blocked, прежняя работа не прерывается). Зафиксировать RED. 
- [ ] Один view-model состояния снимка, видимый независимый control «Повторить», coalesce, stale label, не переиспользовать last как fresh. Существующая 401/CSRF/revoke очистка прежняя. Не вводить новый периодический запрос.
- [ ] Проверить cold503→200, 503→401, 200→503→200, одновременно click/retry, safe cancel and active stream/transfer. UI DOM+реальный Chromium только из CI/доступного стенда, reader/admin, 320/360/1000 и клавиатура; не ослаблять предыдущие тесты.
- [ ] GREEN и сравнительные #GET/#POST/таймеров, код-ревью. Offline браузерный статус и действия не означают обход авторизации. Визуальная иерархия W4 после основных проверок, не переделывать компактный пульт.

## B. Телефон, M1–M4
Файлы lib/main.dart, lib/omni_navigation.dart если только отображаемые labels/parent требует минимальную правку; lib/ui/{components,personal_media,remote_pad}.dart и новый test/ux_phone_flow_test.dart. 
- [ ] RED: крупный текст 320×640 pin first viewport primary CTA (длинное имя, no selected/selected, stale); все 5 подписей и target ≥48dp; ни одного native вызова команды при навигации. Два перехода setup/browser к OmniPage.station, back actual origin; copy entry wording для D0/D1; сохранение user consent. 
- [ ] Исправить узкие экраны: компактная шапка, первый CTA отдельной строкой до подробностей, доступный монитор; adaptive 2 ряда при недостатке места (5 подписей), без ограничения textScale. Длинное полное имя ТВ доступно, но не занимает весь экран. Стабильные routes, history, scroll, old keys.
- [ ] Пять roots «Главная / Кино / ТВ / Медиа / Настройки». Медиа: Файлы и Трансляции отдельными понятными переходами; direct Home Files остаётся. Медиатека — нейтральный вход, «Смотреть на ТВ» и «Сохранить на ТВ» там, где доступны; не добавлять функционал, не менять протоколы.
- [ ] Кино: проверка и основной путь в существующий целевой поиск; явно выбранный режим; не выполнять параллельные сетевые запросы и не превращать результат проверки в «воспроизведение». Скрыть служебную настройку в подробности, сохранять direct access для продвинутого. Настройки: обновление первым, монитор не скрывать, диагностика отдельная. Пульт без scroll at normal sizes, не менять ADB safety/Rust/latency. 
- [ ] GREEN 19 route matrix 320/360/412, scales 1/1.3/2; verify all existing tests incl 70 D1 paths, target labels/Back/CTA/role. Save exact screenshots and before/after scroll and counts; compare render perf with predeclared tolerances (small sample not proof). 
- [ ] Если M4 требует удалять/менять доказанное управление состояниями, вынести отдельным небольшим последующим коммитом с RED/GREEN, не скрывать функцию.

## C. TV, T1–T3
Файлы tv/src/main/java/dev/hck/tv/{TvFiles,TvPlayback}.java (другие только по подтверждению), tv/src/androidTest/java/dev/hck/tv/test/..., test/ux_tv*. 
- [ ] RED: bytes==size with delayed/rejected digest before commit, no saved/verified; unpaired vs revoked vs temporary unavailable vs no offer, saved offline copy accessible; before/after frame error; focused Close risk only if reproduced. 
- [ ] Состояние проверки/commit отделить от доставки байт, никаких новых таймеров. Для unpaired понятная инструкция на телефоне и Back, только временный сбой даёт повтор; сохранённый файл не требует сети. Не менять digest/cancel/transport. Ошибка после кадра != до кадра, неизвестный error не выдавать за unsupported.
- [ ] D-pad Back/фокус, длинные имена, крупный текст 720/1080, safe margin, existing local files/reboot 1080p; no new renderer/decoder, no hidden requests. Capture before/after and compare first frame, nav p95, PSS, requests on equivalent emulator; hardware unverified. 
- [ ] GREEN pinned host + TV emulator; сохранить прежние gates, все выводы о недостатке доказательств отдельно.

## D. Интеграция и приёмка
- [ ] Проверить каждый diff на отсутствие overlap/protocol/constraints regression. Интегрировать из точных verified candidate branches, провести независимое ревью. 
- [ ] Сопоставимый UI/perf before/after (same fixtures/emulator/conditions, samples & p95, не выдавать малые выборки за вывод); сохранить D1 default OFF. Не заявлять отсутствие регрессии при missing measurements; CodSpeed 17 как baseline применимых измерений, никаких перезапусков настройки.
- [ ] 3 полных прогона Android, Prowlarr, TorrServer, TV на одном итоговом SHA; фиксировать реальные логи, ошибки и артефакты. Отчёт GO/CONDITIONAL/NO GO, no release. 
