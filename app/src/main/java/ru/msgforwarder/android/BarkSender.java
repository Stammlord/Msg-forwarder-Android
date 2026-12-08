package ru.msgforwarder.android;

import android.net.Uri;
import android.util.Base64;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Отправка событий в Bark по HTTPS, с опциональным сквозным AES-шифрованием. */
final class BarkSender {
    private static final String DEFAULT_SERVER = "https://api.day.app";
    private static final String KEY_SERVER = "bark_server";
    private static final String KEY_DEVICE = "bark_device_key";
    private static final String KEY_ENCRYPT = "bark_encrypt";
    private static final String KEY_SECRET = "bark_key";
    private static final String KEY_TITLE = "bark_title";
    private static final String KEY_GROUP = "bark_group";
    private static final String KEY_SOUND = "bark_sound";
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretStore store;

    BarkSender(SecretStore store) {
        this.store = store;
    }

    boolean isEncrypting() {
        return store.getBoolean(KEY_ENCRYPT, false);
    }

    int send(EventStore.Event event) throws Exception {
        String server = store.get(KEY_SERVER, DEFAULT_SERVER).trim();
        Uri uri = Uri.parse(server);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getPort() != -1) {
            throw new IllegalStateException("Недопустимый адрес Bark-сервера");
        }
        String deviceKey = store.getSecret(KEY_DEVICE, "");
        if (deviceKey.isEmpty()) {
            throw new IllegalStateException("Не задан device key Bark");
        }

        String sender = event.sender.isEmpty() ? event.chat : event.sender;
        String baseTitle = store.get(KEY_TITLE, "VK");
        if (baseTitle.isEmpty()) {
            baseTitle = "VK";
        }
        String title = sender.isEmpty() ? baseTitle : baseTitle + " · " + sender;
        String subtitle = event.chat.isEmpty() || event.chat.equals(sender) ? "" : event.chat;
        String body = event.text;

        StringBuilder json = new StringBuilder("{");
        json.append("\"device_key\":").append(quote(deviceKey)).append(",");
        json.append("\"title\":").append(quote(title)).append(",");

        if (store.getBoolean(KEY_ENCRYPT, false)) {
            String secret = store.getSecret(KEY_SECRET, "");
            byte[] keyBytes = secret.getBytes(StandardCharsets.UTF_8);
            if (keyBytes.length != 16) {
                throw new IllegalStateException("Ключ шифрования Bark должен быть ровно 16 байт UTF-8 (ASCII)");
            }
            String inner = "{" + "\"title\":" + quote(title)
                    + ",\"subtitle\":" + quote(subtitle)
                    + ",\"body\":" + quote(body)
                    + ",\"sound\":" + quote(store.get(KEY_SOUND, ""))
                    + ",\"group\":" + quote(store.get(KEY_GROUP, "")) + "}";
            String iv = randomIv();
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE,
                    new SecretKeySpec(keyBytes, "AES"),
                    new IvParameterSpec(iv.getBytes(StandardCharsets.UTF_8)));
            byte[] encrypted = cipher.doFinal(inner.getBytes(StandardCharsets.UTF_8));
            json.append("\"body\":").append(quote("Зашифрованное сообщение")).append(",");
            json.append("\"ciphertext\":").append(quote(Base64.encodeToString(encrypted, Base64.NO_WRAP))).append(",");
            json.append("\"iv\":").append(quote(iv)).append(",");
        } else {
            json.append("\"subtitle\":").append(quote(subtitle)).append(",");
            json.append("\"body\":").append(quote(body)).append(",");
        }
        json.append("\"sound\":").append(quote(store.get(KEY_SOUND, ""))).append(",");
        json.append("\"group\":").append(quote(store.get(KEY_GROUP, "")));
        json.append("}");

        String endpoint = server.endsWith("/") ? server + "push" : server + "/push";
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(endpoint).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setDoOutput(true);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(json.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IllegalStateException(describeError(code, readErrorBody(connection)));
            }
            return code;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** Код и текст ошибки Bark: сервер отвечает JSON с полем message. */
    static String describeError(int code, String body) {
        String message = "";
        if (body != null && !body.isEmpty()) {
            try {
                message = new org.json.JSONObject(body).optString("message", "");
            } catch (Exception ignored) {
                message = body;
            }
        }
        message = message.replace('\r', ' ').replace('\n', ' ').trim();
        if (message.length() > 120) {
            message = message.substring(0, 120);
        }
        return "Bark HTTP " + code + (message.isEmpty() ? "" : ": " + message);
    }

    private static String readErrorBody(HttpURLConnection connection) {
        InputStream error = null;
        try {
            error = connection.getErrorStream();
            if (error == null) {
                return "";
            }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int total = 0;
            int read;
            while (total < 2048 && (read = error.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                total += read;
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return "";
        } finally {
            if (error != null) {
                try {
                    error.close();
                } catch (Exception ignored) {
                    // best-effort
                }
            }
        }
    }

    private static String randomIv() {
        StringBuilder out = new StringBuilder(16);
        for (int i = 0; i < 16; i++) {
            out.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return out.toString();
    }

    private static String quote(String value) {
        if (value == null) {
            value = "";
        }
        StringBuilder out = new StringBuilder(value.length() + 2);
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
            }
        }
        out.append('"');
        return out.toString();
    }
}
