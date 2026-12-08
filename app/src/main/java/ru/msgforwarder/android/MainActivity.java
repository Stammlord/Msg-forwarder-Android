package ru.msgforwarder.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ClipData;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final long CHECK_INTERVAL_MS = 60L * 60L * 1000L;
    private static final String RELEASES_PAGE =
            "https://github.com/Stammlord/Msg-forwarder-Android/releases/latest";
    private SecretStore store;
    private EventStore events;
    private LogStore log;
    private TextView statusView;
    private TextView queueView;
    private TextView sentView;
    private TextView failedView;
    private TextView logTailView;
    private TextView deviceStatus;
    private TextView keyStatus;
    private TextView updateStatus;
    private TextView versionCurrent;
    private TextView versionLatest;
    private Button updateInstall;
    private CheckBox encryptBox;
    private View keyLabel;
    private EditText keyField;
    private EditText deviceField;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    /** Чтение очереди и лога вынесено с главного потока; в тестах подменяется на прямой запуск. */
    private static volatile Executor refreshExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "ui-refresh");
        thread.setDaemon(true);
        return thread;
    });
    private volatile boolean updating;
    private volatile boolean installing;
    private AppUpdater.Release pendingRelease;
    private boolean receiverRegistered;
    private final BroadcastReceiver resultReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context context, Intent intent) {
            String key = intent.getStringExtra(RelayService.EXTRA_KEY);
            if (key == null || !key.startsWith("test-")) {
                return;
            }
            if (RelayService.ACTION_SENT.equals(intent.getAction())) {
                Toast.makeText(context, R.string.test_sent, Toast.LENGTH_SHORT).show();
            } else if (RelayService.ACTION_FAILED.equals(intent.getAction())) {
                Toast.makeText(context, R.string.test_failed, Toast.LENGTH_LONG).show();
            }
            refresh();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        store = new SecretStore(this);
        events = new EventStore(this);
        log = new LogStore(this);
        statusView = findViewById(R.id.status);
        queueView = findViewById(R.id.queue);
        sentView = findViewById(R.id.sent);
        failedView = findViewById(R.id.failed);
        logTailView = findViewById(R.id.log_tail);
        deviceStatus = findViewById(R.id.device_status);
        keyStatus = findViewById(R.id.key_status);
        updateStatus = findViewById(R.id.update_status);
        versionCurrent = findViewById(R.id.version_current);
        versionLatest = findViewById(R.id.version_latest);
        updateInstall = findViewById(R.id.update_install);
        updateInstall.setEnabled(false);
        showCurrentVersion();

        EditText server = findViewById(R.id.server);
        EditText device = findViewById(R.id.device);
        deviceField = device;
        EditText title = findViewById(R.id.title);
        EditText group = findViewById(R.id.group);
        EditText sound = findViewById(R.id.sound);
        EditText key = findViewById(R.id.encrypt_key);
        keyLabel = findViewById(R.id.encrypt_key_label);
        keyField = key;

        server.setText(store.get("bark_server", "https://api.day.app"));
        device.setText(store.getSecret("bark_device_key", ""));
        title.setText(store.get("bark_title", "VK Messenger"));
        group.setText(store.get("bark_group", ""));
        sound.setText(store.get("bark_sound", ""));
        key.setText(store.getSecret("bark_key", ""));

        CheckBox showSecrets = findViewById(R.id.show_secrets);
        showSecrets.setOnCheckedChangeListener((button, checked) -> {
            int type = checked ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;
            deviceField.setInputType(type);
            keyField.setInputType(type);
        });

        encryptBox = findViewById(R.id.encrypt);
        encryptBox.setChecked(store.getBoolean("bark_encrypt", false));
        encryptBox.setOnCheckedChangeListener((button, checked) -> updateKeyVisibility());
        updateKeyVisibility();
        updateSecretStatus();
        if ((store.hasSecret("bark_device_key") && store.getSecret("bark_device_key", "").isEmpty())
                || (store.hasSecret("bark_key") && store.getSecret("bark_key", "").isEmpty())) {
            Toast.makeText(this, "Секреты недоступны, введите их заново", Toast.LENGTH_LONG).show();
        }

        findViewById(R.id.access).setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));

        findViewById(R.id.save).setOnClickListener(v -> {
            String deviceValue = device.getText().toString().trim();
            String keyValue = key.getText().toString().trim();

            String serverValue = server.getText().toString().trim();
            Uri serverUri = Uri.parse(serverValue);
            if (!"https".equalsIgnoreCase(serverUri.getScheme()) || serverUri.getHost() == null
                    || serverUri.getUserInfo() != null || serverUri.getPort() != -1) {
                logSaveError("server", "нужен https без порта и логина");
                Toast.makeText(this, "Адрес Bark: только https, без порта и логина", Toast.LENGTH_LONG).show();
                return;
            }
            if (!noHiddenWhitespace(serverValue) || !noHiddenWhitespace(deviceValue)
                    || !noHiddenWhitespace(keyValue)) {
                logSaveError("whitespace", "пробелы или невидимые символы в полях");
                Toast.makeText(this, "В полях есть пробелы или невидимые символы", Toast.LENGTH_LONG).show();
                return;
            }
            if (deviceValue.isEmpty()) {
                logSaveError("device", "пустой device key");
                Toast.makeText(this, "Введите device key Bark", Toast.LENGTH_LONG).show();
                return;
            }
            if (encryptBox.isChecked() && keyValue.getBytes(StandardCharsets.UTF_8).length != 16) {
                logSaveError("key_length", "ключ шифрования не 16 байт UTF-8");
                Toast.makeText(this, "Ключ шифрования: ровно 16 байт UTF-8 (ASCII)", Toast.LENGTH_LONG).show();
                return;
            }

            if (!store.putSecret("bark_device_key", deviceValue)) {
                logSaveError("device_write", store.getLastError());
                Toast.makeText(this, "Запись device key: " + store.getLastError(), Toast.LENGTH_LONG).show();
                return;
            }
            if (!store.verifySecret("bark_device_key", deviceValue)) {
                logSaveError("device_verify", store.getLastError());
                Toast.makeText(this, "Проверка device key: " + store.getLastError(), Toast.LENGTH_LONG).show();
                return;
            }

            if (encryptBox.isChecked()) {
                if (!store.putSecret("bark_key", keyValue)) {
                    logSaveError("key_write", store.getLastError());
                    Toast.makeText(this, "Запись ключа шифрования: " + store.getLastError(), Toast.LENGTH_LONG).show();
                    return;
                }
                if (!store.verifySecret("bark_key", keyValue)) {
                    logSaveError("key_verify", store.getLastError());
                    Toast.makeText(this, "Проверка ключа шифрования: " + store.getLastError(), Toast.LENGTH_LONG).show();
                    return;
                }
            }

            String titleValue = title.getText().toString().trim();
            String groupValue = group.getText().toString().trim();
            String soundValue = sound.getText().toString().trim();
            boolean encryptValue = encryptBox.isChecked();
            store.put("bark_server", serverValue);
            store.put("bark_title", titleValue);
            store.put("bark_group", groupValue);
            store.put("bark_sound", soundValue);
            store.putBoolean("bark_encrypt", encryptValue);

            boolean settingsOk = serverValue.equals(store.get("bark_server", ""))
                    && titleValue.equals(store.get("bark_title", ""))
                    && groupValue.equals(store.get("bark_group", ""))
                    && soundValue.equals(store.get("bark_sound", ""))
                    && encryptValue == store.getBoolean("bark_encrypt", !encryptValue);
            updateSecretStatus();
            refresh();
            if (settingsOk) {
                Toast.makeText(this, "Сохранено", Toast.LENGTH_SHORT).show();
            } else {
                logSaveError("settings", "значения не совпали после сохранения");
                Toast.makeText(this, "Ошибка сохранения настроек", Toast.LENGTH_LONG).show();
            }
        });

        findViewById(R.id.test).setOnClickListener(v -> {
            long now = System.currentTimeMillis();
            events.enqueue("test-" + now, now, System.currentTimeMillis(), "VK", "Тест", "", "Проверка VK → Bark");
            RelayService.wakeForced(this);
            refresh();
            Toast.makeText(this, R.string.test_queued, Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.refresh).setOnClickListener(v -> {
            VkRelayListener.reconnect(this);
            log.append("statusRefresh sent=" + events.sentCount()
                    + " failed=" + events.failedCount()
                    + " pending=" + events.pendingCount()
                    + " listener=" + (VkRelayListener.isConnected() ? 1 : 0));
            refresh();
        });
        findViewById(R.id.share).setOnClickListener(v -> shareLog());
        findViewById(R.id.clear_log).setOnClickListener(v -> confirmClearLog());
        findViewById(R.id.update_app).setOnClickListener(v -> checkRelease(true));
        updateInstall.setOnClickListener(v -> installUpdate());
        findViewById(R.id.restart).setOnClickListener(v -> restartService());
        findViewById(R.id.stop).setOnClickListener(v -> {
            RelayService.setEnabled(this, false);
            stopService(new Intent(this, RelayService.class));
            log.append("service=paused");
            refresh();
        });
        findViewById(R.id.battery).setOnClickListener(v -> openBatteryOptimization());

        RelayService.start(this, "activity");
        VkRelayListener.reconnect(this);
        refresh();
        checkRelease(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!receiverRegistered) {
            IntentFilter filter = new IntentFilter();
            filter.addAction(RelayService.ACTION_SENT);
            filter.addAction(RelayService.ACTION_FAILED);
            registerReceiver(resultReceiver, filter);
            receiverRegistered = true;
        }
        VkRelayListener.reconnect(this);
        refresh();
    }

    @Override
    protected void onPause() {
        if (receiverRegistered) {
            unregisterReceiver(resultReceiver);
            receiverRegistered = false;
        }
        super.onPause();
    }

    private void logSaveError(String stage, String detail) {
        log.append("saveError stage=" + stage + " detail=" + detail);
    }

    private static boolean noHiddenWhitespace(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isWhitespace(c) || c == '\u00A0' || c == '\u2007' || c == '\u202F') {
                return false;
            }
        }
        return true;
    }

    private void updateKeyVisibility() {
        int visibility = encryptBox.isChecked() ? View.VISIBLE : View.GONE;
        keyLabel.setVisibility(visibility);
        keyField.setVisibility(visibility);
    }

    private void updateSecretStatus() {
        deviceStatus.setText(store.hasSecret("bark_device_key") ? R.string.installed : R.string.not_installed);
        keyStatus.setText(store.hasSecret("bark_key") ? R.string.installed : R.string.not_installed);
    }

    /** Подмена исполнителя чтения БД/лога в тестах: прямой запуск вместо фонового потока. */
    static void setRefreshExecutor(Executor executor) {
        refreshExecutor = executor != null ? executor : Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "ui-refresh");
            thread.setDaemon(true);
            return thread;
        });
    }

    private void refresh() {
        if (!RelayService.isEnabled(this)) {
            statusView.setText(R.string.status_stopped);
        } else if (!listenerEnabled()) {
            statusView.setText(R.string.status_disabled);
        } else if (!VkRelayListener.isConnected()) {
            statusView.setText(R.string.status_not_connected);
        } else {
            statusView.setText(R.string.status_enabled);
        }
        final Executor executor = refreshExecutor;
        executor.execute(() -> {
            final int pending = events.pendingCount();
            final int sent = events.sentCount();
            final int failed = events.failedCount();
            final String tail = log.tail(3);
            Runnable apply = () -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                queueView.setText(getString(R.string.queue, pending));
                sentView.setText(getString(R.string.sent, sent));
                failedView.setText(getString(R.string.failed, failed));
                logTailView.setText(tail.isEmpty() ? "—" : tail);
            };
            if (Looper.myLooper() == Looper.getMainLooper()) {
                apply.run();
            } else {
                mainHandler.post(apply);
            }
        });
    }

    private boolean listenerEnabled() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        if (flat == null) {
            return false;
        }
        ComponentName component = new ComponentName(this, VkRelayListener.class);
        return flat.contains(component.getClassName());
    }

    private void showCurrentVersion() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            versionCurrent.setText(getString(R.string.version_installed, info.versionName, info.versionCode));
        } catch (Exception e) {
            versionCurrent.setText(R.string.version_unknown);
        }
        versionLatest.setText(R.string.version_checking);
    }

    /** Проверка релиза на GitHub и обновление строк «Установлено»/«На GitHub». */
    private void checkRelease(boolean manual) {
        if (updating) {
            return;
        }
        if (!manual && System.currentTimeMillis() - AppUpdater.lastAttemptAt(this) < CHECK_INTERVAL_MS) {
            // Автопроверка не чаще раза в час: не тратим лимит GitHub API на каждый запуск.
            AppUpdater.Release cached = AppUpdater.lastKnown(this);
            if (cached != null) {
                showCachedRelease(cached);
            }
            return;
        }
        updating = true;
        final Button button = findViewById(R.id.update_app);
        if (manual) {
            button.setEnabled(false);
            updateStatus.setText(R.string.update_checking);
            log.append("updateCheck start");
        }
        versionLatest.setText(R.string.version_checking);
        AppUpdater.markAttempt(this);
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            String latestText;
            String message;
            String pageUrl = null;
            AppUpdater.Release available = null;
            try {
                AppUpdater.Release release = AppUpdater.check();
                AppUpdater.saveLastKnown(app, release);
                int current = AppUpdater.currentVersion(app);
                String releaseName = displayName(release);
                available = release.versionCode > current ? release : null;
                if (release.versionCode > current) {
                    latestText = getString(R.string.version_latest_new, releaseName, release.tag);
                    message = getString(R.string.update_ready, release.tag);
                    pageUrl = release.pageUrl;
                    log.append("updateAvailable version=" + release.versionCode
                            + " current=" + current);
                } else {
                    latestText = getString(R.string.version_latest, releaseName, release.tag);
                    message = getString(R.string.update_none, release.tag);
                    if (manual) {
                        log.append("updateCheck none remote=" + release.versionCode
                                + " current=" + current);
                    }
                }
            } catch (Exception e) {
                String detail = LogStore.describe(e);
                AppUpdater.Release cached = AppUpdater.lastKnown(app);
                int current = 0;
                try {
                    current = AppUpdater.currentVersion(app);
                } catch (Exception ignored) {
                    // Версия недоступна — кэш всё равно можно показать.
                }
                if (cached != null) {
                    latestText = getString(R.string.version_latest_cached,
                            formatCheckTime(AppUpdater.lastCheckedAt(app)),
                            displayName(cached), cached.tag);
                    available = cached.versionCode > current ? cached : null;
                    log.append("updateCheck cached version=" + cached.versionCode);
                } else {
                    latestText = getString(R.string.version_latest_error, detail);
                }
                message = getString(R.string.update_error, detail);
                log.append("updateError " + detail);
                if (manual) {
                    // API мог быть заблокирован лимитом — страница релизов откроется в браузере.
                    pageUrl = RELEASES_PAGE;
                }
            }
            final String latest = latestText;
            final String result = message;
            final String url = pageUrl;
            final AppUpdater.Release ready = available;
            mainHandler.post(() -> {
                updating = false;
                button.setEnabled(true);
                versionLatest.setText(latest);
                updateStatus.setText(result);
                pendingRelease = ready;
                updateInstall.setEnabled(ready != null && !installing);
                if (manual && url != null) {
                    openReleasePage(url);
                }
            });
        }, "app-updater").start();
    }

    /** Показывает последнюю успешную проверку, не обращаясь к сети. */
    private void showCachedRelease(AppUpdater.Release cached) {
        int current = 0;
        try {
            current = AppUpdater.currentVersion(this);
        } catch (Exception ignored) {
            // Сравнение не удалось — установку всё равно проверит compareInstall.
        }
        versionLatest.setText(getString(R.string.version_latest_cached,
                formatCheckTime(AppUpdater.lastCheckedAt(this)), displayName(cached), cached.tag));
        pendingRelease = cached.versionCode > current ? cached : null;
        updateInstall.setEnabled(pendingRelease != null && !installing);
    }

    private static String displayName(AppUpdater.Release release) {
        return release.name == null || release.name.isEmpty() ? release.tag : release.name;
    }

    private static String formatCheckTime(long millis) {
        return new SimpleDateFormat("dd.MM HH:mm", Locale.US).format(new Date(millis));
    }

    /** Скачивает APK последнего релиза и открывает системный установщик. */
    private void installUpdate() {
        if (installing || updating) {
            return;
        }
        final AppUpdater.Release release = pendingRelease;
        if (release == null) {
            updateStatus.setText(R.string.update_no_release);
            log.append("updateInstall noRelease");
            checkRelease(true);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            log.append("updateInstall needInstallPermission");
            Toast.makeText(this, R.string.update_need_permission, Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                updateStatus.setText(getString(R.string.update_error, LogStore.describe(e)));
                log.append("updateSettingsError " + LogStore.describe(e));
            }
            return;
        }
        installing = true;
        updateInstall.setEnabled(false);
        findViewById(R.id.update_app).setEnabled(false);
        updateStatus.setText(R.string.update_downloading);
        log.append("updateInstall start version=" + release.versionCode);
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            try {
                File apk = AppUpdater.download(app, release);
                log.append("updateInstall downloaded bytes=" + apk.length());
                final String problem = AppUpdater.installProblem(app, apk);
                if (problem != null) {
                    log.append("updateInstall blocked: " + problem);
                    mainHandler.post(() -> {
                        installing = false;
                        updateStatus.setText(getString(R.string.update_install_blocked, problem));
                        updateInstall.setEnabled(true);
                        findViewById(R.id.update_app).setEnabled(true);
                    });
                    return;
                }
                mainHandler.post(() -> {
                    installing = false;
                    updateStatus.setText(R.string.update_downloaded);
                    updateInstall.setEnabled(true);
                    findViewById(R.id.update_app).setEnabled(true);
                    installApk();
                });
            } catch (Exception e) {
                log.append("updateInstallError " + LogStore.describe(e));
                mainHandler.post(() -> {
                    installing = false;
                    updateStatus.setText(getString(R.string.update_error, LogStore.describe(e)));
                    updateInstall.setEnabled(true);
                    findViewById(R.id.update_app).setEnabled(true);
                });
            }
        }, "app-updater-download").start();
    }

    private void installApk() {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(ApkProvider.URI, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(intent);
            updateStatus.setText(R.string.update_installing);
            log.append("updateInstall installerOpened");
        } catch (Exception e) {
            updateStatus.setText(getString(R.string.update_error, LogStore.describe(e)));
            log.append("updateInstallError " + LogStore.describe(e));
        }
    }

    private void openReleasePage(String url) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(intent);
        } catch (Exception e) {
            updateStatus.setText(getString(R.string.update_error, LogStore.describe(e)));
            log.append("updatePageError " + LogStore.describe(e));
        }
    }

    /** Принудительная остановка фонового сервиса и последующий запуск. */
    private void restartService() {
        RelayService.setEnabled(this, true);
        stopService(new Intent(this, RelayService.class));
        RelayService.start(this, "restart");
        log.append("service=restartRequested");
        refresh();
    }

    /**
     * Открывает системный экран, где можно снять ограничения батареи для приложения.
     * Набор экранов отличается по прошивкам, поэтому пробуем несколько вариантов по порядку.
     */
    private void openBatteryOptimization() {
        Uri packageUri = Uri.fromParts("package", getPackageName(), null);
        List<Intent> candidates = new ArrayList<>();
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        if (power == null || !power.isIgnoringBatteryOptimizations(getPackageName())) {
            candidates.add(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri));
        }
        candidates.add(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        // Действие без публичной константы в Settings; используется на части прошивок.
        candidates.add(new Intent("android.settings.BATTERY_OPTIMIZATION_SETTINGS"));
        // На части прошивок отдельных экранов батареи нет — открываем карточку приложения.
        candidates.add(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri));

        String lastError = "нет подходящего экрана настроек";
        for (Intent intent : candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(intent);
                log.append("batterySettings " + intent.getAction());
                return;
            } catch (Exception e) {
                lastError = intent.getAction() + ": " + LogStore.describe(e);
            }
        }
        log.append("batterySettingsError " + lastError);
        Toast.makeText(this, getString(R.string.battery_error, lastError), Toast.LENGTH_LONG).show();
    }

    /** Очистка диагностического лога только после подтверждения. */
    private void confirmClearLog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.clear_log_title)
                .setMessage(R.string.clear_log_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.clear, (dialog, which) -> {
                    log.clear();
                    log.append("log=cleared");
                    refresh();
                })
                .show();
    }

    private void shareLog() {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, getString(R.string.log_subject));
        send.putExtra(Intent.EXTRA_TEXT, getString(R.string.log_body));
        send.putExtra(Intent.EXTRA_STREAM, LogProvider.URI);
        send.setClipData(ClipData.newRawUri("log", LogProvider.URI));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(send, getString(R.string.share_title)));
    }
}
