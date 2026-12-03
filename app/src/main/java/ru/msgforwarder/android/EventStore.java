package ru.msgforwarder.android;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** Персистентная очередь событий с дедупликацией по ключу сообщения. */
final class EventStore extends SQLiteOpenHelper {
    private static final String DB = "relay.db";
    private static final int VERSION = 2;
    private static final String TABLE = "events";
    private static final int MAX_ROWS = 5000;

    EventStore(Context context) {
        super(context.getApplicationContext(), DB, null, VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        // Удаленные строки должны возвращать место в файле БД, иначе флеш растет бесконтрольно.
        db.execSQL("PRAGMA auto_vacuum=FULL");
        db.execSQL("CREATE TABLE " + TABLE + " ("
                + "event_key TEXT PRIMARY KEY, ts INTEGER, source TEXT, chat TEXT, sender TEXT, "
                + "text TEXT, status INTEGER DEFAULT 0, attempts INTEGER DEFAULT 0, "
                + "received_at INTEGER, sent_at INTEGER)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS " + TABLE);
        onCreate(db);
    }

    boolean enqueue(String key, long ts, long receivedAt, String source, String chat, String sender, String text) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put("event_key", key);
        values.put("ts", ts);
        values.put("source", source);
        values.put("chat", chat);
        values.put("sender", sender);
        values.put("text", text);
        values.put("received_at", receivedAt);
        long row = db.insertWithOnConflict(TABLE, null, values, SQLiteDatabase.CONFLICT_IGNORE);
        if (row < 0) {
            return false;
        }
        db.execSQL("DELETE FROM " + TABLE + " WHERE event_key IN "
                + "(SELECT event_key FROM " + TABLE + " ORDER BY ts DESC LIMIT -1 OFFSET ?)",
                new Object[]{MAX_ROWS});
        return true;
    }

    private static long backoffMs(int attempts) {
        if (attempts <= 0) return 0;
        // 1m, 2m, 4m, 8m, max 15m
        long ms = 60_000L << (attempts - 1);
        return Math.min(ms, 15 * 60 * 1000L);
    }

    Event nextPending() {
        SQLiteDatabase db = getReadableDatabase();
        long now = System.currentTimeMillis();
        // Берём кандидатов подходящих по backoff (attempts=0 или прошло достаточно времени с последней попытки)
        // sent_at обновляется только при успехе, для неудач используем ts + backoff как эвристику следующего окна.
        // Упрощённый подход: выбираем статус=0, сортируем по ts, в цикле пропускаем те, чей backoff не истёк.
        Cursor cursor = db.query(TABLE, new String[]{"event_key", "ts", "source", "chat", "sender", "text", "attempts", "received_at", "sent_at"},
                "status=0", null, null, null, "ts ASC", "10");
        try {
            while (cursor.moveToNext()) {
                int attempts = cursor.getInt(6);
                long ts = cursor.getLong(1);
                if (attempts > 0) {
                    long nextAttemptAt = ts + backoffMs(attempts);
                    if (now < nextAttemptAt) {
                        continue; // ещё рано ретраить это событие
                    }
                }
                return new Event(
                        cursor.getString(0), ts, cursor.getLong(7), cursor.getString(2),
                        cursor.getString(3), cursor.getString(4), cursor.getString(5), cursor.getLong(8), attempts);
            }
            return null;
        } finally {
            cursor.close();
        }
    }

    void markSent(String key, long sentAt) {
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("UPDATE " + TABLE + " SET status=1, sent_at=? WHERE event_key=?", new Object[]{sentAt, key});
    }

    void markFailed(String key) {
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("UPDATE " + TABLE + " SET attempts=attempts+1, status=CASE WHEN attempts+1>=5 THEN 2 ELSE 0 END "
                + "WHERE event_key=?", new Object[]{key});
    }

    int countByStatus(int status) {
        SQLiteDatabase db = getReadableDatabase();
        Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM " + TABLE + " WHERE status=?",
                new String[]{String.valueOf(status)});
        try {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        } finally {
            cursor.close();
        }
    }

    int pendingCount() {
        return countByStatus(0);
    }

    int sentCount() {
        return countByStatus(1);
    }

    int failedCount() {
        return countByStatus(2);
    }

    List<String> recentKeys(int limit) {
        SQLiteDatabase db = getReadableDatabase();
        Cursor cursor = db.rawQuery("SELECT event_key FROM " + TABLE + " ORDER BY ts DESC LIMIT ?",
                new String[]{String.valueOf(limit)});
        List<String> keys = new ArrayList<>();
        try {
            while (cursor.moveToNext()) {
                keys.add(cursor.getString(0));
            }
        } finally {
            cursor.close();
        }
        return keys;
    }

    static final class Event {
        final String key;
        final long ts;
        final long receivedAt;
        final long sentAt;
        final String source;
        final String chat;
        final String sender;
        final String text;
        final int attempts;

        Event(String key, long ts, long receivedAt, String source, String chat, String sender, String text, long sentAt, int attempts) {
            this.key = key;
            this.ts = ts;
            this.receivedAt = receivedAt;
            this.source = source;
            this.chat = chat;
            this.sender = sender;
            this.text = text;
            this.sentAt = sentAt;
            this.attempts = attempts;
        }
    }
}
