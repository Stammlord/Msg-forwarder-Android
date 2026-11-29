# Msg-forwarder-Android

Андроид-мост для пересылки уведомлений VK и MAX в Telegram и Bark. Работает автономно, без роутера.

## Статус

Выполнены T00 (каркас) и T01 (диагностическая APK). Диагностическая версия слушает только уведомления VK/MAX, пишет обезличенные метаданные в приватный лог и отправляет его через системный share. Логика пересылки сообщений ещё не реализована. План, задачи, прогресс и аудит: `PLAN.md`, `TASK.md`, `PROGRESS.md`, `SECURITY_AUDIT.md`.

Для диагностики: собрать `assembleDebug`, поставить APK на телефон, в приложении открыть доступ к уведомлениям, отправить тестовое сообщение «TEST 123» в VK, VK Messenger или MAX и нажать «Отправить лог». Whitelist пакетов: `com.vkontakte.android`, `com.vk.im`, `ru.oneme.app`. Текст остальных сообщений в лог не попадает.

## Требования

- JDK 17
- Android SDK: platform 28, platform 35, build-tools 35.0.0, platform-tools
- `compileSdk 35`, `minSdk`/`targetSdk 28` (Android 9)
- Java без сторонних библиотек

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

## Принципы

- Без роутера: уведомления → локальная очередь → Telegram/Bark.
- Только платформенные API, ноль сторонних зависимостей.
- Русский интерфейс.
- Минимальный набор разрешений и сетевой allowlist: `api.telegram.org` и хост Bark.
- Логи с обезличиванием, отправка через системный share.
