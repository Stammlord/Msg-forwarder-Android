package ru.msgforwarder.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.security.KeyStore;
import java.security.SecureRandom;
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

    private final SharedPreferences prefs;
    private final Context context;

    SecretStore(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    String getSecret(String key, String fallback) {
        String encoded = prefs.getString("enc_" + key, null);
        if (encoded == null) {
            return fallback;
        }
        try {
            byte[] packed = Base64.decode(encoded, Base64.DEFAULT);
            byte[] iv = new byte[12];
            byte[] encrypted = new byte[packed.length - 12];
            System.arraycopy(packed, 0, iv, 0, 12);
            System.arraycopy(packed, 12, encrypted, 0, encrypted.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    boolean putSecret(String key, String value) {
        if (value == null) {
            value = "";
        }
        try {
            byte[] iv = new byte[12];
            new SecureRandom().nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] packed = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, packed, 0, iv.length);
            System.arraycopy(encrypted, 0, packed, iv.length, encrypted.length);
            // commit() — чтобы результат можно было проверить сразу после нажатия «Сохранить».
            return prefs.edit().putString("enc_" + key, Base64.encodeToString(packed, Base64.DEFAULT)).commit();
        } catch (Exception ignored) {
            // Секрет останется незаписанным — лучше так, чем в открытом виде.
            return false;
        }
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

    private SecretKey key() throws Exception {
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
