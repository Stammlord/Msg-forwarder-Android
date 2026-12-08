package ru.msgforwarder.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.security.KeyStore;
import java.nio.charset.StandardCharsets;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.SecretKey;

/** Хранит секреты в SharedPreferences, шифруя значения ключом Android Keystore. */
final class SecretStore {
    private static final String PREFS = "relay";
    private static final String ALIAS = "relay_secrets";
    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    /** Новый формат записи: [0x02][длина IV][IV][шифртекст]. Старый формат: [IV 12][шифртекст]. */
    private static final byte FORMAT_V2 = 2;
    private static final int LEGACY_IV_LENGTH = 12;

    private final SharedPreferences prefs;
    private final Context context;
    private final LogStore log;
    private String lastError = "";

    SecretStore(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.log = new LogStore(this.context);
    }

    private void logError(String operation) {
        lastError = operation + ": " + lastError;
        log.append("secretError " + lastError);
    }

    String getSecret(String key, String fallback) {
        lastError = "";
        String encoded = prefs.getString("enc_" + key, null);
        if (encoded == null) {
            return fallback;
        }
        try {
            byte[] packed = Base64.decode(encoded, Base64.DEFAULT);
            Exception failure = null;
            // Новый формат: длина IV хранится в записи.
            if (packed.length >= 2 && packed[0] == FORMAT_V2) {
                int ivLength = packed[1] & 0xff;
                if (ivLength > 0 && packed.length > 2 + ivLength) {
                    try {
                        return decrypt(packed, 2, ivLength);
                    } catch (Exception e) {
                        failure = e;
                    }
                }
            }
            // Старый формат: IV всегда 12 байт.
            if (packed.length >= LEGACY_IV_LENGTH) {
                try {
                    return decrypt(packed, 0, LEGACY_IV_LENGTH);
                } catch (Exception e) {
                    if (failure == null) {
                        failure = e;
                    }
                }
            } else if (failure == null) {
                lastError = "поврежденная зашифрованная запись";
                logError("read " + key);
                return fallback;
            }
            throw failure != null ? failure : new IllegalStateException("поврежденная зашифрованная запись");
        } catch (Exception e) {
            lastError = LogStore.describe(e);
            logError("read " + key);
            return fallback;
        }
    }

    private String decrypt(byte[] packed, int offset, int ivLength) throws Exception {
        byte[] iv = new byte[ivLength];
        byte[] encrypted = new byte[packed.length - offset - ivLength];
        System.arraycopy(packed, offset, iv, 0, ivLength);
        System.arraycopy(packed, offset + ivLength, encrypted, 0, encrypted.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
    }

    boolean verifySecret(String key, String expected) {
        lastError = "";
        String actual = getSecret(key, null);
        if (expected == null ? actual == null : expected.equals(actual)) {
            return true;
        }
        if (actual == null) {
            lastError = "секрет не прочитан";
        } else {
            lastError = "значение не совпало";
        }
        logError("verify " + key);
        return false;
    }

    boolean putSecret(String key, String value) {
        lastError = "";
        if (value == null) {
            value = "";
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            // Android Keystore сам генерирует IV для GCM — передавать его нельзя.
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = cipher.getIV();
            if (iv == null || iv.length == 0 || iv.length > 255) {
                lastError = "Keystore не вернул IV";
                logError("write " + key);
                return false;
            }
            byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] packed = pack(iv, encrypted);
            // commit() — чтобы результат можно было проверить сразу после нажатия «Сохранить».
            boolean ok = prefs.edit().putString("enc_" + key, Base64.encodeToString(packed, Base64.DEFAULT)).commit();
            if (!ok) {
                lastError = "commit failed";
                logError("write " + key);
            }
            return ok;
        } catch (Exception e) {
            // Секрет останется незаписанным — лучше так, чем в открытом виде.
            lastError = LogStore.describe(e);
            logError("write " + key);
            return false;
        }
    }

    /** Упаковка IV и шифртекста в версионированную запись. */
    static byte[] pack(byte[] iv, byte[] encrypted) {
        byte[] packed = new byte[2 + iv.length + encrypted.length];
        packed[0] = FORMAT_V2;
        packed[1] = (byte) iv.length;
        System.arraycopy(iv, 0, packed, 2, iv.length);
        System.arraycopy(encrypted, 0, packed, 2 + iv.length, encrypted.length);
        return packed;
    }

    String getLastError() {
        return lastError;
    }

    boolean hasSecret(String key) {
        String encoded = prefs.getString("enc_" + key, null);
        return encoded != null && !encoded.isEmpty();
    }

    String get(String key, String fallback) {
        return prefs.getString(key, fallback);
    }

    void put(String key, String value) {
        prefs.edit().putString(key, value).apply();
    }

    boolean getBoolean(String key, boolean fallback) {
        return prefs.getBoolean(key, fallback);
    }

    void putBoolean(String key, boolean value) {
        prefs.edit().putBoolean(key, value).apply();
    }

    private synchronized SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance(ANDROID_KEYSTORE);
        store.load(null);
        if (store.containsAlias(ALIAS)) {
            return (SecretKey) store.getKey(ALIAS, null);
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return generator.generateKey();
    }
}
