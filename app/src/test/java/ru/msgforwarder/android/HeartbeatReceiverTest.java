package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** Heartbeat поднимает сервис с учётом паузы и не падает при запрете фонового старта. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public final class HeartbeatReceiverTest {
    private Application app;
    private SharedPreferences prefs;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        prefs = app.getSharedPreferences(RelayService.PREFS, Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        new LogStore(app).clear();
    }

    private Context mockContext() {
        Context context = mock(Context.class);
        when(context.getPackageName()).thenReturn(app.getPackageName());
        when(context.getSharedPreferences(RelayService.PREFS, Context.MODE_PRIVATE)).thenReturn(prefs);
        when(context.getApplicationContext()).thenReturn(app);
        return context;
    }

    @Test
    public void heartbeatStartsRelayService() {
        Context context = mockContext();

        new HeartbeatReceiver().onReceive(context, new Intent());

        ArgumentCaptor<Intent> captor = ArgumentCaptor.forClass(Intent.class);
        verify(context).startForegroundService(captor.capture());
        assertEquals(RelayService.class.getName(), captor.getValue().getComponent().getClassName());
        assertEquals("heartbeat", captor.getValue().getStringExtra(RelayService.EXTRA_REASON));
    }

    @Test
    public void heartbeatDoesNotStartPausedService() {
        prefs.edit().putBoolean(RelayService.KEY_ENABLED, false).commit();
        Context context = mockContext();

        new HeartbeatReceiver().onReceive(context, new Intent());

        verify(context, never()).startForegroundService(any());
    }

    @Test
    public void startFailureIsLoggedInsteadOfThrown() {
        Context context = mockContext();
        doThrow(new IllegalStateException("фоновый старт запрещён"))
                .when(context).startForegroundService(any());

        new HeartbeatReceiver().onReceive(context, new Intent());

        assertTrue(new LogStore(app).tail(5).contains("heartbeatStartError"));
    }
}
