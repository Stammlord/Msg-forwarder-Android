package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Проверка очистки текста и SHA-256 ключа в VkRelayListener. */
public final class VkRelayListenerTextTest {
    private static String clean(String value) {
        return TestSupport.invokeString(VkRelayListener.class, "clean", String.class, value);
    }

    private static String hash(String value) {
        return TestSupport.invokeString(VkRelayListener.class, "hash", String.class, value);
    }

    @Test
    public void cleanConvertsNullToEmptyString() {
        assertEquals("", clean(null));
    }

    @Test
    public void cleanReplacesLineBreaksAndTabsWithSpaces() {
        assertEquals("a b", clean("a\nb"));
        assertEquals("a b", clean("a\rb"));
        assertEquals("a b", clean("a\tb"));
        assertEquals("a   b", clean("a\r\n\tb"));
    }

    @Test
    public void cleanDropsOtherControlCharacters() {
        assertEquals("ab", clean("a\u0000\u0001\u001fb"));
    }

    @Test
    public void cleanKeepsPrintableUnicode() {
        assertEquals("Привет, мир! 😀", clean("Привет, мир! 😀"));
    }

    @Test
    public void hashMatchesKnownSha256Vectors() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hash("abc"));
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", hash(""));
        assertEquals("d7a8fbb307d7809469ca9abcb0082e4f8d5651e46d3cdb762d02d0bf37c9e592",
                hash("The quick brown fox jumps over the lazy dog"));
    }

    @Test
    public void hashIsLowercaseHexOfFixedLength() {
        String digest = hash("VK|чат|123|Иван|привет");
        assertEquals(64, digest.length());
        assertTrue(digest.matches("[0-9a-f]{64}"));
    }

    @Test
    public void hashIsDeterministicAndSensitiveToInput() {
        assertEquals(hash("same"), hash("same"));
        assertNotEquals(hash("same"), hash("same "));
        assertNotEquals(hash("a|b"), hash("a|b|"));
    }
}
