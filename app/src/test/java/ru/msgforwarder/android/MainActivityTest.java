package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlertDialog;
import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowToast;

/** UI-настройки: значения по умолчанию, валидация и реакции на нажатия. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public final class MainActivityTest {
    private static final String DB = "relay.db";

    private Application context;
    private SharedPreferences prefs;
    private ActivityController<MainActivity> controller;
    private MainActivity activity;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        prefs = context.getSharedPreferences("relay", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        context.deleteDatabase(DB);
        new LogStore(context).clear();
        ShadowToast.reset();
        setConnected(false);
        MainActivity.setRefreshExecutor(Runnable::run);
        AppUpdater.setReleaseSource(() -> new AppUpdater.Release(
                6, "6", "0.2.4 — тест", "https://github.com/Stammlord/Msg-forwarder-Android/releases/tag/6",
                "https://github.com/Stammlord/Msg-forwarder-Android/releases/download/6/app-debug.apk",
                "0000000000000000000000000000000000000000000000000000000000000000"));

        controller = Robolectric.buildActivity(MainActivity.class).setup();
        activity = controller.get();
    }

    @After
    public void tearDown() {
        controller.pause().stop().destroy();
        AppUpdater.setReleaseSource(null);
        MainActivity.setRefreshExecutor(null);
        prefs.edit().clear().commit();
        context.deleteDatabase(DB);
        new LogStore(context).clear();
        setConnected(false);
    }

    private static void setConnected(boolean value) {
        try {
            java.lang.reflect.Field field = VkRelayListener.class.getDeclaredField("connected");
            field.setAccessible(true);
            field.set(null, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    public void showsDefaultsFromResources() {
        assertEquals("https://api.day.app", editText(R.id.server).getText().toString());
        assertEquals("VK Messenger", editText(R.id.title).getText().toString());
        assertEquals("", editText(R.id.group).getText().toString());
        assertEquals("", editText(R.id.sound).getText().toString());
        assertEquals(activity.getString(R.string.status_disabled), text(R.id.status));
        assertEquals(activity.getString(R.string.queue, 0), text(R.id.queue));
        assertEquals(activity.getString(R.string.sent, 0), text(R.id.sent));
        assertEquals(activity.getString(R.string.failed, 0), text(R.id.failed));
        assertEquals(activity.getString(R.string.not_installed), text(R.id.device_status));
        assertEquals(activity.getString(R.string.not_installed), text(R.id.key_status));
        assertEquals("—", text(R.id.log_tail));
    }

    @Test
    public void testButtonEnqueuesTestEvent() {
        activity.findViewById(R.id.test).performClick();

        EventStore events = new EventStore(context);
        try {
            assertEquals(1, events.pendingCount());
            assertTrue(events.recentKeys(1).get(0).startsWith("test-"));
        } finally {
            events.close();
        }
        assertEquals(activity.getString(R.string.test_queued), ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void statusButtonWritesCountersToLog() {
        activity.findViewById(R.id.refresh).performClick();

        String tail = new LogStore(context).tail(5);
        assertTrue(tail.contains("statusRefresh sent=0 failed=0 pending=0 listener=0"));
    }

    @Test
    public void refreshShowsQueueCounters() {
        EventStore events = new EventStore(context);
        try {
            events.enqueue("key", 1L, System.currentTimeMillis(), "VK", "Чат", "Иван", "текст");
        } finally {
            events.close();
        }

        activity.findViewById(R.id.refresh).performClick();

        assertEquals(activity.getString(R.string.queue, 1), text(R.id.queue));
    }

    @Test
    public void saveRejectsHttpServer() {
        editText(R.id.server).setText("http://api.day.app");
        editText(R.id.device).setText("device");

        activity.findViewById(R.id.save).performClick();

        assertNull(prefs.getString("bark_server", null));
        assertTrue(new LogStore(context).tail(5).contains("saveError stage=server"));
    }

    @Test
    public void saveRejectsServerWithPort() {
        editText(R.id.server).setText("https://api.day.app:8443");
        editText(R.id.device).setText("device");

        activity.findViewById(R.id.save).performClick();

        assertNull(prefs.getString("bark_server", null));
        assertTrue(new LogStore(context).tail(5).contains("saveError stage=server"));
    }

    @Test
    public void saveRejectsServerWithUserInfo() {
        editText(R.id.server).setText("https://user:pass@api.day.app");
        editText(R.id.device).setText("device");

        activity.findViewById(R.id.save).performClick();

        assertNull(prefs.getString("bark_server", null));
        assertTrue(new LogStore(context).tail(5).contains("saveError stage=server"));
    }

    @Test
    public void saveRejectsWhitespaceInDeviceKey() {
        editText(R.id.device).setText("de vice");

        activity.findViewById(R.id.save).performClick();

        assertNull(prefs.getString("bark_server", null));
        assertTrue(new LogStore(context).tail(5).contains("saveError stage=whitespace"));
    }

    @Test
    public void saveRejectsEmptyDeviceKey() {
        editText(R.id.device).setText("");

        activity.findViewById(R.id.save).performClick();

        assertNull(prefs.getString("bark_server", null));
        assertTrue(new LogStore(context).tail(5).contains("saveError stage=device"));
    }

    @Test
    public void saveRejectsWrongEncryptionKeyLength() {
        editText(R.id.device).setText("device");
        ((CheckBox) activity.findViewById(R.id.encrypt)).setChecked(true);
        editText(R.id.encrypt_key).setText("short");

        activity.findViewById(R.id.save).performClick();

        assertNull(prefs.getString("bark_server", null));
        assertTrue(new LogStore(context).tail(5).contains("saveError stage=key_length"));
    }

    @Test
    public void encryptionCheckboxTogglesKeyFields() {
        CheckBox encrypt = activity.findViewById(R.id.encrypt);
        View label = activity.findViewById(R.id.encrypt_key_label);
        View field = activity.findViewById(R.id.encrypt_key);

        assertEquals(View.GONE, label.getVisibility());
        assertEquals(View.GONE, field.getVisibility());

        encrypt.setChecked(true);

        assertEquals(View.VISIBLE, label.getVisibility());
        assertEquals(View.VISIBLE, field.getVisibility());

        encrypt.setChecked(false);

        assertEquals(View.GONE, label.getVisibility());
        assertEquals(View.GONE, field.getVisibility());
    }

    @Test
    public void showSecretsTogglesPasswordMask() {
        CheckBox showSecrets = activity.findViewById(R.id.show_secrets);
        EditText device = editText(R.id.device);

        assertEquals(InputType.TYPE_TEXT_VARIATION_PASSWORD, variation(device));

        showSecrets.setChecked(true);

        assertEquals(InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, variation(device));

        showSecrets.setChecked(false);

        assertEquals(InputType.TYPE_TEXT_VARIATION_PASSWORD, variation(device));
    }

    @Test
    public void listenerStatusIsUpdatedOnRefresh() throws Exception {
        ComponentName component = new ComponentName(activity, VkRelayListener.class);
        Settings.Secure.putString(context.getContentResolver(), "enabled_notification_listeners",
                component.flattenToString());
        setConnected(true);

        activity.findViewById(R.id.refresh).performClick();

        assertEquals(activity.getString(R.string.status_enabled), text(R.id.status));
    }

    @Test
    public void showsNotConnectedWhenPermissionGrantedButListenerIsDown() {
        ComponentName component = new ComponentName(activity, VkRelayListener.class);
        Settings.Secure.putString(context.getContentResolver(), "enabled_notification_listeners",
                component.flattenToString());

        activity.findViewById(R.id.refresh).performClick();

        assertEquals(activity.getString(R.string.status_not_connected), text(R.id.status));
    }

    @Test
    public void sentBroadcastForTestEventShowsSuccessToast() {
        Intent intent = new Intent(RelayService.ACTION_SENT);
        intent.setPackage(context.getPackageName());
        intent.putExtra(RelayService.EXTRA_KEY, "test-123");

        context.sendBroadcast(intent);
        shadowOf(Looper.getMainLooper()).idle();

        assertEquals(activity.getString(R.string.test_sent), ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void failedBroadcastForTestEventShowsFailureToast() {
        Intent intent = new Intent(RelayService.ACTION_FAILED);
        intent.setPackage(context.getPackageName());
        intent.putExtra(RelayService.EXTRA_KEY, "test-123");

        context.sendBroadcast(intent);
        shadowOf(Looper.getMainLooper()).idle();

        assertEquals(activity.getString(R.string.test_failed), ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void broadcastForRegularEventDoesNotShowToast() {
        Intent intent = new Intent(RelayService.ACTION_SENT);
        intent.setPackage(context.getPackageName());
        intent.putExtra(RelayService.EXTRA_KEY, "event-123");

        context.sendBroadcast(intent);
        shadowOf(Looper.getMainLooper()).idle();

        assertNull(ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void shareButtonOpensChooserWithLogUri() {
        activity.findViewById(R.id.share).performClick();

        Intent started = shadowOf(activity).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(Intent.ACTION_CHOOSER, started.getAction());
        Intent inner = started.getParcelableExtra(Intent.EXTRA_INTENT);
        assertNotNull(inner);
        assertEquals(Intent.ACTION_SEND, inner.getAction());
        assertEquals(LogProvider.URI, inner.getParcelableExtra(Intent.EXTRA_STREAM));
    }

    @Test
    public void batteryButtonAsksToExemptAppFromOptimization() {
        Button battery = activity.findViewById(R.id.battery);
        assertNotNull(battery);
        assertEquals(activity.getString(R.string.battery), battery.getText().toString());

        activity.findViewById(R.id.battery).performClick();

        Intent started = shadowOf(activity).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, started.getAction());
        assertEquals(Uri.fromParts("package", activity.getPackageName(), null), started.getData());
        assertTrue((started.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
    }

    @Test
    public void batteryButtonOpensOptimizationListWhenAppAlreadyExempt() {
        PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        shadowOf(power).setIgnoringBatteryOptimizations(activity.getPackageName(), true);

        activity.findViewById(R.id.battery).performClick();

        Intent started = shadowOf(activity).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, started.getAction());
        assertNull(started.getData());
        assertTrue((started.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
    }

    @Test
    public void stopButtonPausesUntilManualRestart() {
        activity.findViewById(R.id.stop).performClick();

        assertFalse(RelayService.isEnabled(context));
        assertEquals(activity.getString(R.string.status_stopped), text(R.id.status));

        activity.findViewById(R.id.restart).performClick();

        assertTrue(RelayService.isEnabled(context));
        assertNotEquals(activity.getString(R.string.status_stopped), text(R.id.status));
    }

    @Test
    public void clearLogCancelKeepsLog() {
        new LogStore(context).append("старый мусор");

        activity.findViewById(R.id.clear_log).performClick();
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(dialog);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();

        assertTrue(new LogStore(context).tail(5).contains("старый мусор"));
    }

    @Test
    public void clearLogConfirmationClearsLog() {
        new LogStore(context).append("старый мусор");

        activity.findViewById(R.id.clear_log).performClick();
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();

        String tail = new LogStore(context).tail(5);
        assertFalse(tail.contains("старый мусор"));
        assertTrue(tail.contains("log=cleared"));
    }

    private EditText editText(int id) {
        return activity.findViewById(id);
    }

    private String text(int id) {
        return ((TextView) activity.findViewById(id)).getText().toString();
    }

    private static int variation(EditText editText) {
        return editText.getInputType() & InputType.TYPE_MASK_VARIATION;
    }
}
