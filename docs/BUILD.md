# Сборка и обновления

Проверенная конфигурация проекта использует Linux x86_64, JDK 17, Flutter 3.50.4 stable, Gradle 8.11.1 в PATH, Android SDK Platform 35, Build Tools 35.0.0, Python 3, curl, unzip, binutils-aarch64-linux-gnu. Выставьте ANDROID_HOME и JAVA_HOME. Сборка требует доступа к публичным репозиториям Flutter, Google, GitHub, JitPack и Maven Central.

```bash
bash tools/build.sh
bash tools/runtime-test.sh
bash tools/protocol-test.sh
python3 -m pip install playwright
python3 -m playwright install chromium
python3 test/lampa_smoke.py
```

Скрипт загружает закреплённые версии компонентов (в том числе ARM64 PRoot из HomeDroid 2.0.0 и Alpine) с проверкой SHA-256, собирает Flutter AOT, клиент ТВ и APK телефона. Обычная команда flutter build apk пропустит этап упаковки. Итоговый файл находится в android/app/build/outputs/apk/release/app-release.apk. Клиент из tv/build/outputs/apk/release/tv-release.apk включён в assets/tv.apk. Для установки достаточно файла телефона.

Без переменных подписи создаётся тестовая сборка с локальным debug-ключом. Не устанавливайте её поверх выпуска владельца. Тестовые сборки на одноразовых машинах могут иметь разные подписи. Скрипты проверки сравнивают сертификаты, вложенный клиент и AOT, проверяют локальный HTTPS, отказы доступа, Prowlarr на имитации сервера и Lampa в Chromium. Эти проверки дополняют [тест на реальном ТВ](TV.md).

## Бенчмарки производительности

В bench/ лежат JMH-бенчмарки Java-кода телефона без зависимости от Android SDK: получение magnet из метаданных .torrent, разбор ответа ADB shell, передача APK по ADB sync и распаковка rootfs Alpine. Они используют форк JMH от [CodSpeed](https://codspeed.io) (подмодуль third-party/codspeed-jvm) и запускаются в CI для каждого pull request. Нужны JDK 21 и Gradle 8.11.1 в PATH.

```bash
git submodule update --init --recursive
gradle -p bench jmh
```

Для запуска части бенчмарков задайте регулярное выражение, например BENCH_FILTER=TorrentMagnet.

## Обновление выпуска владельца

Используйте исходный ключ homecinema из личного хранилища. Пароль не вводите в командную строку открытым текстом. Держите ключ и его пароль вне Git. Обновите номер в pubspec.yaml и видимую версию в lib/main.dart. Оба приложения должны получить один и тот же увеличенный versionCode.

```bash
export HC_KEYSTORE="$HOME/private/homecinema.p12"
read -rs -p "Пароль ключа " HC_PASSWORD
export HC_PASSWORD
export HC_CODE=4 HC_VERSION=0.1.3
bash tools/build.sh
unset HC_PASSWORD
```

Отпечаток SHA-256 сертификата первой сборки владельца

```
283e593b81c7411c881c38ef08f328adb341f2d603dc5e9bf56d9863aa731537
```

Установите подписанное обновление поверх приложения телефона. Включите ADB на ТВ и выберите «Обновить клиент». Обновление только профиля или расширений выполняется без переустановки. Фоновой установки новых версий APK пока нет.

Для изменения версии Lampa обновите адрес и хеш в tools/prepare.py, затем проверьте bridge.js и повторите тесты. Сертификат для связи телефона с ТВ создаётся на самом телефоне и не совпадает с ключом подписания приложений.

## Снимки интерфейса

Задайте FLUTTER_ROOT и запустите `HC_SHOTS=1 flutter test --no-pub` после получения зависимостей Flutter. В build появятся три снимка. Тест использует Roboto из SDK и тестовый профиль без подключения к реальным устройствам.
