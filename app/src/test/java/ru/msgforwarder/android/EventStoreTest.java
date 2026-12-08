package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.database.sqlite.SQLiteDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Field;
import java.util.List;

/** Поведение персистентной очереди: дедупликация, статусы, повторы, лимит строк. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public final class EventStoreTest {
    private static final String DB = "relay.db";

    private Application context;
    private EventStore store;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.deleteDatabase(DB);
        store = new EventStore(context);
    }

    @After
    public void tearDown() {
        store.close();
        context.deleteDatabase(DB);
    }

    @Test
    public void emptyQueueReturnsNull() {
        assertNull(store.nextPending());
        assertEquals(0, store.pendingCount());
        assertEquals(0, store.sentCount());
        assertEquals(0, store.failedCount());
        assertTrue(store.recentKeys(10).isEmpty());
    }

    @Test
    public void enqueueStoresAllFields() {
        long receivedAt = System.currentTimeMillis();
        assertTrue(store.enqueue("key-1", 1700000000000L, receivedAt, "VK", "Чат", "Иван", "Привет"));

        EventStore.Event event = store.nextPending();
        assertEquals("key-1", event.key);
        assertEquals(1700000000000L, event.ts);
        assertEquals("VK", event.source);
        assertEquals("Чат", event.chat);
        assertEquals("Иван", event.sender);
        assertEquals("Привет", event.text);
        assertEquals(0, event.attempts);
        assertEquals(receivedAt, event.receivedAt);
        assertEquals(1, store.pendingCount());
    }

    @Test
    public void duplicateKeyIsIgnored() {
        assertTrue(store.enqueue("same", 1L, System.currentTimeMillis(), "VK", "Чат", "Иван", "первое"));
        assertFalse(store.enqueue("same", 2L, System.currentTimeMillis(), "VK", "Чат", "Иван", "второе"));
        assertEquals(1, store.pendingCount());

        EventStore.Event event = store.nextPending();
        assertEquals("первое", event.text);
        assertEquals(1L, event.ts);
    }

    @Test
    public void duplicateAfterSentIsNotResent() {
        store.enqueue("same", 1L, System.currentTimeMillis(), "VK", "Чат", "Иван", "текст");
        store.markSent("same", System.currentTimeMillis());
        assertFalse(store.enqueue("same", 2L, System.currentTimeMillis(), "VK", "Чат", "Иван", "текст"));
        assertNull(store.nextPending());
        assertEquals(1, store.sentCount());
    }

    @Test
    public void nextPendingReturnsOldestEventFirst() {
        store.enqueue("later", 300L, System.currentTimeMillis(), "VK", "Чат", "Иван", "3");
        store.enqueue("earliest", 100L, System.currentTimeMillis(), "VK", "Чат", "Иван", "1");
        store.enqueue("middle", 200L, System.currentTimeMillis(), "VK", "Чат", "Иван", "2");

        assertEquals("earliest", store.nextPending().key);
        store.markSent("earliest", System.currentTimeMillis());
        assertEquals("middle", store.nextPending().key);
        store.markSent("middle", System.currentTimeMillis());
        assertEquals("later", store.nextPending().key);
    }

    @Test
    public void markSentMovesEventOutOfQueue() {
        store.enqueue("key", 1L, System.currentTimeMillis(), "VK", "Чат", "Иван", "текст");
        store.markSent("key", System.currentTimeMillis());

        assertNull(store.nextPending());
        assertEquals(0, store.pendingCount());
        assertEquals(1, store.sentCount());
        assertEquals(0, store.failedCount());
    }

    @Test
    public void firstFailureDelaysRetry() {
        store.enqueue("key", System.currentTimeMillis(), System.currentTimeMillis(), "VK", "Чат", "Иван", "текст");
        store.markFailed("key");

        assertNull(store.nextPending()); // бэкофф 1 минута ещё не истёк

        makeRetryDue("key");
        EventStore.Event event = store.nextPending();
        assertEquals("key", event.key);
        assertEquals(1, event.attempts);
        assertEquals(1, store.pendingCount());
        assertEquals(0, store.failedCount());
    }

    @Test
    public void oldQueuedMessageStillWaitsAfterFailure() {
        // Регресс: бэкофф раньше считался от ts сообщения, и старая запись
        // сжигала все попытки подряд без ожидания.
        store.enqueue("key", 1L, System.currentTimeMillis(), "VK", "Чат", "Иван", "текст");
        store.markFailed("key");

        assertNull(store.nextPending());
    }

    @Test
    public void secondFailureKeepsEventPendingWithTwoAttempts() {
        store.enqueue("key", System.currentTimeMillis(), System.currentTimeMillis(), "VK", "Чат", "Иван", "текст");
        store.markFailed("key");
        store.markFailed("key");

        // SQLite вычисляет CASE по старому значению attempts, поэтому после второй
        // ошибки событие ещё в очереди (поведение зафиксировано в AUDIT.md).
        makeRetryDue("key");
        EventStore.Event event = store.nextPending();
        assertEquals("key", event.key);
        assertEquals(2, event.attempts);
        assertEquals(1, store.pendingCount());
        assertEquals(0, store.failedCount());
    }

    @Test
    public void thirdFailureKeepsEventPending() {
        store.enqueue("key", System.currentTimeMillis(), System.currentTimeMillis(), "VK", "Чат", "Иван", "текст");
        store.markFailed("key");
        store.markFailed("key");
        store.markFailed("key");

        makeRetryDue("key");
        EventStore.Event event = store.nextPending();
        assertEquals("key", event.key);
        assertEquals(3, event.attempts);
        assertEquals(1, store.pendingCount());
        assertEquals(0, store.failedCount());
    }

    @Test
    public void fourthFailureKeepsEventPending() {
        store.enqueue("key", System.currentTimeMillis(), System.currentTimeMillis(), "VK", "Чат", "Иван", "текст");
        store.markFailed("key");
        store.markFailed("key");
        store.markFailed("key");
        store.markFailed("key");

        makeRetryDue("key");
        EventStore.Event event = store.nextPending();
        assertEquals("key", event.key);
        assertEquals(4, event.attempts);
        assertEquals(1, store.pendingCount());
        assertEquals(0, store.failedCount());
    }

    @Test
    public void fifthFailureMarksEventFailed() {
        store.enqueue("key", 1L, System.currentTimeMillis(), "VK", "Чат", "Иван", "текст");
        store.markFailed("key");
        store.markFailed("key");
        store.markFailed("key");
        store.markFailed("key");
        store.markFailed("key");

        assertNull(store.nextPending());
        assertEquals(0, store.pendingCount());
        assertEquals(1, store.failedCount());
    }

    @Test
    public void repeatedFailureKeepsFailedStatus() {
        store.enqueue("key", 1L, System.currentTimeMillis(), "VK", "Чат", "Иван", "текст");
        store.markFailed("key");
        store.markFailed("key");
        store.markFailed("key");
        store.markFailed("key");
        store.markFailed("key");
        store.markFailed("key");

        assertNull(store.nextPending());
        assertEquals(1, store.failedCount());
    }

    @Test
    public void failedEventIsNotRetried() {
        store.enqueue("key", 1L, System.currentTimeMillis(), "VK", "Чат", "Иван", "текст");
        store.markFailed("key");
        store.markFailed("key");
        store.markFailed("key");
        store.markFailed("key");
        store.markFailed("key");
        assertNull(store.nextPending());
    }

    @Test
    public void recentKeysAreOrderedNewestFirstAndLimited() {
        store.enqueue("old", 10L, System.currentTimeMillis(), "VK", "Чат", "Иван", "1");
        store.enqueue("new", 30L, System.currentTimeMillis(), "VK", "Чат", "Иван", "3");
        store.enqueue("mid", 20L, System.currentTimeMillis(), "VK", "Чат", "Иван", "2");

        List<String> all = store.recentKeys(10);
        assertEquals(3, all.size());
        assertEquals("new", all.get(0));
        assertEquals("mid", all.get(1));
        assertEquals("old", all.get(2));

        List<String> limited = store.recentKeys(2);
        assertEquals(2, limited.size());
        assertEquals("new", limited.get(0));
        assertEquals("mid", limited.get(1));
    }

    @Test
    public void nullFieldsAreStoredAsNull() {
        assertTrue(store.enqueue("key", 1L, System.currentTimeMillis(), null, null, null, null));
        EventStore.Event event = store.nextPending();
        assertEquals("key", event.key);
        assertEquals(0, event.attempts);
        assertNull(event.source);
        assertNull(event.chat);
        assertNull(event.sender);
        assertNull(event.text);
    }

    @Test
    public void longTextAndUnicodeRoundTrip() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 5000; i++) {
            text.append('ж');
        }
        String value = text + " 😀 \"кавычки\"\n";
        store.enqueue("key", 1L, System.currentTimeMillis(), "VK", "Чат", "Иван", value);
        assertEquals(value, store.nextPending().text);
    }

    @Test
    public void queueIsTrimmedToMaxRows() throws Exception {
        int maxRows = maxRows();
        int extra = 5;
        for (int i = 0; i < maxRows + extra; i++) {
            store.enqueue("k" + i, i, System.currentTimeMillis(), "VK", "Чат", "Иван", "m" + i);
        }

        assertEquals(maxRows, store.pendingCount());
        List<String> keys = store.recentKeys(maxRows + extra);
        assertEquals(maxRows, keys.size());
        assertEquals("k" + (maxRows + extra - 1), keys.get(0));
        assertEquals("k" + extra, keys.get(keys.size() - 1));
    }

    @Test
    public void upgradeFromVersion2KeepsQueuedEvents() throws Exception {
        store.close();
        context.deleteDatabase(DB);
        File path = context.getDatabasePath(DB);
        path.getParentFile().mkdirs();
        SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(path, null);
        db.execSQL("CREATE TABLE events (event_key TEXT PRIMARY KEY, ts INTEGER, source TEXT, "
                + "chat TEXT, sender TEXT, text TEXT, status INTEGER DEFAULT 0, "
                + "attempts INTEGER DEFAULT 0, received_at INTEGER, sent_at INTEGER)");
        db.execSQL("INSERT INTO events (event_key, ts, source, chat, sender, text, status, attempts, received_at) "
                + "VALUES ('old', 5, 'VK', 'Чат', 'Иван', 'сообщение', 0, 0, 5)");
        db.setVersion(2);
        db.close();

        store = new EventStore(context);

        EventStore.Event event = store.nextPending();
        assertEquals("old", event.key);
        assertEquals("сообщение", event.text);
        assertEquals(5, event.receivedAt);
    }

    @Test
    public void queueDiagnosticsReportOldestRetryingAndSize() {
        long now = System.currentTimeMillis();
        assertEquals(0, store.oldestPendingAt());
        assertEquals(0, store.retryingCount());

        store.enqueue("a", now - 5000, now - 5000, "VK", "Чат", "Иван", "1");
        store.enqueue("b", now, now - 1000, "VK", "Чат", "Иван", "2");
        assertEquals(now - 5000, store.oldestPendingAt());
        assertEquals(0, store.retryingCount());
        assertTrue(store.sizeBytes() > 0);

        store.markFailed("a");
        assertEquals(1, store.retryingCount());

        store.markSent("b", now);
        assertEquals(now - 5000, store.oldestPendingAt());

        for (int i = 0; i < 4; i++) {
            store.markFailed("a");
        }
        assertEquals(0, store.oldestPendingAt());
        assertEquals(1, store.failedCount());
    }

    private void makeRetryDue(String key) {
        store.getWritableDatabase().execSQL("UPDATE events SET last_attempt_at=? WHERE event_key=?",
                new Object[]{System.currentTimeMillis() - 16 * 60_000L, key});
    }

    private static int maxRows() throws Exception {
        Field field = EventStore.class.getDeclaredField("MAX_ROWS");
        field.setAccessible(true);
        return field.getInt(null);
    }
}
