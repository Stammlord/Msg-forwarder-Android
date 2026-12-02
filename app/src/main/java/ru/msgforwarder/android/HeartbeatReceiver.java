package ru.msgforwarder.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Привязывается к AlarmManager.RTC_WAKEUP — heartbeat, не зависящий от заморозки процесса в Doze. */
public final class HeartbeatReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        context.startService(new Intent(context, RelayService.class));
    }
}
