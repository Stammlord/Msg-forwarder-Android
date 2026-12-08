package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.app.Notification;
import android.app.Person;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.os.Parcelable;
import android.os.Process;
import android.provider.Settings;
import android.service.notification.StatusBarNotification;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/** Разбор уведомлений VK: фильтрация, поля события, лимиты и дедупликация. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public final class VkRelayListenerTest {
    private static final String VK = "com.vk.im";
    private static final String DB = "relay.db";

    private Application context;
    private VkRelayListener listener;
    private EventStore events;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.deleteDatabase(DB);
        new LogStore(context).clear();
        try {
            java.lang.reflect.Field field = VkRelayListener.class.getDeclaredField("lastReconnect");
            field.setAccessible(true);
            field.set(null, 0L);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        listener = Robolectric.buildService(VkRelayListener.class).create().get();
        events = new EventStore(context);
    }

    @After
    public void tearDown() {
        events.close();
        context.deleteDatabase(DB);
        new LogStore(context).clear();
    }

    @Test
    public void notificationsFromOtherAppsAreIgnored() {
        post("com.telegram", extras("Чат", "Привет"), 1000L);
        assertEquals(0, events.pendingCount());
    }

    @Test
    public void nullStatusBarNotificationIsIgnored() {
        listener.onNotificationPosted(null);
        assertEquals(0, events.pendingCount());
    }

    @Test
    public void notificationWithoutExtrasIsIgnored() {
        post(VK, null, 1000L);
        assertEquals(0, events.pendingCount());
    }

    @Test
    public void textNotificationIsEnqueuedWithFallbackSender() {
        post(VK, extras("Чат", "Привет"), 1000L);

        assertEquals(1, events.pendingCount());
        EventStore.Event event = events.nextPending();
        assertEquals("VK", event.source);
        assertEquals("Чат", event.chat);
        assertEquals("Чат", event.sender);
        assertEquals("Привет", event.text);
        assertEquals(1000L, event.ts);
        assertEquals(0, event.attempts);
        assertEquals(64, event.key.length());
    }

    @Test
    public void emptyTitleProducesEmptyChatAndSender() {
        post(VK, extras("", "Привет"), 1000L);

        EventStore.Event event = events.nextPending();
        assertEquals("", event.chat);
        assertEquals("", event.sender);
        assertEquals("Привет", event.text);
    }

    @Test
    public void emptyTitleFallsBackToHashedGroupId() {
        Bundle extras = extras("", "Привет");
        extras.putCharSequence("group_id_extra_key", "group-1");
        post(VK, extras, 1000L);

        String expected = "чат " + sha256("group-1").substring(0, 8);
        assertEquals(expected, events.nextPending().chat);
    }

    @Test
    public void messagesArrayIsEnqueuedWithSenderAndTime() {
        post(VK, extrasWithMessages("Чат",
                message("one", "Иван", 10L),
                message("two", "Пётр", 20L)), 999L);

        assertEquals(2, events.pendingCount());
        List<EventStore.Event> drained = drain();
        assertEquals("one", drained.get(0).text);
        assertEquals("Иван", drained.get(0).sender);
        assertEquals(10L, drained.get(0).ts);
        assertEquals("two", drained.get(1).text);
        assertEquals("Пётр", drained.get(1).sender);
        assertEquals(20L, drained.get(1).ts);
    }

    @Test
    public void missingSenderFallsBackToChat() {
        post(VK, extrasWithMessages("Чат", message("hi", null, 5L)), 5L);
        assertEquals("Чат", events.nextPending().sender);
    }

    @Test
    public void emptySenderFallsBackToChat() {
        post(VK, extrasWithMessages("Чат", message("hi", "", 5L)), 5L);
        assertEquals("Чат", events.nextPending().sender);
    }

    @Test
    public void senderPersonNameIsUsedWhenSenderIsMissing() {
        Bundle message = message("hi", null, 5L);
        message.putParcelable("sender_person", new Person.Builder().setName("Пётр").build());
        post(VK, extrasWithMessages("Чат", message), 5L);

        assertEquals("Пётр", events.nextPending().sender);
    }

    @Test
    public void messagesWithoutTextAreSkipped() {
        post(VK, extrasWithMessages("Чат",
                message("", "Иван", 1L),
                message(null, "Иван", 2L),
                message("ok", "Иван", 3L)), 3L);

        assertEquals(1, events.pendingCount());
        assertEquals("ok", events.nextPending().text);
    }

    @Test
    public void nonBundleMessageItemsAreSkipped() {
        Bundle extras = new Bundle();
        extras.putCharSequence(Notification.EXTRA_TITLE, "Чат");
        extras.putParcelableArray(Notification.EXTRA_MESSAGES,
                new Parcelable[]{new Intent(), message("ok", "Иван", 5L)});
        post(VK, extras, 5L);

        assertEquals(1, events.pendingCount());
        assertEquals("ok", events.nextPending().text);
    }

    @Test
    public void onlyLastTwentyMessagesAreKept() {
        Bundle[] messages = new Bundle[25];
        for (int i = 0; i < messages.length; i++) {
            messages[i] = message("m" + (i + 1), "Иван", i + 1L);
        }
        post(VK, extrasWithMessages("Чат", messages), 1L);

        assertEquals(20, events.pendingCount());
        List<EventStore.Event> drained = drain();
        assertEquals("m6", drained.get(0).text);
        assertEquals(6L, drained.get(0).ts);
        assertEquals("m25", drained.get(drained.size() - 1).text);
    }

    @Test
    public void repeatedNotificationIsDeduplicated() {
        Bundle extras = extras("Чат", "Привет");
        post(VK, extras, 1000L);
        post(VK, extras, 1000L);

        assertEquals(1, events.pendingCount());
    }

    @Test
    public void textIsCleanedBeforeStoring() {
        post(VK, extras("Чат", "a\nb\tc\u0001d"), 1L);
        assertEquals("a b cd", events.nextPending().text);
    }

    @Test
    public void longTextIsTruncatedTo2048Chars() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 3000; i++) {
            text.append('x');
        }
        post(VK, extras("Чат", text.toString()), 1L);

        EventStore.Event event = events.nextPending();
        assertEquals(2048, event.text.length());
        assertTrue(event.text.matches("x{2048}"));
    }

    @Test
    public void messageTimeFallsBackToPostTime() {
        post(VK, extrasWithMessages("Чат", message("hi", "Иван", null)), 777L);
        assertEquals(777L, events.nextPending().ts);
    }

    @Test
    public void messagesTakePriorityOverExtraText() {
        Bundle extras = extras("Чат", "fallback");
        extras.putParcelableArray(Notification.EXTRA_MESSAGES,
                new Bundle[]{message("from-messages", "Иван", 5L)});
        post(VK, extras, 5L);

        assertEquals(1, events.pendingCount());
        assertEquals("from-messages", events.nextPending().text);
    }

    @Test
    public void eventKeyIsSha256OfSourceChatTimeSenderAndText() {
        post(VK, extras("Чат", "Привет"), 1000L);

        String expected = sha256("VK|Чат|1000|Чат|Привет");
        assertEquals(expected, events.recentKeys(1).get(0));
    }

    @Test
    public void keyUsesTruncatedText() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 3000; i++) {
            text.append('y');
        }
        post(VK, extras("Чат", text.toString()), 1L);

        String expected = sha256("VK|Чат|1|Чат|" + text.substring(0, 2048));
        assertEquals(expected, events.recentKeys(1).get(0));
    }

    @Test
    public void plainTextOnForeignChannelIsIgnored() {
        post(VK, extras("Чат", "Привет"), 1000L, "other_channel");
        assertEquals(0, events.pendingCount());
    }

    @Test
    public void messagingStyleOnForeignChannelIsAccepted() {
        post(VK, extrasWithMessages("Чат", message("hi", "Иван", 5L)), 5L, "other_channel");
        assertEquals(1, events.pendingCount());
    }

    @Test
    public void extraTextIsUsedWhenMessagesHaveNoText() {
        Bundle extras = extras("Чат", "фото");
        extras.putParcelableArray(Notification.EXTRA_MESSAGES,
                new Bundle[]{message(null, "Иван", 5L)});
        post(VK, extras, 777L);

        EventStore.Event event = events.nextPending();
        assertEquals("фото", event.text);
        assertEquals(777L, event.ts);
    }

    @Test
    public void skippedChannelIsLogged() {
        post(VK, extras("Чат", "Привет"), 1L, "other_channel");

        assertEquals(0, events.pendingCount());
        assertTrue(new LogStore(context).tail(5).contains("skipChannel=other_channel"));
    }

    @Test
    public void msgKeysAreListedByName() {
        post(VK, extrasWithMessages("Чат", message("hi", "Иван", 5L)), 5L);

        String log = new LogStore(context).tail(5);
        assertTrue(log.contains("msgKeys=["));
        assertTrue(log.contains("text"));
        assertFalse(log.contains("KeySet@"));
    }

    @Test
    public void duplicatesAreCounted() {
        Bundle extras = extras("Чат", "Привет");
        post(VK, extras, 1000L);
        post(VK, extras, 1000L);

        assertTrue(new LogStore(context).tail(5).contains("duplicates=1"));
    }

    private void post(String pkg, Bundle extras, long postTime) {
        post(pkg, extras, postTime, null);
    }

    private void post(String pkg, Bundle extras, long postTime, String channel) {
        Notification notification;
        if (channel == null) {
            notification = new Notification();
        } else {
            notification = new Notification.Builder(context, channel)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .build();
        }
        notification.extras = extras;
        StatusBarNotification sbn = new StatusBarNotification(pkg, pkg, 1, null, 1000, 1000, 0,
                notification, Process.myUserHandle(), postTime);
        listener.onNotificationPosted(sbn);
    }

    private static Bundle extras(String title, String text) {
        Bundle extras = new Bundle();
        extras.putCharSequence(Notification.EXTRA_TITLE, title);
        extras.putCharSequence(Notification.EXTRA_TEXT, text);
        return extras;
    }

    private static Bundle extrasWithMessages(String title, Bundle... messages) {
        Bundle extras = new Bundle();
        extras.putCharSequence(Notification.EXTRA_TITLE, title);
        extras.putParcelableArray(Notification.EXTRA_MESSAGES, messages);
        return extras;
    }

    private static Bundle message(String text, String sender, Long time) {
        Bundle message = new Bundle();
        if (text != null) {
            message.putCharSequence("text", text);
        }
        if (sender != null) {
            message.putCharSequence("sender", sender);
        }
        if (time != null) {
            message.putLong("time", time);
        }
        return message;
    }

    @Test
    public void reconnectWithoutPermissionDoesNotLogOrThrow() {
        new LogStore(context).clear();

        VkRelayListener.reconnect(context);

        assertEquals("", new LogStore(context).tail(5));
    }

    @Test
    public void reconnectTogglesComponentWhenPermissionGranted() {
        Settings.Secure.putString(context.getContentResolver(), "enabled_notification_listeners",
                new ComponentName(context, VkRelayListener.class).flattenToString());
        new LogStore(context).clear();

        VkRelayListener.reconnect(context);
        org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks();
        org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks();

        String log = new LogStore(context).tail(10);
        assertTrue(log.contains("listener=componentDisabled"));
        assertTrue(log.contains("listener=componentToggled"));
    }

    private List<EventStore.Event> drain() {
        List<EventStore.Event> result = new ArrayList<>();
        EventStore.Event event;
        while ((event = events.nextPending()) != null) {
            result.add(event);
            events.markSent(event.key, event.sentAt);
        }
        return result;
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (byte b : digest) {
                out.append(String.format("%02x", b & 0xff));
            }
            return out.toString();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
