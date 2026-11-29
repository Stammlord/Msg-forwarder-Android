package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Проверка безопасного форматирования исключений для диагностического лога. */
public final class LogStoreDescribeTest {
    @Test
    public void describeHandlesNull() {
        assertEquals("null", LogStore.describe(null));
    }

    @Test
    public void describeIncludesSimpleClassNameAndMessage() {
        assertEquals("IllegalStateException: boom",
                LogStore.describe(new IllegalStateException("boom")));
    }

    @Test
    public void describeHandlesNullMessage() {
        assertEquals("RuntimeException: ", LogStore.describe(new RuntimeException()));
    }

    @Test
    public void describeCollapsesLineBreaksAndTabs() {
        assertEquals("IllegalStateException: a   b",
                LogStore.describe(new IllegalStateException("a\r\n\tb")));
    }

    @Test
    public void describeTruncatesLongMessageTo300Chars() {
        StringBuilder message = new StringBuilder();
        for (int i = 0; i < 500; i++) {
            message.append('x');
        }
        String described = LogStore.describe(new IllegalStateException(message.toString()));
        assertEquals("IllegalStateException: ".length() + 300, described.length());
        assertTrue(described.endsWith("x"));
    }

    @Test
    public void describeKeepsUnicodeAndDoesNotLeakStackTrace() {
        String described = LogStore.describe(new IllegalStateException("Привет\nмир"));
        assertEquals("IllegalStateException: Привет мир", described);
        assertFalse(described.contains("\tat "));
    }
}
