# Компоненты HomeCinema

Мобильный менеджер выпущен под GPL-3.0, отдельный ТВ-клиент под GPL-2.0. Для каждого приложения в репозитории есть свой файл LICENSE. Ключи и пользовательские данные в исходники не входят.

* [Lampa](https://github.com/yumata/lampa/tree/4dca56bd4b7eed52069a43e8421ddd56a7a607bc) · [исходный проект](https://github.com/yumata/lampa-source). В клиенте добавлена загрузка локального профиля и bridge.js из index.html. Изменения HomeCinema от 22.12.2026 находятся в tools/prepare.py и tv/src/main. Собранный веб-интерфейс и ресурсы берутся из закреплённой версии.
* [TorrServer MatriX.152](https://github.com/YouROK/TorrServer/tree/MatriX.152) · отдельный исполняемый файл android-arm64 из релиза без модификаций. Запускается только при выборе встроенного режима.
* [LibADB Android 3.1.1](https://github.com/MuntashirAkon/libadb-android/tree/3.1.1) и [SPAKE2 2.2.1](https://github.com/MuntashirAkon/spake2-java/tree/2.2.1) · клиент ADB для согласованного подключения к телевизору.
* [Conscrypt](https://github.com/google/conscrypt) 2.5.3, [Bouncy Castle](https://www.bouncycastle.org/licence.html) 1.81, [NanoHTTPD](https://github.com/NanoHttpd/nanohttpd) 2.3.1 · соединения и локальная служба.
* [Flutter](https://github.com/flutter/flutter/tree/3.50.4), [material_ui](https://pub.dev/packages/material_ui), AndroidX и ReLinker. Точные версии в pubspec.lock и android/app/build.gradle. Уведомления Flutter находятся в flutter_assets/NOTICES.Z.

Права на компоненты принадлежат их авторам. Проект независимый. Код TVCleanzer и сторонние пользовательские расширения в поставку не входят.
