package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;

/** Приватный диагностический лог: запись, чтение хвоста, очистка и ротация. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public final class LogStoreTest {
    private static final long MAX_BYTES = 1024L * 1024L;

    private Application context;
    private LogStore log;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        log = new LogStore(context);
        log.clear();
    }

    @After
    public void tearDown() {
        log.clear();
    }

    @Test
    public void tailReturnsEmptyStringWhenFileDoesNotExist() {
        assertEquals("", log.tail(10));
        assertFalse(log.currentFile().exists());
    }

    @Test
    public void appendWritesLinesAndTailReturnsLastLines() {
        log.append("first");
        log.append("second");
        log.append("third");

        assertEquals("first\nsecond\nthird\n", stripTimestamps(log.tail(10)));
        assertEquals("second\nthird\n", stripTimestamps(log.tail(2)));
        assertEquals("third\n", stripTimestamps(log.tail(1)));
    }

    @Test
    public void tailWithZeroLinesReturnsEmptyString() {
        log.append("line");
        assertEquals("", log.tail(0));
    }

    @Test
    public void tailKeepsUnicode() {
        log.append("Привет, мир! 😀");
        assertEquals("Привет, мир! 😀\n", stripTimestamps(log.tail(5)));
    }

    @Test
    public void clearDeletesCurrentLog() {
        log.append("line");
        assertTrue(log.currentFile().exists());

        log.clear();

        assertFalse(log.currentFile().exists());
        assertEquals("", log.tail(10));
    }

    @Test
    public void appendRotatesFileWhenSizeLimitReached() {
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < MAX_BYTES + 10; i++) {
            big.append('a');
        }
        log.append(big.toString());
        assertTrue(log.currentFile().length() >= MAX_BYTES);

        log.append("after-rotation");

        File backup = new File(context.getFilesDir(), "diagnostic.log.1");
        assertTrue("бэкап не создан", backup.exists());
        assertTrue(backup.length() >= MAX_BYTES);
        assertEquals("after-rotation\n", stripTimestamps(log.tail(10)));
        assertTrue(log.currentFile().length() < MAX_BYTES);
    }

    @Test
    public void clearDeletesBackupAfterRotation() {
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < MAX_BYTES + 10; i++) {
            big.append('b');
        }
        log.append(big.toString());
        log.append("next");
        File backup = new File(context.getFilesDir(), "diagnostic.log.1");
        assertTrue(backup.exists());

        log.clear();

        assertFalse(log.currentFile().exists());
        assertFalse(backup.exists());
    }

    @Test
    public void currentFileIsInAppFilesDir() {
        assertEquals(new File(context.getFilesDir(), "diagnostic.log"), log.currentFile());
        log.append("x");
        byte[] bytes = readAll(log.currentFile());
        assertEquals("x\n", stripTimestamps(new String(bytes, StandardCharsets.UTF_8)));
    }

    @Test
    public void appendedLinesHaveTimestampPrefix() {
        log.append("timed");
        assertTrue(log.tail(1).matches("(?s)^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} timed\\n$"));
    }

    private static String stripTimestamps(String text) {
        return text.replaceAll("(?m)^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} ", "");
    }

    private static byte[] readAll(File file) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }
}
