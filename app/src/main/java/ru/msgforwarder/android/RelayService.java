package ru.msgforwarder.android;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.net.InetAddress;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;

/** Фоновый отправитель очереди в Bark. */
public final class RelayService extends Service {
    private static final String CHANNEL = "relay";
    private static final int NOTIFICATION_ID = 1;
    private static final long HEARTBEAT_MS = 5L * 60L * 1000L;
    private static final long PROBE_MS = 15L * 60L * 1000L;
    private static final long WAKE_TIMEOUT_MS = 60_000L; // 60 сек на медленный DNS/TCP
    static final String ACTION_SENT = "ru.msgforwarder.android.SENT";
    static final String ACTION_FAILED = "ru.msgforwarder.android.FAILED";
    static final String EXTRA_KEY = "event_key";
    static final String PREFS = "relay";
    static final String KEY_ENABLED = "relay_enabled";

    private static volatile boolean wakeRequested;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile boolean running;
    private PowerManager.WakeLock wakeLock;
    private EventStore store;
    private BarkSender sender;
    private LogStore log;
    private long startedAt;
    private long lastHeartbeat;
    private long lastProbe;
    private volatile boolean probing;

    /** Включён ли мост; «Остановить сервис» ставит false до ручного перезапуска. */
    static boolean isEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, true);
    }

    static void setEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_ENABLED, enabled).commit();
    }

    /** Запуск с учётом паузы: используется boot, heartbeat, слушателем и при старте. */
    static void start(Context context) {
        if (!isEnabled(context)) {
            return;
        }
        startNow(context);
    }

    /** Принудительный запуск по явному действию пользователя (тест/перезапуск). */
    static void startForced(Context context) {
        startNow(context);
    }

    private static void startNow(Context context) {
        Intent intent = new Intent(context, RelayService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    /** Разбудить рабочий поток сразу после постановки события в очередь. */
    static void wake(Context context) {
        wakeRequested = true;
        start(context);
    }

    /** Тестовая отправка: работает и при нажатой паузе. */
    static void wakeForced(Context context) {
        wakeRequested = true;
        startForced(context);
    }

    private void notifyResult(String action, String key) {
        Intent intent = new Intent(action);
        intent.setPackage(getPackageName());
        intent.putExtra(EXTRA_KEY, key);
        sendBroadcast(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        store = new EventStore(this);
        sender = new BarkSender(new SecretStore(this));
        log = new LogStore(this);
        PowerManager manager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "msgforwarder:send");
        createChannel();
        startForeground(NOTIFICATION_ID, buildNotification());
        running = true;
        startedAt = System.currentTimeMillis();
        lastHeartbeat = startedAt;
        lastProbe = startedAt;
        executor.execute(this::loop);
        scheduleHeartbeat();
        log.append("service=started");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        running = false;
        executor.shutdownNow();
        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        am.cancel(PendingIntent.getBroadcast(this, 0, new Intent(this, HeartbeatReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        log.append("service=stopped");
        super.onDestroy();
    }

    /** Heartbeat через AlarmManager.RTC_WAKEUP: не зависит от заморозки процесса в Doze. */
    private void scheduleHeartbeat() {
        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        Intent intent = new Intent(this, HeartbeatReceiver.class);
        PendingIntent pendingIntent = PendingIntent.getBroadcast(this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.setRepeating(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + HEARTBEAT_MS, HEARTBEAT_MS, pendingIntent);
    }

    private void loop() {
        while (running) {
            try {
                long now = System.currentTimeMillis();
                if (now - lastHeartbeat >= HEARTBEAT_MS) {
                    lastHeartbeat = now;
                    boolean listenerConnected = VkRelayListener.isConnected();
                    log.append("heartbeat uptime=" + ((now - startedAt) / 1000L)
                            + " sent=" + store.sentCount()
                            + " failed=" + store.failedCount()
                            + " pending=" + store.pendingCount()
                            + " listener=" + (listenerConnected ? 1 : 0));
                    if (!listenerConnected) {
                        VkRelayListener.reconnect(RelayService.this);
                    }
                }
                if (now - lastProbe >= PROBE_MS) {
                    lastProbe = now;
                    probeNetwork();
                }
                EventStore.Event event = store.nextPending();
                if (event == null) {
                    // Ждём не дольше 100 мс, но сразу просыпаемся по wake().
                    for (int i = 0; i < 20 && running && !wakeRequested; i++) {
                        sleep(100);
                    }
                    wakeRequested = false;
                    continue;
                }
                long wakeStart = System.currentTimeMillis();
                try {
                    wakeLock.acquire(WAKE_TIMEOUT_MS);
                    sender.send(event);
                    long sentAt = System.currentTimeMillis();
                    store.markSent(event.key, sentAt);
                    log.append("sent key=" + shortKey(event.key) + " delay=" + formatDelay(sentAt - event.receivedAt) + " min wake=" + (sentAt - wakeStart) + "ms");
                    notifyResult(ACTION_SENT, event.key);
                } catch (Throwable t) {
                    store.markFailed(event.key);
                    log.append("sendError key=" + shortKey(event.key) + " attempt=" + (event.attempts + 1) + " " + LogStore.describe(t));
                    notifyResult(ACTION_FAILED, event.key);
                } finally {
                    if (wakeLock.isHeld()) {
                        wakeLock.release();
                    }
                }
                // sleep убран — бэкoff теперь в EventStore.nextPending()
            } catch (Throwable t) {
                // Ошибка БД или цикла не должна убивать рабочий поток.
                log.append("loopError " + LogStore.describe(t));
                sleep(1000);
            }
        }
    }

    /** Редкая проверка DNS и доступности хоста Bark; выполняется вне рабочего потока очереди. */
    private void probeNetwork() {
        if (probing) {
            return;
        }
        probing = true;
        new Thread(() -> {
            try {
                String server = new SecretStore(this).get("bark_server", "https://api.day.app").trim();
                Uri uri = Uri.parse(server);
                String host = uri.getHost();
                if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null
                        || uri.getPort() != -1 || uri.getUserInfo() != null) {
                    log.append("net barkHost=invalid");
                    return;
                }
                try {
                    InetAddress.getByName(host);
                    log.append("net dnsBark=ok");
                } catch (Exception e) {
                    log.append("net dnsBark=" + LogStore.describe(e));
                }
                try {
                    InetAddress.getByName("ya.ru");
                    log.append("net dnsYandex=ok");
                } catch (Exception e) {
                    log.append("net dnsYandex=" + LogStore.describe(e));
                }
                HttpsURLConnection connection = null;
                try {
                    connection = (HttpsURLConnection) new URL("https://" + host + "/").openConnection();
                    connection.setInstanceFollowRedirects(false);
                    connection.setConnectTimeout(8000);
                    connection.setReadTimeout(8000);
                    connection.setRequestMethod("HEAD");
                    log.append("net barkHttp=" + connection.getResponseCode());
                } catch (Exception e) {
                    log.append("net barkHttp=" + LogStore.describe(e));
                } finally {
                    if (connection != null) {
                        connection.disconnect();
                    }
                }
            } finally {
                probing = false;
            }
        }, "net-probe").start();
    }

    /** Задержка между получением (NLS) и отправкой в Bark/Telegram, минуты. */
    private static String formatDelay(long millis) {
        if (millis < 0) {
            return "0.0";
        }
        return String.format(Locale.US, "%.1f", millis / 60000.0);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private static String shortKey(String key) {
        return key == null || key.length() < 8 ? "?" : key.substring(0, 8);
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel channel = new NotificationChannel(CHANNEL,
                        "Работа моста", NotificationManager.IMPORTANCE_LOW);
                manager.createNotificationChannel(channel);
            }
        }
    }

    private Bitmap launcherBitmap() {
        try {
            Drawable drawable = getResources().getDrawable(R.mipmap.ic_launcher, getTheme());
            Bitmap bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
            drawable.setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
            drawable.draw(new Canvas(bitmap));
            return bitmap;
        } catch (Exception ignored) {
            return null;
        }
    }

    private Notification buildNotification() {
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, CHANNEL);
        } else {
            builder = new Notification.Builder(this);
        }
        return builder
                .setSmallIcon(R.drawable.ic_stat_notify)
                .setLargeIcon(launcherBitmap())
                .setContentTitle("Мост VK → Bark")
                .setContentText("Пересылка уведомлений активна")
                .setOngoing(true)
                .build();
    }
}
