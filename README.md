# Msg-forwarder-Android

Андроид-мост для пересылки уведомлений VK Messenger (`com.vk.im`) в Bark. Работает автономно, без роутера. MAX и Telegram в текущей версии не используются.

## Статус

Реализован рабочий путь: VK Messenger → SQLite-очередь с дедупликацией по сообщению → Bark `POST /push` с опциональным сквозным AES-шифрованием. План, задачи, прогресс и аудит: `PLAN.md`, `TASK.md`, `PROGRESS.md`. Полный аудит кода, чек-лист проверок, план тестирования, аудит безопасности, аудит кода и тестов и реестр находок сведены в `AUDIT.md` (разделы 1–11).

Для диагностики: собрать `assembleDebug`, **удалить предыдущую версию приложения с телефона** (чтобы сбросить настройки, лог и доступ к уведомлениям), поставить APK заново, в приложении открыть доступ к уведомлениям, отправить входящее тестовое сообщение «TEST 123» в VK Messenger и нажать «Отправить лог». Код слушает только пакет `com.vk.im`; уведомления `com.vkontakte.android` и `ru.oneme.app` не пересылаются. Во время теста VK Messenger должен быть свёрнут — открытый экран чата может не давать уведомлений. Текст остальных сообщений в лог не попадает.

## Требования

- JDK 17
- Android SDK: platform 28, platform 35, build-tools 35.0.0, platform-tools
- `compileSdk 35`, `minSdk`/`targetSdk 28` (Android 9)
- Java без сторонних библиотек в runtime (тестовые зависимости — только `testImplementation`)

## Сборка

С установленным Gradle 8.11.1:

```sh
gradle assembleDebug
```

APK появится в `app/build/outputs/apk/debug/app-debug.apk`.

Для генерации Gradle wrapper (если нужен `gradlew`) в корне проекта:

```sh
gradle wrapper --gradle-version 8.11.1 --distribution-type bin
```

Файл `local.properties` с путём к SDK создаётся локально и в репозиторий не включается.

## Тесты

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

112 unit/Robolectric-тестов (JUnit 4, Robolectric, Mockito — только `testImplementation`). Нужен JDK 17; при первом запуске Robolectric скачивает `android-all` для SDK 28. Для Robolectric в `gradle.properties` включён `android.useAndroidX=true`; runtime-зависимостей у приложения по-прежнему нет.

Подробности: разделы 3, 4 и 9 `AUDIT.md` — что покрыто тестами, дефекты и что не покрыто.

## Обновление приложения

Кнопка «Обновить приложение» читает последний релиз GitHub-репозитория
`Stammlord/Msg-forwarder-Android` через `https://api.github.com/repos/Stammlord/Msg-forwarder-Android/releases/latest`,
скачивает APK-ассет (редиректы разрешены только на `release-assets.githubusercontent.com` /
`objects.githubusercontent.com`) и проверяет его SHA-256 из описания релиза. Затем APK сохраняется
во внутренней памяти и открывается системный установщик через собственный `ApkProvider`.

Формат релиза: `tag_name` — целый `versionCode` (например, `2`), ассет `.apk`, в описании строка
`SHA256: <64 hex>`. Обновление предлагается только если код версии релиза больше текущего.

На Android 9 для установки скачанного APK нужно один раз разрешить приложению установку из
неизвестных источников: при первом обновлении кнопка откроет системные настройки. APK в релизе
должен быть подписан тем же ключом, что и уже установленный (в текущей итерации — debug-ключом).

## Принципы

- Без роутера: уведомления VK Messenger → локальная очередь → Bark.
- Только платформенные API, ноль сторонних runtime-зависимостей (тесты — JUnit/Robolectric/Mockito, только `testImplementation`).
- Русский интерфейс.
- Минимальный набор разрешений; сеть — только HTTPS к настроенному хосту Bark и к API релизов GitHub (для обновления).
- Логи с обезличиванием, отправка через системный share.
