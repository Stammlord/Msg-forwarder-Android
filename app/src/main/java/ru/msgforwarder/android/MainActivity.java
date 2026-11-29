package ru.msgforwarder.android;

import android.app.Activity;
import android.content.ComponentName;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;

public final class MainActivity extends Activity {
    private static final String PREFS = "diagnostic";
    private static final String KEY_MARKER = "marker";
    private static final String KEY_ALL_PACKAGES = "all_packages";

    private LogStore logStore;
    private TextView statusView;
    private TextView logView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        logStore = new LogStore(this);
        statusView = findViewById(R.id.status);
        logView = findViewById(R.id.log);

        EditText marker = findViewById(R.id.marker);
        marker.setText(getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_MARKER, "TEST 123"));
        marker.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putString(KEY_MARKER, s.toString()).apply();
            }
        });

        CheckBox allPackages = findViewById(R.id.all_packages);
        allPackages.setChecked(getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean(KEY_ALL_PACKAGES, false));
        allPackages.setOnCheckedChangeListener((button, checked) ->
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putBoolean(KEY_ALL_PACKAGES, checked).apply());

        findViewById(R.id.access).setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        findViewById(R.id.refresh).setOnClickListener(v -> refresh());
        findViewById(R.id.show).setOnClickListener(v ->
                logView.setText(logStore.tail(200)));
        findViewById(R.id.clear).setOnClickListener(v -> {
            logStore.clear();
            logView.setText("");
        });
        Button share = findViewById(R.id.share);
        share.setOnClickListener(v -> shareLog());
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        boolean enabled = listenerEnabled();
        statusView.setText(enabled ? R.string.status_enabled : R.string.status_disabled);
        logView.setText(logStore.tail(200));
    }

    private boolean listenerEnabled() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        if (flat == null) {
            return false;
        }
        ComponentName component = new ComponentName(this, DiagnosticNotificationListener.class);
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
