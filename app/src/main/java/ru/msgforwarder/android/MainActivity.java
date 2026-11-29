package ru.msgforwarder.android;

import android.app.Activity;
import android.content.ComponentName;
import android.content.ClipData;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;

public final class MainActivity extends Activity {
    private SecretStore store;
    private EventStore events;
    private TextView statusView;
    private TextView queueView;
    private CheckBox encryptBox;
    private View keyLabel;
    private EditText keyField;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        store = new SecretStore(this);
        events = new EventStore(this);
        statusView = findViewById(R.id.status);
        queueView = findViewById(R.id.queue);

        EditText server = findViewById(R.id.server);
        EditText device = findViewById(R.id.device);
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

        encryptBox = findViewById(R.id.encrypt);
        encryptBox.setChecked(store.getBoolean("bark_encrypt", false));
        encryptBox.setOnCheckedChangeListener((button, checked) -> updateKeyVisibility());
        updateKeyVisibility();

        findViewById(R.id.access).setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));

        findViewById(R.id.save).setOnClickListener(v -> {
            store.put("bark_server", server.getText().toString().trim());
            store.putSecret("bark_device_key", device.getText().toString().trim());
            store.put("bark_title", title.getText().toString().trim());
            store.put("bark_group", group.getText().toString().trim());
            store.put("bark_sound", sound.getText().toString().trim());
            store.putBoolean("bark_encrypt", encryptBox.isChecked());
            store.putSecret("bark_key", key.getText().toString().trim());
            refresh();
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
