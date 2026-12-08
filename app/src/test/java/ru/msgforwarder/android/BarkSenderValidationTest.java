package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** Валидация Bark-сервера и ключа до выхода в сеть. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public final class BarkSenderValidationTest {
    private Application context;
    private SharedPreferences prefs;
    private SecretStore store;
    private BarkSender sender;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        prefs = context.getSharedPreferences("relay", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        new LogStore(context).clear();
        store = new SecretStore(context);
        sender = new BarkSender(store);
    }

    @After
    public void tearDown() {
        prefs.edit().clear().commit();
        new LogStore(context).clear();
    }

    private static EventStore.Event event() {
        return new EventStore.Event("key", 1L, System.currentTimeMillis(), "VK", "Чат", "Иван", "Привет", 0L, 0);
    }

    @Test
    public void rejectsNonHttpsServers() {
        String[] servers = {
                "http://api.day.app",
                "ftp://api.day.app",
                "api.day.app",
                "",
                "   "
        };
        for (String server : servers) {
            store.put("bark_server", server);
            IllegalStateException error = assertThrows(IllegalStateException.class,
                    () -> sender.send(event()));
            assertEquals("Недопустимый адрес Bark-сервера: " + server,
                    "Недопустимый адрес Bark-сервера", error.getMessage());
        }
    }

    @Test
    public void emptyHostPassesServerValidation() {
        // Известный пробел аудита: Uri.parse("https://").getHost() возвращает пустую
        // строку, а не null, поэтому проверка host == null пропускает такой адрес.
        store.put("bark_server", "https://");
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> sender.send(event()));
        assertEquals("Не задан device key Bark", error.getMessage());
    }

    @Test
    public void emptyHostWithPathPassesServerValidation() {
        store.put("bark_server", "https:///path");
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> sender.send(event()));
        assertEquals("Не задан device key Bark", error.getMessage());
    }

    @Test
    public void rejectsServerWithPort() {
        store.put("bark_server", "https://api.day.app:8443");
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> sender.send(event()));
        assertEquals("Недопустимый адрес Bark-сервера", error.getMessage());
    }

    @Test
    public void rejectsServerWithUserInfo() {
        store.put("bark_server", "https://user:pass@api.day.app");
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> sender.send(event()));
        assertEquals("Недопустимый адрес Bark-сервера", error.getMessage());
    }

    @Test
    public void rejectsEmptyDeviceKey() {
        store.put("bark_server", "https://api.day.app");
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> sender.send(event()));
        assertEquals("Не задан device key Bark", error.getMessage());
    }

    @Test
    public void trimsServerBeforeValidation() {
        store.put("bark_server", "  https://api.day.app  ");
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> sender.send(event()));
        // Адрес прошёл проверку, значит упали на следующем шаге — пустом device key.
        assertEquals("Не задан device key Bark", error.getMessage());
    }

    @Test
    public void rejectsEncryptionKeyShorterThan16Bytes() {
        SecretStore mockStore = mockStore("https://api.day.app", "device", true, "short");
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new BarkSender(mockStore).send(event()));
        assertTrue(error.getMessage().contains("16 байт"));
    }

    @Test
    public void rejectsEncryptionKeyLongerThan16Bytes() {
        SecretStore mockStore = mockStore("https://api.day.app", "device", true, "0123456789abcdefg");
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new BarkSender(mockStore).send(event()));
        assertTrue(error.getMessage().contains("16 байт"));
    }

    @Test
    public void rejectsMultibyteKeyOf16Chars() {
        SecretStore mockStore = mockStore("https://api.day.app", "device", true, "йййййййййййййййй");
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new BarkSender(mockStore).send(event()));
        assertTrue(error.getMessage().contains("16 байт"));
    }

    @Test
    public void describeErrorIncludesBarkMessage() {
        assertEquals("Bark HTTP 400: failed to get device token",
                BarkSender.describeError(400, "{\"code\":400,\"message\":\"failed to get device token\"}"));
        assertEquals("Bark HTTP 403: blocked", BarkSender.describeError(403, "blocked"));
        assertEquals("Bark HTTP 500", BarkSender.describeError(500, ""));
        assertEquals("Bark HTTP 500", BarkSender.describeError(500, null));
    }

    private static SecretStore mockStore(String server, String deviceKey,
                                         boolean encrypt, String encryptionKey) {
        SecretStore mockStore = mock(SecretStore.class);
        when(mockStore.get("bark_server", "https://api.day.app")).thenReturn(server);
        when(mockStore.get("bark_title", "VK")).thenReturn("VK");
        when(mockStore.getSecret("bark_device_key", "")).thenReturn(deviceKey);
        when(mockStore.getBoolean("bark_encrypt", false)).thenReturn(encrypt);
        when(mockStore.getSecret("bark_key", "")).thenReturn(encryptionKey);
        return mockStore;
    }
}
