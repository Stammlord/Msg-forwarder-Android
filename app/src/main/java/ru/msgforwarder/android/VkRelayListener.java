package ru.msgforwarder.android;

import android.app.Notification;
import android.app.Person;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Принимает уведомления VK Messenger и кладёт сообщения в персистентную очередь. */
public final class VkRelayListener extends NotificationListenerService {
    private static final String VK_MESSENGER = "com.vk.im";
    private static final String MESSAGE_CHANNEL = "private_messages_ver2";
    private static final int MAX_TEXT = 2048;
    private static final int MAX_MESSAGES = 20;

    private static volatile boolean connected;
    private static volatile long lastReconnect;

    /**
     * Привязка к системе иногда не восстанавливается после обновления APK.
     * requestRebind есть не всегда достаточно (OEM-прошивки), поэтому дополнительно
     * переключаем состояние компонента — это заставляет систему заново привязать слушатель.
     */
    static void reconnect(Context context) {
        if (!listenerEnabled(context) || connected) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastReconnect < 5000L) {
            return;
        }
        lastReconnect = now;
        final Context app = context.getApplicationContext();
        final LogStore log = new LogStore(app);
        final ComponentName component = new ComponentName(app, VkRelayListener.class);
        try {
            requestRebind(component);
            log.append("listener=rebindRequested");
        } catch (Throwable t) {
            log.append("listener=rebindError " + LogStore.describe(t));
        }
        // Мгновенное DISABLED→ENABLED прошивка может «свернуть» и не перепривязать слушатель.
        // Разносим переключение по времени, не открывая системные настройки.
        Handler handler = new Handler(Looper.getMainLooper());
        handler.postDelayed(() -> {
            try {
                app.getPackageManager().setComponentEnabledSetting(component,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP);
                log.append("listener=componentDisabled");
            } catch (Throwable t) {
                log.append("listener=toggleError " + LogStore.describe(t));
            }
            handler.postDelayed(() -> {
                try {
                    app.getPackageManager().setComponentEnabledSetting(component,
                            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                            PackageManager.DONT_KILL_APP);
                    log.append("listener=componentToggled");
                    requestRebind(component);
                    log.append("listener=rebindRequested");
                } catch (Throwable t) {
                    log.append("listener=toggleError " + LogStore.describe(t));
                }
            }, 1000L);
        }, 1000L);
    }

    static boolean isConnected() {
        return connected;
    }

    private static boolean listenerEnabled(Context context) {
        String flat = Settings.Secure.getString(context.getContentResolver(),
                "enabled_notification_listeners");
        return flat != null && flat.contains(new ComponentName(context, VkRelayListener.class).getClassName());
    }

    private EventStore store;
    private LogStore log;

    @Override
    public void onCreate() {
        super.onCreate();
        store = new EventStore(this);
        log = new LogStore(this);
        RelayService.start(this, "listener");
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        connected = true;
        int active = 0;
        try {
            StatusBarNotification[] list = getActiveNotifications();
            active = list == null ? 0 : list.length;
        } catch (Throwable t) {
            log.append("listener=activeError " + LogStore.describe(t));
        }
        log.append("listener=connected active=" + active);
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        connected = false;
        log.append("listener=disconnected");
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || !VK_MESSENGER.equals(sbn.getPackageName())) {
            return;
        }
        try {
            handle(sbn);
        } catch (Throwable t) {
            log.append("postError " + LogStore.describe(t));
        }
    }

    private void handle(StatusBarNotification sbn) {
        Notification notification = sbn.getNotification();
        Bundle extras = notification.extras;
        if (extras == null) {
            return;
        }
        CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
        String chat = title == null ? "" : clean(title.toString());
        CharSequence groupId = extras.getCharSequence("group_id_extra_key");
        if (chat.isEmpty() && groupId != null) {
            chat = "чат " + hash(groupId.toString()).substring(0, 8);
        }

        int added = 0;
        int duplicates = 0;
        boolean keysLogged = false;
        Parcelable[] raw = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        // Канал сообщений VK Messenger — private_messages_ver2. Уведомления других каналов
        // без MessagingStyle (звонки, служебные) не пересылаем; сообщения из бесед могут
        // приходить на другом канале, но с массивом android.messages.
        String channelId = notification.getChannelId();
        if (raw == null && channelId != null && !MESSAGE_CHANNEL.equals(channelId)) {
            log.append("skipChannel=" + channelId);
            return;
        }
        if (raw != null) {
            // Массив растёт от старых сообщений к новым: при переполнении берём последние.
            int start = Math.max(0, raw.length - MAX_MESSAGES);
            for (int i = start; i < raw.length; i++) {
                Parcelable item = raw[i];
                if (!(item instanceof Bundle)) {
                    continue;
                }
                Bundle message = (Bundle) item;
                CharSequence text = message.getCharSequence("text");
                CharSequence sender = message.getCharSequence("sender");
                if (sender == null || sender.length() == 0) {
                    Parcelable person = message.getParcelable("sender_person");
                    if (person instanceof Person && ((Person) person).getName() != null) {
                        sender = ((Person) person).getName();
                    }
                }
                long ts = message.getLong("time", sbn.getPostTime());
                if (text == null || text.length() == 0) {
                    continue;
                }
                String senderName = sender == null || sender.length() == 0 ? chat : clean(sender.toString());
                if (senderName.isEmpty() && !chat.isEmpty()) {
                    senderName = chat;
                }
                if (!keysLogged) {
                    keysLogged = true;
                    log.append("msgKeys=" + keyList(message.keySet()));
                }
                if (enqueue(ts, chat, senderName, text.toString())) {
                    added++;
                } else {
                    duplicates++;
                }
            }
        }
        if (added == 0) {
            // Массив был, но текста в нём нет (фото/стикер) — берём EXTRA_TEXT как есть.
            CharSequence text = extras.getCharSequence(Notification.EXTRA_TEXT);
            if (text != null && text.length() > 0) {
                if (enqueue(sbn.getPostTime(), chat, chat, text.toString())) {
                    added++;
                } else {
                    duplicates++;
                }
            }
        }
        if (added > 0 || duplicates > 0) {
            log.append("accepted=" + added + " duplicates=" + duplicates);
        } else {
            log.append("postedEmpty pkg=" + sbn.getPackageName() + " channel=" + channelId);
        }
        if (added > 0) {
            RelayService.wake(this);
        }
    }

    private boolean enqueue(long ts, String chat, String sender, String text) {
        String cleanText = clean(text);
        if (cleanText.isEmpty()) {
            return false;
        }
        if (cleanText.length() > MAX_TEXT) {
            cleanText = cleanText.substring(0, MAX_TEXT);
        }
        String key = hash("VK|" + chat + "|" + ts + "|" + sender + "|" + cleanText);
        return store.enqueue(key, ts, System.currentTimeMillis(), "VK", chat, sender, cleanText);
    }

    /** Ключи Bundle одной строкой: [text,sender,time] вместо бесполезного KeySet@hash. */
    private static String keyList(java.util.Set<String> keys) {
        StringBuilder out = new StringBuilder("[");
        for (String key : keys) {
            if (out.length() > 1) {
                out.append(',');
            }
            out.append(key);
        }
        return out.append(']').toString();
    }

    private static String clean(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\r' || c == '\n' || c == '\t') {
                out.append(' ');
            } else if (c >= 0x20) {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                out.append(String.format("%02x", b & 0xff));
            }
            return out.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 недоступен", e);
        }
    }
}
