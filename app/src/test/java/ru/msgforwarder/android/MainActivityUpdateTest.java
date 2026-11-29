package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Intent;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Проверка подключения кнопки обновления и запуска системного установщика без сети. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public final class MainActivityUpdateTest {
    private ActivityController<MainActivity> controller;
    private MainActivity activity;

    @Before
    public void setUp() {
        controller = Robolectric.buildActivity(MainActivity.class).setup();
        activity = controller.get();
    }

    @After
    public void tearDown() {
        controller.pause().stop().destroy();
    }

    @Test
    public void updateButtonAndVersionAreShown() {
        Button button = activity.findViewById(R.id.update_app);
        TextView status = activity.findViewById(R.id.update_status);
        assertNotNull(button);
        assertEquals(activity.getString(R.string.update_app), button.getText().toString());
        assertTrue(status.getText().toString().startsWith("Версия"));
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
    public void installOpensViewerWithApkProviderUri() throws Exception {
        Method install = MainActivity.class.getDeclaredMethod("installApk");
        install.setAccessible(true);
        install.invoke(activity);

        Intent started = shadowOf(activity).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(Intent.ACTION_VIEW, started.getAction());
        assertEquals(ApkProvider.URI, started.getData());
        assertEquals("application/vnd.android.package-archive", started.getType());
        assertTrue((started.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
        assertEquals(activity.getString(R.string.update_installing),
                ((TextView) activity.findViewById(R.id.update_status)).getText().toString());
    }

    @Test
    public void updateButtonIsEnabledByDefault() {
        View button = activity.findViewById(R.id.update_app);
        assertTrue(button.isEnabled());
    }
}
