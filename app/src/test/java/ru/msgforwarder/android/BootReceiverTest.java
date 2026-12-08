package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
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

/** BootReceiver запускает мост только по BOOT_COMPLETED и с учётом паузы. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public final class BootReceiverTest {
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
    public void bootCompletedStartsRelayService() {
        Context context = mockContext();

        new BootReceiver().onReceive(context, new Intent(Intent.ACTION_BOOT_COMPLETED));

        ArgumentCaptor<Intent> captor = ArgumentCaptor.forClass(Intent.class);
        verify(context).startForegroundService(captor.capture());
        Intent started = captor.getValue();
        assertEquals(RelayService.class.getName(), started.getComponent().getClassName());
        assertEquals("boot", started.getStringExtra(RelayService.EXTRA_REASON));
    }

    @Test
    public void bootCompletedDoesNotStartPausedService() {
        prefs.edit().putBoolean(RelayService.KEY_ENABLED, false).commit();
        Context context = mockContext();

        new BootReceiver().onReceive(context, new Intent(Intent.ACTION_BOOT_COMPLETED));

        verify(context, never()).startForegroundService(any());
        verify(context, never()).startService(any());
    }

    @Test
    public void packageReplacedRestartsRelayService() {
        Context context = mockContext();

        new BootReceiver().onReceive(context, new Intent(Intent.ACTION_MY_PACKAGE_REPLACED));

        ArgumentCaptor<Intent> captor = ArgumentCaptor.forClass(Intent.class);
        verify(context).startForegroundService(captor.capture());
        assertEquals(RelayService.class.getName(), captor.getValue().getComponent().getClassName());
        assertEquals("update", captor.getValue().getStringExtra(RelayService.EXTRA_REASON));
        assertTrue(new LogStore(app).tail(5).contains("service=startAfterUpdate"));
    }

    @Test
    public void packageReplacedDoesNotStartPausedService() {
        prefs.edit().putBoolean(RelayService.KEY_ENABLED, false).commit();
        Context context = mockContext();

        new BootReceiver().onReceive(context, new Intent(Intent.ACTION_MY_PACKAGE_REPLACED));

        verify(context, never()).startForegroundService(any());
    }

    @Test
    public void otherActionsAreIgnored() {
        Context context = mock(Context.class);
        new BootReceiver().onReceive(context, new Intent(Intent.ACTION_TIME_CHANGED));
        verifyNoInteractions(context);
    }

    @Test
    public void nullIntentIsIgnored() {
        Context context = mock(Context.class);
        new BootReceiver().onReceive(context, null);
        verifyNoInteractions(context);
    }
}
