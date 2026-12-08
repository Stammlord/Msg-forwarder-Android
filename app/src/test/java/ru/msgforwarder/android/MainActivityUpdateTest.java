package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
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

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Проверка подключения кнопки обновления без обращения к сети. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public final class MainActivityUpdateTest {
    private ActivityController<MainActivity> controller;
    private MainActivity activity;

    @Before
    public void setUp() {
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
    }

    @Test
    public void updateButtonAndVersionAreShown() {
        Button button = activity.findViewById(R.id.update_app);
        TextView current = activity.findViewById(R.id.version_current);
        TextView latest = activity.findViewById(R.id.version_latest);
        assertNotNull(button);
        assertEquals(activity.getString(R.string.update_app), button.getText().toString());
        assertTrue(current.getText().toString().startsWith("Установлено"));
        assertNotNull(latest.getText().toString());
    }

    @Test
    public void repeatedClickWhileUpdatingIsIgnored() throws Exception {
        TextView status = activity.findViewById(R.id.update_status);
        String before = status.getText().toString();
        Field updating = MainActivity.class.getDeclaredField("updating");
        updating.setAccessible(true);
        updating.set(activity, true);

        activity.findViewById(R.id.update_app).performClick();

        assertEquals(before, status.getText().toString());
    }

    @Test
    public void openReleasePageStartsBrowserIntent() throws Exception {
        Method open = MainActivity.class.getDeclaredMethod("openReleasePage", String.class);
        open.setAccessible(true);
        String url = "https://github.com/Stammlord/Msg-forwarder-Android/releases/tag/3";
        open.invoke(activity, url);

        Intent started = shadowOf(activity).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(Intent.ACTION_VIEW, started.getAction());
        assertEquals(Uri.parse(url), started.getData());
        assertTrue((started.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
    }

    @Test
    public void statusDoesNotOpenSettingsAutomatically() {
        Settings.Secure.putString(activity.getContentResolver(), "enabled_notification_listeners",
                new ComponentName(activity, VkRelayListener.class).flattenToString());

        activity.findViewById(R.id.refresh).performClick();
        org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks();

        assertEquals(null, shadowOf(activity).getNextStartedActivity());
    }

    @Test
    public void updateButtonIsEnabledByDefault() {
        View button = activity.findViewById(R.id.update_app);
        assertTrue(button.isEnabled());
    }

    @Test
    public void installButtonStartsDisabled() {
        View button = activity.findViewById(R.id.update_install);
        assertNotNull(button);
        assertTrue(!button.isEnabled());
    }

    @Test
    public void cachedSameVersionDoesNotEnableInstallButton() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        int current = AppUpdater.currentVersion(app);
        AppUpdater.saveLastKnown(app, new AppUpdater.Release(current, String.valueOf(current),
                "тест", "https://github.com/Stammlord/Msg-forwarder-Android/releases/tag/" + current,
                "https://github.com/Stammlord/Msg-forwarder-Android/releases/download/" + current + "/app-debug.apk",
                "0000000000000000000000000000000000000000000000000000000000000000"));

        ActivityController<MainActivity> second = Robolectric.buildActivity(MainActivity.class).setup();
        try {
            View button = second.get().findViewById(R.id.update_install);
            assertFalse(button.isEnabled());
        } finally {
            second.pause().stop().destroy();
        }
    }
}
