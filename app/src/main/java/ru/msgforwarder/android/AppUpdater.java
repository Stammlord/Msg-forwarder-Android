package ru.msgforwarder.android;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Проверка последнего релиза GitHub и скачивание APK для обновления приложения. */
final class AppUpdater {
    static final String RELEASES_URL =
            "https://api.github.com/repos/Stammlord/Msg-forwarder-Android/releases/latest";

    // Хосты GitHub, которые разрешены при проверке релиза и скачивании актива.
    // Редирект на любой другой хост (в том числе на http) отклоняется.
    private static final String[] ALLOWED_HOSTS = {
            "api.github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com"
    };
    private static final int MAX_REDIRECTS = 3;
    private static final long MAX_APK_BYTES = 20L * 1024L * 1024L;
    private static final int TIMEOUT_MS = 20000;
    private static final String USER_AGENT = "Msg-forwarder-Android";
    private static final Pattern SHA256_PATTERN =
            Pattern.compile("SHA-?256[:\\s]+([0-9a-fA-F]{64})", Pattern.CASE_INSENSITIVE);

    private AppUpdater() {
    }

    /** Сведения о доступном релизе: код версии из tag_name, URL APK и контрольная сумма. */
    static final class Release {
        final int versionCode;
        final String tag;
        final String name;
        final String pageUrl;
        final String sha256;

        Release(int versionCode, String tag, String name, String pageUrl, String sha256) {
            this.versionCode = versionCode;
            this.tag = tag;
            this.name = name;
            this.pageUrl = pageUrl;
            this.sha256 = sha256;
        }
    }

    /** Источник сведений о релизе; в unit-тестах подменяется без обращения к сети. */
    interface ReleaseSource {
        Release check() throws Exception;
    }

    private static final ReleaseSource GITHUB_SOURCE = AppUpdater::checkGitHub;
    private static volatile ReleaseSource source = GITHUB_SOURCE;

    static void setReleaseSource(ReleaseSource value) {
        source = value == null ? GITHUB_SOURCE : value;
    }

    static Release check() throws Exception {
        return source.check();
    }

    private static Release checkGitHub() throws Exception {
        String json = new String(readUrl(RELEASES_URL, "application/vnd.github+json"),
                StandardCharsets.UTF_8);
        JSONObject release = new JSONObject(json);
        String tag = release.optString("tag_name", "");
        int version = parseVersion(tag);
        String name = release.optString("name", tag);
        String pageUrl = release.optString("html_url", "");
        String sha256 = parseSha256(release.optString("body", ""));
        if (version <= 0) {
            throw new IllegalStateException("В релизе нет номера версии в tag_name");
        }
        if (!pageUrl.startsWith("https://github.com/")) {
            throw new IllegalStateException("В релизе нет ссылки на страницу GitHub");
        }
        if (sha256 == null) {
            throw new IllegalStateException("В описании релиза нет SHA-256 APK");
        }
        return new Release(version, tag, name, pageUrl, sha256);
    }

    static int currentVersion(Context context) throws Exception {
        return context.getPackageManager()
                .getPackageInfo(context.getPackageName(), 0).versionCode;
    }

    /** Номер версии из тега вида «2», «v2» или «2-notes». */
    static int parseVersion(String tag) {
        if (tag == null) {
            return 0;
        }
        String value = tag.trim();
        if (!value.isEmpty() && (value.charAt(0) == 'v' || value.charAt(0) == 'V')) {
            value = value.substring(1);
        }
        int end = 0;
        while (end < value.length() && Character.isDigit(value.charAt(end))) {
            end++;
        }
        if (end == 0) {
            return 0;
        }
        try {
            return Integer.parseInt(value.substring(0, end));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Ищет контрольную сумму APK в описании релиза (строка «SHA256: <64 hex>»). */
    static String parseSha256(String body) {
        if (body == null) {
            return null;
        }
        Matcher matcher = SHA256_PATTERN.matcher(body);
        return matcher.find() ? matcher.group(1).toLowerCase(Locale.US) : null;
    }

    static String sha256(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder out = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            out.append(String.format(Locale.US, "%02x", b & 0xff));
        }
        return out.toString();
    }

    private static byte[] readUrl(String address, String accept) throws Exception {
        String current = address;
        for (int redirect = 0; redirect <= MAX_REDIRECTS; redirect++) {
            URL url = new URL(current);
            assertAllowedUrl(url);
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            try {
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(TIMEOUT_MS);
                connection.setReadTimeout(TIMEOUT_MS);
                connection.setRequestProperty("User-Agent", USER_AGENT);
                if (accept != null) {
                    connection.setRequestProperty("Accept", accept);
                }
                int code = connection.getResponseCode();
                if (code >= 300 && code < 400) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) {
                        throw new IllegalStateException("Редирект без адреса");
                    }
                    current = new URL(url, location).toString();
                    continue;
                }
                if (code < 200 || code >= 300) {
                    throw new IllegalStateException("GitHub HTTP " + code);
                }
                long length = connection.getContentLengthLong();
                if (length > MAX_APK_BYTES) {
                    throw new IllegalStateException("APK слишком большой");
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                long total = 0;
                try (InputStream in = connection.getInputStream()) {
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        total += read;
                        if (total > MAX_APK_BYTES) {
                            throw new IllegalStateException("APK слишком большой");
                        }
                        out.write(buffer, 0, read);
                    }
                }
                return out.toByteArray();
            } finally {
                connection.disconnect();
            }
        }
        throw new IllegalStateException("Слишком много редиректов при загрузке обновления");
    }

    /** Разрешены только HTTPS и точные хосты GitHub без порта и пользовательских данных. */
    static void assertAllowedUrl(URL url) {
        if (url == null || !"https".equalsIgnoreCase(url.getProtocol()) || url.getPort() != -1
                || url.getUserInfo() != null || !isAllowedHost(url.getHost())) {
            throw new IllegalStateException("Запрещённый адрес загрузки обновления");
        }
    }

    private static boolean isAllowedHost(String host) {
        if (host == null) {
            return false;
        }
        String normalized = host.toLowerCase(Locale.US);
        for (String allowed : ALLOWED_HOSTS) {
            if (allowed.equals(normalized)) {
                return true;
            }
        }
        return false;
    }
}
