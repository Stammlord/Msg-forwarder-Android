package ru.msgforwarder.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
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
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com"
    };
    private static final int MAX_REDIRECTS = 3;
    private static final long MAX_APK_BYTES = 20L * 1024L * 1024L;
    private static final int TIMEOUT_MS = 20000;
    private static final String APK_NAME = "update.apk";
    private static final String USER_AGENT = "Msg-forwarder-Android";
    private static final String CACHE_PREFS = "release_cache";
    private static final String CACHE_CHECKED_AT = "checked_at";
    private static final String CACHE_ATTEMPT_AT = "attempt_at";
    private static final String CACHE_VERSION = "version";
    private static final String CACHE_TAG = "tag";
    private static final String CACHE_NAME = "name";
    private static final String CACHE_PAGE = "page";
    private static final String CACHE_APK = "apk";
    private static final String CACHE_SHA = "sha256";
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
        final String apkUrl;
        final String sha256;

        Release(int versionCode, String tag, String name, String pageUrl, String apkUrl,
                String sha256) {
            this.versionCode = versionCode;
            this.tag = tag;
            this.name = name;
            this.pageUrl = pageUrl;
            this.apkUrl = apkUrl;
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

    /** Последняя успешная проверка релиза; переживает перезапуск и сетевые сбои. */
    static void saveLastKnown(Context context, Release release) {
        if (release == null) {
            return;
        }
        long now = System.currentTimeMillis();
        context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE).edit()
                .putLong(CACHE_CHECKED_AT, now)
                .putLong(CACHE_ATTEMPT_AT, now)
                .putInt(CACHE_VERSION, release.versionCode)
                .putString(CACHE_TAG, release.tag)
                .putString(CACHE_NAME, release.name)
                .putString(CACHE_PAGE, release.pageUrl)
                .putString(CACHE_APK, release.apkUrl)
                .putString(CACHE_SHA, release.sha256)
                .apply();
    }

    static Release lastKnown(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE);
        int version = prefs.getInt(CACHE_VERSION, 0);
        String tag = prefs.getString(CACHE_TAG, null);
        String page = prefs.getString(CACHE_PAGE, null);
        String apk = prefs.getString(CACHE_APK, null);
        String sha = prefs.getString(CACHE_SHA, null);
        if (version <= 0 || tag == null || page == null || apk == null || sha == null) {
            return null;
        }
        return new Release(version, tag, prefs.getString(CACHE_NAME, tag), page, apk, sha);
    }

    static long lastCheckedAt(Context context) {
        return context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
                .getLong(CACHE_CHECKED_AT, 0);
    }

    static long lastAttemptAt(Context context) {
        return context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
                .getLong(CACHE_ATTEMPT_AT, 0);
    }

    /** Отметка попытки: ограничивает частоту автоматических запросов к GitHub. */
    static void markAttempt(Context context) {
        context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE).edit()
                .putLong(CACHE_ATTEMPT_AT, System.currentTimeMillis()).apply();
    }

    private static Release checkGitHub() throws Exception {
        String json = new String(readUrl(RELEASES_URL, "application/vnd.github+json"),
                StandardCharsets.UTF_8);
        JSONObject release = new JSONObject(json);
        String tag = release.optString("tag_name", "");
        int version = parseVersion(tag);
        String name = release.optString("name", tag);
        String pageUrl = release.optString("html_url", "");
        String apkUrl = findApkUrl(release.optJSONArray("assets"));
        String sha256 = parseSha256(release.optString("body", ""));
        if (version <= 0) {
            throw new IllegalStateException("В релизе нет номера версии в tag_name");
        }
        if (!pageUrl.startsWith("https://github.com/")) {
            throw new IllegalStateException("В релизе нет ссылки на страницу GitHub");
        }
        if (apkUrl == null) {
            throw new IllegalStateException("В релизе нет APK-ассета");
        }
        if (sha256 == null) {
            throw new IllegalStateException("В описании релиза нет SHA-256 APK");
        }
        return new Release(version, tag, name, pageUrl, apkUrl, sha256);
    }

    static int currentVersion(Context context) throws Exception {
        return context.getPackageManager()
                .getPackageInfo(context.getPackageName(), 0).versionCode;
    }

    static File apkFile(Context context) {
        return new File(context.getFilesDir(), APK_NAME);
    }

    /** Скачивает APK, проверяет его контрольную сумму и записывает во внутреннюю память. */
    static File download(Context context, Release release) throws Exception {
        return saveApk(context, readUrl(release.apkUrl, "application/octet-stream"),
                release.sha256);
    }

    /** Проверяет APK по сигнатуре ZIP и SHA-256, затем сохраняет его во внутренней памяти. */
    static File saveApk(Context context, byte[] apk, String expectedSha256) throws Exception {
        if (apk.length < 4 || apk[0] != 'P' || apk[1] != 'K') {
            throw new IllegalStateException("Скачанный файл не похож на APK");
        }
        String actual = sha256(apk);
        if (expectedSha256 == null || !actual.equalsIgnoreCase(expectedSha256)) {
            throw new IllegalStateException("SHA-256 скачанного APK не совпал с релизом");
        }
        File target = apkFile(context);
        File temporary = new File(context.getFilesDir(), APK_NAME + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temporary, false)) {
            out.write(apk);
            out.flush();
        }
        if (!temporary.renameTo(target) && (!target.exists() || target.length() != apk.length)) {
            throw new IllegalStateException("Не удалось сохранить APK обновления");
        }
        return target;
    }

    /**
     * Проверяет, можно ли установить скачанный APK поверх текущего приложения.
     * Возвращает текст проблемы или {@code null}, если установка совместима либо проверить не удалось.
     */
    static String installProblem(Context context, File apk) {
        try {
            PackageManager manager = context.getPackageManager();
            PackageInfo archive = manager.getPackageArchiveInfo(apk.getAbsolutePath(),
                    PackageManager.GET_SIGNING_CERTIFICATES);
            if (archive == null || archive.signingInfo == null) {
                return null;
            }
            PackageInfo installed = manager.getPackageInfo(context.getPackageName(),
                    PackageManager.GET_SIGNING_CERTIFICATES);
            List<String> installedSigs = installed.signingInfo == null
                    ? Collections.emptyList()
                    : signatureDigests(installed.signingInfo.getApkContentsSigners());
            return compareInstall(installed.versionCode, installedSigs,
                    archive.versionCode, signatureDigests(archive.signingInfo.getApkContentsSigners()));
        } catch (Exception e) {
            return null;
        }
    }

    /** Сравнивает установленную версию со скачанной: код версии и сертификаты подписи. */
    static String compareInstall(int installedCode, List<String> installedSigs,
            int apkCode, List<String> apkSigs) {
        if (apkCode < installedCode) {
            return "установлена версия с кодом " + installedCode + ", а в APK — " + apkCode
                    + "; удалите приложение и установите APK заново";
        }
        if (!installedSigs.isEmpty() && !apkSigs.isEmpty() && !apkSigs.equals(installedSigs)) {
            return "APK подписан другим ключом, чем установленное приложение;"
                    + " удалите приложение и установите APK заново";
        }
        return null;
    }

    /** SHA-256 каждого сертификата подписи, отсортированные для стабильного сравнения. */
    static List<String> signatureDigests(Signature[] signatures) throws Exception {
        List<String> digests = new ArrayList<>();
        if (signatures != null) {
            for (Signature signature : signatures) {
                digests.add(sha256(signature.toByteArray()));
            }
        }
        Collections.sort(digests);
        return digests;
    }

    /** Ищет первый APK-ассет и его URL для скачивания. */
    static String findApkUrl(JSONArray assets) {
        if (assets == null) {
            return null;
        }
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) {
                continue;
            }
            String name = asset.optString("name", "");
            if (!name.toLowerCase(Locale.US).endsWith(".apk")) {
                continue;
            }
            String url = asset.optString("browser_download_url", "");
            if (!url.isEmpty()) {
                // Только прямая ссылка на файл: asset.url отдаёт JSON-метаданные, а не APK.
                return url;
            }
        }
        return null;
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
                    long reset = 0;
                    try {
                        reset = Long.parseLong(connection.getHeaderField("X-RateLimit-Reset"));
                    } catch (Exception ignored) {
                        // Заголовка может не быть.
                    }
                    throw new IllegalStateException(describeHttpError(code, readErrorBody(connection), reset)
                            + resolvedHost(url));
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

    /** Понятная причина ошибки GitHub: сообщение из ответа и время сброса лимита. */
    static String describeHttpError(int code, String body, long resetEpochSeconds) {
        String message = "";
        if (body != null && !body.isEmpty()) {
            try {
                message = new JSONObject(body).optString("message", "");
            } catch (Exception ignored) {
                message = body;
            }
        }
        message = message.replace('\r', ' ').replace('\n', ' ').trim();
        if (message.length() > 160) {
            message = message.substring(0, 160);
        }
        StringBuilder out = new StringBuilder("GitHub HTTP ").append(code);
        if (!message.isEmpty()) {
            out.append(": ").append(message);
        }
        if (resetEpochSeconds > 0) {
            out.append(" (лимит сбросится ")
                    .append(new SimpleDateFormat("dd.MM HH:mm", Locale.US)
                            .format(new Date(resetEpochSeconds * 1000L)))
                    .append(")");
        }
        return out.toString();
    }

    /** IP, в который резолвится хост: помогает отличить блокировку DNS от ответа GitHub. */
    private static String resolvedHost(URL url) {
        try {
            return " (" + url.getHost() + " → " + java.net.InetAddress.getByName(url.getHost()).getHostAddress() + ")";
        } catch (Exception ignored) {
            return "";
        }
    }

    /** Тело ответа об ошибке, не больше 4 КБ; сетевые исключения здесь не пробрасываются. */
    private static String readErrorBody(HttpURLConnection connection) {
        InputStream error = null;
        try {
            error = connection.getErrorStream();
            if (error == null) {
                return "";
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[2048];
            int total = 0;
            int read;
            while (total < 4096 && (read = error.read(buffer)) != -1) {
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
