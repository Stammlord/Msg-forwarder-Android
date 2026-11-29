package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Проверка JSON-экранирования и генерации IV в BarkSender. */
public final class BarkSenderTextTest {
    private static String quote(String value) {
        return TestSupport.invokeString(BarkSender.class, "quote", String.class, value);
    }

    private static String randomIv() {
        return (String) TestSupport.invoke(BarkSender.class, "randomIv", new Class<?>[0]);
    }

    @Test
    public void quoteWrapsPlainTextInQuotes() {
        assertEquals("\"\"", quote(""));
        assertEquals("\"hello\"", quote("hello"));
    }

    @Test
    public void quoteConvertsNullToEmptyString() {
        assertEquals("\"\"", quote(null));
    }

    @Test
    public void quoteEscapesJsonSpecialCharacters() {
        assertEquals("\"a\\\"b\"", quote("a\"b"));
        assertEquals("\"a\\\\b\"", quote("a\\b"));
        assertEquals("\"a\\nb\"", quote("a\nb"));
        assertEquals("\"a\\rb\"", quote("a\rb"));
        assertEquals("\"a\\tb\"", quote("a\tb"));
    }

    @Test
    public void quoteEscapesOtherControlCharactersAsUnicode() {
        assertEquals("\"\\u0000\"", quote("\u0000"));
        assertEquals("\"\\u0001\\u001f\"", quote("\u0001\u001f"));
    }

    @Test
    public void quoteKeepsNonAsciiTextAsIs() {
        assertEquals("\"Привет, мир! 😀\"", quote("Привет, мир! 😀"));
    }

    @Test
    public void randomIvHasExpectedLengthAndAlphabet() {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
        for (int n = 0; n < 50; n++) {
            String iv = randomIv();
            assertEquals(16, iv.length());
            for (int i = 0; i < iv.length(); i++) {
                assertTrue("недопустимый символ IV: " + iv.charAt(i),
                        alphabet.indexOf(iv.charAt(i)) >= 0);
            }
        }
    }

    @Test
    public void randomIvIsNotConstant() {
        String first = randomIv();
        boolean different = false;
        for (int i = 0; i < 20 && !different; i++) {
            different = !first.equals(randomIv());
        }
        assertTrue("IV повторяется подряд", different);
        assertFalse(first.isEmpty());
    }
}
