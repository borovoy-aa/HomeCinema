# Компоненты HomeCinema

Мобильный менеджер выпущен под GPL-3.0, отдельный ТВ-клиент под GPL-2.0. Для каждого приложения в репозитории есть свой файл LICENSE. Ключи и пользовательские данные в исходники не входят.

* [Lampa](https://github.com/yumata/lampa/tree/4dca56bd4b7eed52069a43e8421ddd56a7a607bc) · [исходный проект](https://github.com/yumata/lampa-source). В клиенте добавлена загрузка локального профиля и bridge.js из index.html. Изменения HomeCinema от 22.12.2026 находятся в tools/prepare.py и tv/src/main. Собранный веб-интерфейс и ресурсы берутся из закреплённой версии.
* [TorrServer MatriX.152](https://github.com/YouROK/TorrServer/tree/MatriX.152) · отдельный исполняемый файл android-arm64 из релиза без модификаций. Запускается собственным менеджером сервера.
* [LibADB Android 3.1.1](https://github.com/MuntashirAkon/libadb-android/tree/3.1.1) и [SPAKE2 2.2.1](https://github.com/MuntashirAkon/spake2-java/tree/2.2.1) · клиент ADB для согласованного подключения к телевизору.
* [Conscrypt](https://github.com/google/conscrypt) 2.5.3, [Bouncy Castle](https://www.bouncycastle.org/licence.html) 1.81, [NanoHTTPD](https://github.com/NanoHttpd/nanohttpd) 2.3.1 · соединения и локальная служба.
* [Flutter](https://github.com/flutter/flutter/tree/3.50.4), [material_ui](https://pub.dev/packages/material_ui), AndroidX и ReLinker. Точные версии в pubspec.lock и android/app/build.gradle. Уведомления Flutter находятся в flutter_assets/NOTICES.Z.

Права на компоненты принадлежат их авторам. Проект независимый. Код TVCleanzer и сторонние пользовательские расширения в поставку не входят.

## Серверная среда 0.1.1

* [HomeDroid v2.0.0](https://github.com/sudiptacmd/homedroid/tree/ba756391b9d5cbc088d4f21810c7d7e621843dfe) — GPL-3.0, copyright HomeDroid contributors. В HomeCinema адаптированы на Java механизм распаковки Tar.kt, запуск PRoot и обработка process-groups, рецепт установки Prowlarr из media-stack.sh. Изменённые исходники находятся в GuestTar.java, OwnedProcess.java, ManagedRuntime.java и assets/runtime/prowlarr-install.sh. Интерфейс HomeDroid, его APK целиком, другие серверные модули и графика не копировались.
* PRoot (Termux fork) 5.1.107.95 — GPL-2.0-or-later; talloc 2.4.3 — LGPL-3.0-or-later. Три ARM64 ELF-файла взяты без изменений из проверенного релиза HomeDroid 2.0.0. Исходники и соответствующие рецепты сборки/патчи: [HomeDroid native](https://github.com/sudiptacmd/homedroid/tree/ba756391b9d5cbc088d4f21810c7d7e621843dfe/native), [PRoot](https://github.com/termux/proot), [talloc](https://talloc.samba.org). Версии и контрольные суммы зафиксированы в tools/prepare.py.
* [Alpine Linux](https://alpinelinux.org/) 3.25.0 aarch64 minirootfs — сборник пакетов с отдельными лицензиями в метаданных пакетов; [исходники пакетов](https://gitlab.alpinelinux.org/alpine/aports). Архив включён без изменений. Дополнительные библиотеки устанавливаются официальным apk из подписанного репозитория Alpine.
* [Prowlarr 3.1.0.5799](https://github.com/Prowlarr/Prowlarr/tree/v3.1.0.5799) — GPL-3.0, официальный ARM64 musl release, скачивается при активации. Не входит в мобильный APK.

Полные исходники самого HomeCinema: https://github.com/borovoy-aa/HomeCinema. Рецепт и закреплённые версии всех скачиваемых компонентов находятся в tools/prepare.py и assets/runtime. Тексты лицензий HomeCinema и PRoot/talloc включены в мобильный APK.

* [Lampac 1.93.2](https://github.com/lampac-nextgen/lampac/tree/98ea4bd3fab8f308feddd2769b732078d5978498) · AGPL-3.0. Минимальный пакет Core с Online и двумя модулями VK/Rutube собирается из фиксированного исходника; Music, Adult и остальные модули исключены. Исправление YamlDotNet 18.1.0 → 18.1.2, рецепт tools/lampac-compat.sh и tools/package-online.py, конфигурация и список файлов открыты в этой ветке. LICENSE, SOURCE.txt и dependency.patch включены в пакет. Перед публичным релизом предоставить полный соответствующий исходник и уведомления зависимостей.

* [Rust 1.85.1 standard library](https://github.com/rust-lang/rust/tree/1.85.1), MIT/Apache-2.0, linked into the native metrics sampler; no external Rust crates, no extra runtime service. Android NDK r27c toolchain, original NODE01 Rust/C JNI shim in native/metrics. Preserve Rust toolchain and standard-library notices in the release source/licenses.

* [qr 4.0.1](https://pub.dev/packages/qr/versions/4.0.1) — BSD-3-Clause, локальное создание QR-матрицы адреса NODE Panel. Не выполняет сетевых запросов. Лицензия пакета включена Flutter в flutter_assets/NOTICES.Z; sha256 архива f9461594b257c2ec882159fb8100db28408f6aacdba5b21f109708bce2e482b6.
