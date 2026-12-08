package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** Настройки и секреты: значения по умолчанию, повреждённые записи, отсутствие утечек. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public final class SecretStoreTest {
    private Application context;
    private SharedPreferences prefs;
    private SecretStore store;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        prefs = context.getSharedPreferences("relay", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        new LogStore(context).clear();
        store = new SecretStore(context);
    }

    @After
    public void tearDown() {
        prefs.edit().clear().commit();
        new LogStore(context).clear();
    }

    @Test
    public void missingSecretReturnsFallback() {
        assertEquals("fallback", store.getSecret("missing", "fallback"));
        assertNull(store.getSecret("missing", null));
        assertFalse(store.hasSecret("missing"));
        assertEquals("", store.getLastError());
    }

    @Test
    public void plainSettingsUseDefaultsAndPersist() {
        assertEquals("def", store.get("key", "def"));
        assertFalse(store.getBoolean("flag", false));

        store.put("key", "value");
        store.putBoolean("flag", true);

        assertEquals("value", store.get("key", "def"));
        assertTrue(store.getBoolean("flag", false));
        assertEquals("value", prefs.getString("key", null));
        assertTrue(prefs.getBoolean("flag", false));
    }

    @Test
    public void hasSecretRequiresNonEmptyEncodedValue() {
        prefs.edit().putString("enc_key", "").commit();
        assertFalse(store.hasSecret("key"));

        prefs.edit().putString("enc_key", "abc").commit();
        assertTrue(store.hasSecret("key"));
    }

    @Test
    public void shortEncodedBlobIsRejectedWithDiagnostic() {
        prefs.edit().putString("enc_key", Base64.encodeToString(new byte[4], Base64.NO_WRAP)).commit();

        assertEquals("fallback", store.getSecret("key", "fallback"));
        assertTrue(store.getLastError().contains("поврежденная"));
        assertTrue(new LogStore(context).tail(10).contains("secretError read key"));
    }

    @Test
    public void undecryptableBlobIsRejectedWithoutLeakingData() {
        byte[] packed = new byte[12 + 32];
        for (int i = 0; i < packed.length; i++) {
            packed[i] = (byte) i;
        }
        prefs.edit().putString("enc_key", Base64.encodeToString(packed, Base64.NO_WRAP)).commit();

        assertEquals("fallback", store.getSecret("key", "fallback"));
        assertFalse(store.getLastError().isEmpty());
        assertTrue(new LogStore(context).tail(10).contains("secretError read key"));
    }

    @Test
    public void verifySecretDetectsMissingAndMatchingValues() {
        assertTrue(store.verifySecret("missing", null));

        assertFalse(store.verifySecret("missing", "expected"));
        assertTrue(store.getLastError().contains("секрет не прочитан"));
    }

    @Test
    public void packsIvLengthWithCiphertext() {
        byte[] packed = SecretStore.pack(new byte[16], new byte[]{1, 2, 3});
        assertEquals(2 + 16 + 3, packed.length);
        assertEquals(2, packed[0]);
        assertEquals(16, packed[1]);
    }

    @Test
    public void readResetsPreviousError() {
        prefs.edit().putString("enc_key", Base64.encodeToString(new byte[4], Base64.NO_WRAP)).commit();
        store.getSecret("key", "fallback");
        assertFalse(store.getLastError().isEmpty());

        store.getSecret("other", "fallback");

        assertEquals("", store.getLastError());
    }
}
