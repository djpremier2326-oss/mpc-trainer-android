# Сборка и установка SMOKY STUDIO

## Окружение

Работайте в каталоге `audio-studio/`. Задачи в корне репозитория относятся к другому приложению. Для сборки нужны JDK 17, Android SDK, CMake и NDK. Первая сборка загружает зависимости Gradle. Для использования студии на телефоне сеть не требуется.

- Android Gradle Plugin 8.7.3, Kotlin 2.0.21, Gradle Wrapper 8.10.2 с проверкой SHA-256.
- SDK 35, минимальная версия Android 11 (API 30), NDK 27.0.12077973, CMake 3.22.1.
- На Linux для тестов C++ нужны `c++` с C++17 и заголовки JNI из JDK. Проверка FLAC использует исполняемый файл `ffmpeg` в PATH. Без FFmpeg эта проверка будет пропущена.

Для Android Studio откройте каталог студии как отдельный проект. Для командной строки задайте `JAVA_HOME` и `ANDROID_HOME`, добавьте SDK Command-line Tools в PATH и установите компоненты.

```sh
cd audio-studio
sdkmanager "platforms;android-35" "build-tools;35.0.0" "platform-tools" "ndk;27.0.12077973" "cmake;3.22.1"
./gradlew --version
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

В Windows в командах Gradle используйте `gradlew.bat`. Результат находится в `app/build/outputs/apk/debug/app-debug.apk`. Сборка включает arm64-v8a, armeabi-v7a и x86_64. На Linux нативные тесты запускаются задачей hostDsp вместе с тестами JVM. На других системах этот шаг отключён и проверки с JNI могут быть пропущены. Для отдельной проверки DSP или экранов выполните соответствующую команду.

```sh
sh app/src/main/cpp/test-host.sh
./gradlew -Pscreens :app:testDebugUnitTest
```

Тесты экранов используют Robolectric 4.14.1 и Android API 35. По умолчанию Robolectric получает образ Android из Maven. Для работы с локальной копией задайте `ROBOLECTRIC_SDK` равным пути к папке с `android-all-instrumented-15-robolectric-12650502-i7.jar`. После загрузки зависимостей подходит параметр Gradle `--offline`. Отчёт JUnit находится в `app/build/reports/tests/testDebugUnitTest/index.html`, снимки экранов в `app/build/studio-screens/`.

## Подпись и обновления

Идентификатор приложения — `studio.smoky`. Сборки v0.1, v0.2 и v0.3 для этой задачи используют один отдельный сертификат. Его SHA-256 в нижнем регистре — `53b02e0699f8eaa277e40cc7ea9ab7d84597f78f9c553fe309a28dc307c7faf9`. Секреты и ключ не входят в репозиторий, исходный ZIP или APK. Приватный ключ нужно сохранять отдельно в защищённом месте для всех обновлений этого канала.

При сборке с тем же ключом установите переменные окружения `SMOKY_STORE` (абсолютный путь к хранилищу) и `SMOKY_PASSWORD` (пароль хранилища и ключа). Используется псевдоним `smoky`. Без переменных debug-сборка получает стандартный локальный debug-сертификат. Она не обновит приложение, подписанное другим сертификатом. Для отдельного канала можно создать свой ключ вне Git и с первой сборки использовать именно его. Выпуск с другим сертификатом может потребовать удаления приложения, поэтому сначала сделайте архив каждого проекта через меню проектов и проверьте его восстановление.

Перед выпуском увеличьте `versionCode` и измените `versionName` в `app/build.gradle.kts`. Для проверки текущей версии используйте следующие команды.

```sh
cp app/build/outputs/apk/debug/app-debug.apk SMOKY_STUDIO_v0.3.apk
tools="$ANDROID_HOME/build-tools/35.0.0"
"$tools/apksigner" verify --verbose --print-certs SMOKY_STUDIO_v0.3.apk
"$tools/aapt" dump badging SMOKY_STUDIO_v0.3.apk
"$tools/zipalign" -c -P 16 4 SMOKY_STUDIO_v0.3.apk
sha256sum SMOKY_STUDIO_v0.3.apk
adb install -r SMOKY_STUDIO_v0.3.apk
adb shell am start -n studio.smoky/.MainActivity
```

На Linux командой `sh scripts/verify-apk.sh` можно сразу проверить собранный APK по умолчанию. Скрипту нужны `unzip`, GNU `readelf` и Android Build Tools из переменной `ANDROID_HOME`. Проверяются подпись, версия из Gradle, пакет и разрешения, выравнивание, имена JNI и поддержка сегментов по 16 КиБ у движка каждой архитектуры. Для проверки конкретного сертификата передайте отпечаток в переменной `EXPECTED_CERT_SHA256`. Например, для проверки совместимости с первыми тремя выданными версиями выполните команду из каталога студии.

```sh
EXPECTED_CERT_SHA256=53b02e0699f8eaa277e40cc7ea9ab7d84597f78f9c553fe309a28dc307c7faf9 sh scripts/verify-apk.sh SMOKY_STUDIO_v0.3.apk
```

Для установки без компьютера перенесите APK на телефон и откройте его через доверенный файловый менеджер. Android может запросить разрешение на установку для этого источника. После обновления проверьте последние проекты перед удалением резервных копий.

## GitHub Actions

Независимый файл `.github/workflows/smoky-studio.yml` реагирует на изменения студии и её workflow. Он выполняет тесты, собирает и проверяет debug APK, затем сохраняет артефакт SMOKY_STUDIO с версией в имени файла. Push и pull request используют временную debug-подпись среды GitHub. Для ручного запуска на доверенной ветке предусмотрены секреты `SMOKY_STORE_B64` и `SMOKY_PASSWORD`. Первый хранит содержимое хранилища в Base64. Задайте их через защищённые настройки CI, если нужна подпись тем же ключом. Ручной запуск через интерфейс GitHub доступен, когда файл workflow есть и в ветке по умолчанию.
