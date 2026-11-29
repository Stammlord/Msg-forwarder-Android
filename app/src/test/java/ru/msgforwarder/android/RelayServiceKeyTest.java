package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Проверка сокращения ключа события в диагностическом логе. */
public final class RelayServiceKeyTest {
    private static String shortKey(String key) {
        return TestSupport.invokeString(RelayService.class, "shortKey", String.class, key);
    }

    @Test
    public void hidesNullAndShortKeys() {
        assertEquals("?", shortKey(null));
        assertEquals("?", shortKey(""));
        assertEquals("?", shortKey("1234567"));
    }

    @Test
    public void keepsExactlyEightCharacters() {
        assertEquals("12345678", shortKey("12345678"));
    }

    @Test
    public void truncatesLongerKeysToEightCharacters() {
        assertEquals("12345678", shortKey("123456789"));
        assertEquals("abcdefgh", shortKey("abcdefgh-very-long-key"));
    }
}
