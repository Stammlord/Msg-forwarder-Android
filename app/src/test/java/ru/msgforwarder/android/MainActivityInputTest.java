package ru.msgforwarder.android;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Проверка валидации пробелов и невидимых символов в полях настроек. */
public final class MainActivityInputTest {
    private static boolean noHiddenWhitespace(String value) {
        return (Boolean) TestSupport.invoke(MainActivity.class, "noHiddenWhitespace",
                new Class<?>[]{String.class}, value);
    }

    @Test
    public void acceptsNormalValues() {
        assertTrue(noHiddenWhitespace("https://api.day.app"));
        assertTrue(noHiddenWhitespace("deviceKey123"));
        assertTrue(noHiddenWhitespace(""));
        assertTrue(noHiddenWhitespace("КлючБезПробелов"));
    }

    @Test
    public void rejectsAsciiWhitespace() {
        assertFalse(noHiddenWhitespace(" "));
        assertFalse(noHiddenWhitespace("a b"));
        assertFalse(noHiddenWhitespace("\t"));
        assertFalse(noHiddenWhitespace("\n"));
        assertFalse(noHiddenWhitespace("\r"));
    }

    @Test
    public void rejectsUnicodeSpaces() {
        assertFalse(noHiddenWhitespace("a\u00A0b"));
        assertFalse(noHiddenWhitespace("a\u2007b"));
        assertFalse(noHiddenWhitespace("a\u202Fb"));
        assertFalse(noHiddenWhitespace("\u00A0"));
    }
}
