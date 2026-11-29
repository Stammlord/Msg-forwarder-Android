package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import android.content.Context;
import android.content.Intent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** BootReceiver запускает мост только по BOOT_COMPLETED. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public final class BootReceiverTest {
    @Test
    public void bootCompletedStartsRelayService() {
        Context context = mock(Context.class);
        when(context.getPackageName()).thenReturn("ru.msgforwarder.android");

        new BootReceiver().onReceive(context, new Intent(Intent.ACTION_BOOT_COMPLETED));

        ArgumentCaptor<Intent> captor = ArgumentCaptor.forClass(Intent.class);
        verify(context).startForegroundService(captor.capture());
        Intent started = captor.getValue();
        assertEquals(RelayService.class.getName(), started.getComponent().getClassName());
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
