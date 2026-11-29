# Msg-forwarder-Android

Андроид-мост для пересылки уведомлений VK и MAX в Telegram и Bark. Работает автономно, без роутера.

## Статус

Выполнен этап T00 — каркас проекта. Логика пересылки сообщений ещё не реализована. План, задачи и прогресс: `PLAN.md`, `TASK.md`, `PROGRESS.md`.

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
