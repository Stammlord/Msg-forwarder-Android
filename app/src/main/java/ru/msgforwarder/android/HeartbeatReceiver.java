package ru.msgforwarder.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Привязывается к AlarmManager.RTC_WAKEUP — heartbeat, не зависящий от заморозки процесса в Doze. */
public final class HeartbeatReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            // Учитывает паузу «Остановить сервис» и сам выбирает startForegroundService.
            RelayService.start(context, "heartbeat");
        } catch (Throwable t) {
            // На части прошивок фоновый старт сервиса может быть запрещён — heartbeat не должен падать.
            new LogStore(context).append("heartbeatStartError " + LogStore.describe(t));
        }
    }
}
