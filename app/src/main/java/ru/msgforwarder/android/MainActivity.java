package ru.msgforwarder.android;

import android.app.Activity;
import android.content.ComponentName;
import android.content.ClipData;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

public final class MainActivity extends Activity {
    private SecretStore store;
    private EventStore events;
    private TextView statusView;
    private TextView queueView;
    private TextView deviceStatus;
    private TextView keyStatus;
    private CheckBox encryptBox;
    private View keyLabel;
    private EditText keyField;
    private EditText deviceField;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        store = new SecretStore(this);
        events = new EventStore(this);
        statusView = findViewById(R.id.status);
        queueView = findViewById(R.id.queue);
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

        findViewById(R.id.access).setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));

        findViewById(R.id.save).setOnClickListener(v -> {
            String deviceValue = device.getText().toString().trim();
            String keyValue = key.getText().toString().trim();
            boolean deviceOk = store.putSecret("bark_device_key", deviceValue);
            boolean keyOk = encryptBox.isChecked()
                    ? store.putSecret("bark_key", keyValue)
                    : store.hasSecret("bark_key");
            store.put("bark_server", server.getText().toString().trim());
            store.put("bark_title", title.getText().toString().trim());
            store.put("bark_group", group.getText().toString().trim());
            store.put("bark_sound", sound.getText().toString().trim());
            store.putBoolean("bark_encrypt", encryptBox.isChecked());

            boolean verified = deviceOk && keyOk
                    && deviceValue.equals(store.getSecret("bark_device_key", ""))
                    && (!encryptBox.isChecked() || keyValue.equals(store.getSecret("bark_key", "")));
            updateSecretStatus();
            refresh();
            if (verified) {
                Toast.makeText(this, "Сохранено", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Ошибка сохранения секретов", Toast.LENGTH_LONG).show();
            }
        });

        findViewById(R.id.test).setOnClickListener(v -> {
            long now = System.currentTimeMillis();
            events.enqueue("test-" + now, now, "VK", "Тест", "", "Проверка VK → Bark");
            refresh();
        });

        findViewById(R.id.refresh).setOnClickListener(v -> refresh());
        findViewById(R.id.share).setOnClickListener(v -> shareLog());

        RelayService.start(this);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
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
