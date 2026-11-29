package ru.msgforwarder.android;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ClipData;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.nio.charset.StandardCharsets;

public final class MainActivity extends Activity {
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
    private CheckBox encryptBox;
    private View keyLabel;
    private EditText keyField;
    private EditText deviceField;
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
            events.enqueue("test-" + now, now, "VK", "Тест", "", "Проверка VK → Bark");
            RelayService.wake(this);
            refresh();
            Toast.makeText(this, R.string.test_queued, Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.refresh).setOnClickListener(v -> refresh());
        findViewById(R.id.share).setOnClickListener(v -> shareLog());

        RelayService.start(this);
        refresh();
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

    private void refresh() {
        statusView.setText(listenerEnabled() ? R.string.status_enabled : R.string.status_disabled);
        queueView.setText(getString(R.string.queue, events.pendingCount()));
        sentView.setText(getString(R.string.sent, events.sentCount()));
        failedView.setText(getString(R.string.failed, events.failedCount()));
        String tail = log.tail(3);
        logTailView.setText(tail.isEmpty() ? "—" : tail);
    }

    private boolean listenerEnabled() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        if (flat == null) {
            return false;
        }
        ComponentName component = new ComponentName(this, VkRelayListener.class);
        return flat.contains(component.getClassName());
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
