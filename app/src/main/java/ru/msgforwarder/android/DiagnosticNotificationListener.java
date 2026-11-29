package ru.msgforwarder.android;

import android.app.Notification;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/** Слушает только VK/MAX и пишет обезличенные метаданные уведомлений. */
public final class DiagnosticNotificationListener extends NotificationListenerService {
    private static final String VK = "com.vkontakte.android";
    private static final String VK_MESSENGER = "com.vk.im";
    private static final String MAX = "ru.oneme.app";
    private static final String PREFS = "diagnostic";
    private static final String KEY_MARKER = "marker";
    private static final String KEY_ALL_PACKAGES = "all_packages";

    private LogStore logStore;

    @Override
    public void onCreate() {
        super.onCreate();
        logStore = new LogStore(this);
        // Сервис может стартовать раньше Activity — инициализируем маркер здесь.
        if (!getSharedPreferences(PREFS, MODE_PRIVATE).contains(KEY_MARKER)) {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(KEY_MARKER, "TEST 123").apply();
        }
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        logStore.append("event=connected");
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) {
                for (StatusBarNotification sbn : active) {
                    logNotification(sbn, "active");
                }
            }
        } catch (Throwable t) {
            logStore.append("activeError type=" + t.getClass().getSimpleName());
        }
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        logStore.append("event=disconnected");
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            logNotification(sbn, "posted");
        } catch (Throwable t) {
            // Разбор чужих extras не должен ронять запись лога.
            logStore.append("postedError type=" + t.getClass().getSimpleName()
                    + " pkg=" + (sbn == null ? "null" : sbn.getPackageName()));
        }
    }

    private void logNotification(StatusBarNotification sbn, String event) {
        String pkg = sbn.getPackageName();
        if (!watchAll() && !VK.equals(pkg) && !VK_MESSENGER.equals(pkg) && !MAX.equals(pkg)) {
            return;
        }
        Notification notification = sbn.getNotification();
        Bundle extras = notification.extras;

        StringBuilder line = new StringBuilder();
        line.append(event).append(" pkg=").append(pkg)
                .append(" id=").append(sbn.getId())
                .append(" keyHash=").append(hash(sbn.getKey()))
                .append(" postTime=").append(sbn.getPostTime())
                .append(" channel=").append(notification.getChannelId())
                .append(" groupLen=").append(length(sbn.getGroupKey()))
                .append(" groupHash=").append(hash(sbn.getGroupKey()))
                .append(" flags=0x").append(Integer.toHexString(notification.flags));

        if (extras != null) {
            line.append(" extras=").append(extras.size());
            int count = 0;
            for (String key : extras.keySet()) {
                if (count++ >= 64) {
                    line.append(" [truncated]");
                    break;
                }
                Object value = extras.get(key);
                line.append(" [").append(sanitize(key, 128)).append("]")
                        .append(typeOf(value))
                        .append(":len=").append(lengthOf(value));
            }
            CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence text = extras.getCharSequence(Notification.EXTRA_TEXT);
            line.append(" titleLen=").append(length(title))
                    .append(" textLen=").append(length(text))
                    .append(" subTextLen=").append(length(extras.getCharSequence(Notification.EXTRA_SUB_TEXT)))
                    .append(" selfLen=").append(length(extras.getCharSequence("android.selfDisplayName")))
                    .append(" isGroup=").append(extras.getBoolean("android.isGroupConversation", false));

            CharSequence groupId = extras.getCharSequence("group_id_extra_key");
            line.append(" groupIdLen=").append(length(groupId))
                    .append(" groupIdHash=").append(hash(groupId == null ? null : groupId.toString()));

            try {
                Parcelable[] rawMessages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
                if (rawMessages != null) {
                    line.append(" messagingCount=").append(rawMessages.length);
                    int msgIndex = 0;
                    for (Parcelable item : rawMessages) {
                        msgIndex++;
                        if (item instanceof Bundle) {
                            Bundle message = (Bundle) item;
                            CharSequence messageText = message.getCharSequence("text");
                            CharSequence sender = message.getCharSequence("sender");
                            line.append(" [msg").append(msgIndex).append("]")
                                    .append(" textLen=").append(length(messageText))
                                    .append(" senderLen=").append(length(sender))
                                    .append(" ts=").append(message.getLong("time", 0L))
                                    .append(" keys=").append(message.keySet());
                            appendMarker(line, messageText, getMarker());
                        } else {
                            line.append(" [msg").append(msgIndex).append("]type=").append(typeOf(item));
                        }
                    }
                }
            } catch (Throwable t) {
                line.append(" messagingError=").append(t.getClass().getSimpleName());
            }
            appendMarker(line, text, getMarker());
        } else {
            line.append(" extras=null");
        }
        logStore.append(line.toString());
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        String pkg = sbn.getPackageName();
        if (!watchAll() && !VK.equals(pkg) && !VK_MESSENGER.equals(pkg) && !MAX.equals(pkg)) {
            return;
        }
        logStore.append("removed pkg=" + pkg
                + " keyHash=" + hash(sbn.getKey())
                + " postTime=" + sbn.getPostTime());
    }

    private static void appendMarker(StringBuilder line, CharSequence text, String marker) {
        if (!marker.isEmpty() && text != null && marker.equals(text.toString())) {
            line.append(" MARKER_TEXT=").append(sanitize(text.toString(), 512));
        }
    }

    /** Убирает переводы строк и ограничивает длину, чтобы нельзя было подделать строку лога. */
    private static String sanitize(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        String cleaned = value.replace('\r', ' ').replace('\n', ' ');
        return cleaned.length() > maxLength ? cleaned.substring(0, maxLength) : cleaned;
    }

    private String getMarker() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_MARKER, "");
    }

    private boolean watchAll() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_ALL_PACKAGES, false);
    }

    private static String typeOf(Object value) {
        if (value == null) {
            return "null";
        }
        return value.getClass().getSimpleName();
    }

    private static int lengthOf(Object value) {
        if (value instanceof CharSequence) {
            return ((CharSequence) value).length();
        }
        if (value instanceof byte[]) {
            return ((byte[]) value).length;
        }
        if (value instanceof Object[]) {
            return ((Object[]) value).length;
        }
        if (value instanceof Number) {
            return String.valueOf(value).length();
        }
        return 0;
    }

    private static int length(CharSequence value) {
        return value == null ? 0 : value.length();
    }

    private static String hash(String value) {
        return value == null ? "null" : Integer.toHexString(value.hashCode());
    }
}
