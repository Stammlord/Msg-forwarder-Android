package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.pm.Signature;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Разбор ответа GitHub Releases и проверка контрольной суммы APK. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public final class AppUpdaterTest {
    private static final String HASH =
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test
    public void parsesVersionFromTag() {
        assertEquals(2, AppUpdater.parseVersion("2"));
        assertEquals(2, AppUpdater.parseVersion("v2"));
        assertEquals(3, AppUpdater.parseVersion("V3-notes"));
        assertEquals(12, AppUpdater.parseVersion("12.1"));
    }

    @Test
    public void rejectsTagWithoutVersion() {
        assertEquals(0, AppUpdater.parseVersion("latest"));
        assertEquals(0, AppUpdater.parseVersion(""));
        assertEquals(0, AppUpdater.parseVersion(null));
    }

    @Test
    public void findsApkAssetUrl() throws Exception {
        JSONArray assets = new JSONArray()
                .put(new JSONObject().put("name", "notes.txt")
                        .put("browser_download_url", "https://github.com/notes.txt"))
                .put(new JSONObject().put("name", "app-v2.apk")
                        .put("browser_download_url", "https://github.com/app-v2.apk"));

        assertEquals("https://github.com/app-v2.apk", AppUpdater.findApkUrl(assets));
    }

    @Test
    public void apkAssetWithoutDownloadUrlIsSkipped() throws Exception {
        JSONArray assets = new JSONArray()
                .put(new JSONObject().put("name", "app.apk")
                        .put("url", "https://api.github.com/repos/x/y/releases/assets/1"));

        assertNull(AppUpdater.findApkUrl(assets));
    }

    @Test
    public void noApkAssetReturnsNull() throws Exception {
        JSONArray assets = new JSONArray()
                .put(new JSONObject().put("name", "checksums.txt"));
        assertNull(AppUpdater.findApkUrl(assets));
        assertNull(AppUpdater.findApkUrl(null));
    }

    @Test
    public void parsesSha256FromReleaseBody() {
        assertEquals(HASH, AppUpdater.parseSha256("APK SHA256: " + HASH));
        assertEquals(HASH, AppUpdater.parseSha256("sha-256\n" + HASH.toUpperCase()));
        assertNull(AppUpdater.parseSha256("no hash here"));
        assertNull(AppUpdater.parseSha256(null));
    }

    @Test
    public void describesHttpErrorWithGitHubMessageAndReset() {
        String text = AppUpdater.describeHttpError(403,
                "{\"message\":\"API rate limit exceeded for 1.2.3.4.\",\"documentation_url\":\"x\"}",
                1796752007L);

        assertTrue(text.startsWith("GitHub HTTP 403"));
        assertTrue(text.contains("API rate limit exceeded"));
        assertTrue(text.contains("лимит сбросится"));
    }

    @Test
    public void describesHttpErrorWithoutBody() {
        assertEquals("GitHub HTTP 403", AppUpdater.describeHttpError(403, "", 0));
        assertEquals("GitHub HTTP 500: oops", AppUpdater.describeHttpError(500, "oops", 0));
    }

    @Test
    public void lastKnownReleaseRoundTripsThroughPreferences() {
        Application context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("release_cache", Context.MODE_PRIVATE).edit().clear().commit();
        assertNull(AppUpdater.lastKnown(context));
        assertEquals(0, AppUpdater.lastAttemptAt(context));
        assertEquals(0, AppUpdater.lastCheckedAt(context));

        AppUpdater.Release release = new AppUpdater.Release(12, "12", "0.2.10",
                "https://github.com/Stammlord/Msg-forwarder-Android/releases/tag/12",
                "https://github.com/Stammlord/Msg-forwarder-Android/releases/download/12/app-debug.apk",
                HASH);
        AppUpdater.saveLastKnown(context, release);

        AppUpdater.Release cached = AppUpdater.lastKnown(context);
        assertNotNull(cached);
        assertEquals(12, cached.versionCode);
        assertEquals("12", cached.tag);
        assertEquals("0.2.10", cached.name);
        assertEquals(release.pageUrl, cached.pageUrl);
        assertEquals(release.apkUrl, cached.apkUrl);
        assertEquals(HASH, cached.sha256);
        assertTrue(AppUpdater.lastCheckedAt(context) > 0);
        assertTrue(AppUpdater.lastAttemptAt(context) > 0);

        AppUpdater.markAttempt(context);
        assertTrue(AppUpdater.lastAttemptAt(context) >= AppUpdater.lastCheckedAt(context));
    }

    @Test
    public void computesSha256() throws Exception {
        assertEquals(HASH, AppUpdater.sha256("abc".getBytes("UTF-8")));
    }

    @Test
    public void savesApkWhenHashMatches() throws Exception {
        Application context = RuntimeEnvironment.getApplication();
        File apk = AppUpdater.apkFile(context);
        byte[] bytes = ("PK\u0003\u0004payload").getBytes(StandardCharsets.UTF_8);
        try {
            File saved = AppUpdater.saveApk(context, bytes, AppUpdater.sha256(bytes));

            assertEquals(apk, saved);
            assertTrue(apk.exists());
            assertEquals(new String(bytes, StandardCharsets.UTF_8),
                    new String(Files.readAllBytes(apk.toPath()), StandardCharsets.UTF_8));
        } finally {
            apk.delete();
            new File(context.getFilesDir(), "update.apk.tmp").delete();
        }
    }

    @Test
    public void rejectsApkWithWrongHash() throws Exception {
        Application context = RuntimeEnvironment.getApplication();
        File apk = AppUpdater.apkFile(context);
        byte[] bytes = ("PK\u0003\u0004payload").getBytes(StandardCharsets.UTF_8);
        apk.delete();
        try {
            assertThrows(IllegalStateException.class,
                    () -> AppUpdater.saveApk(context, bytes, HASH));
            assertFalse(apk.exists());
        } finally {
            apk.delete();
            new File(context.getFilesDir(), "update.apk.tmp").delete();
        }
    }

    @Test
    public void rejectsApkWithoutZipSignature() throws Exception {
        Application context = RuntimeEnvironment.getApplication();
        File apk = AppUpdater.apkFile(context);
        byte[] bytes = "not an apk".getBytes(StandardCharsets.UTF_8);
        apk.delete();
        try {
            assertThrows(IllegalStateException.class,
                    () -> AppUpdater.saveApk(context, bytes, AppUpdater.sha256(bytes)));
            assertFalse(apk.exists());
        } finally {
            apk.delete();
            new File(context.getFilesDir(), "update.apk.tmp").delete();
        }
    }

    @Test
    public void allowsOnlyHttpsGitHubHosts() throws Exception {
        AppUpdater.assertAllowedUrl(new URL("https://api.github.com/repos/a/b/releases/latest"));
        AppUpdater.assertAllowedUrl(new URL("https://release-assets.githubusercontent.com/file"));
        AppUpdater.assertAllowedUrl(new URL("https://objects.githubusercontent.com/file"));

        assertThrows(IllegalStateException.class,
                () -> AppUpdater.assertAllowedUrl(new URL("http://api.github.com/releases")));
        assertThrows(IllegalStateException.class,
                () -> AppUpdater.assertAllowedUrl(new URL("https://evil.example/releases")));
        assertThrows(IllegalStateException.class,
                () -> AppUpdater.assertAllowedUrl(new URL("https://api.github.com:8443/releases")));
        assertThrows(IllegalStateException.class,
                () -> AppUpdater.assertAllowedUrl(new URL("https://user@api.github.com/releases")));
        assertThrows(IllegalStateException.class,
                () -> AppUpdater.assertAllowedUrl(new URL("https://api.github.com.evil.test/a")));
    }

    @Test
    public void signatureDigestsAreSortedHex() throws Exception {
        Signature first = new Signature(new byte[]{1, 2, 3});
        Signature second = new Signature(new byte[]{4, 5, 6});

        List<String> digests = AppUpdater.signatureDigests(new Signature[]{second, first});

        assertEquals(2, digests.size());
        for (String digest : digests) {
            assertEquals(64, digest.length());
            assertEquals(digest.toLowerCase(java.util.Locale.US), digest);
        }
        assertTrue(digests.get(0).compareTo(digests.get(1)) < 0);
        assertEquals(digests, AppUpdater.signatureDigests(new Signature[]{first, second}));
    }

    @Test
    public void compareInstallRejectsVersionDowngrade() {
        String problem = AppUpdater.compareInstall(10, Arrays.asList("aa"), 9, Arrays.asList("aa"));
        assertNotNull(problem);
        assertTrue(problem.contains("10"));
        assertTrue(problem.contains("9"));
    }

    @Test
    public void compareInstallRejectsDifferentSignature() {
        String problem = AppUpdater.compareInstall(9, Arrays.asList("aa"), 9, Arrays.asList("bb"));
        assertNotNull(problem);
        assertTrue(problem.contains("другим ключом"));
    }

    @Test
    public void compareInstallAcceptsSameVersionAndSignature() {
        assertNull(AppUpdater.compareInstall(9, Arrays.asList("aa"), 9, Arrays.asList("aa")));
        assertNull(AppUpdater.compareInstall(8, Arrays.asList("aa"), 9, Arrays.asList("aa")));
    }

    @Test
    public void compareInstallSkipsUnknownSignatures() {
        assertNull(AppUpdater.compareInstall(9, Collections.emptyList(), 9, Arrays.asList("bb")));
        assertNull(AppUpdater.compareInstall(9, Arrays.asList("aa"), 9, Collections.emptyList()));
    }

    @Test
    public void installProblemIgnoresUnreadableApk() {
        Application context = RuntimeEnvironment.getApplication();
        File missing = new File(context.getFilesDir(), "missing-update.apk");
        assertNull(AppUpdater.installProblem(context, missing));
    }
}
