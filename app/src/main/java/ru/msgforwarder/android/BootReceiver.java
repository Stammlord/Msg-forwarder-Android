package ru.msgforwarder.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            // После перезагрузки сервис нужно поднять заново.
            RelayService.start(context, "boot");
        } else if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            // При обновлении APK система убивает процесс и отменяет все alarm'ы.
            // Без этого мост лежит до первого ручного открытия приложения.
            if (RelayService.isEnabled(context)) {
                RelayService.start(context, "update");
                new LogStore(context).append("service=startAfterUpdate");
            }
        }
    }
}
