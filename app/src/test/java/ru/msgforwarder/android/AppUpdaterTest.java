package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.net.URL;

/** Разбор ответа GitHub Releases и ограничение адресов обновления. */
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
    public void parsesSha256FromReleaseBody() {
        assertEquals(HASH, AppUpdater.parseSha256("APK SHA256: " + HASH));
        assertEquals(HASH, AppUpdater.parseSha256("sha-256\n" + HASH.toUpperCase()));
        assertNull(AppUpdater.parseSha256("no hash here"));
        assertNull(AppUpdater.parseSha256(null));
    }

    @Test
    public void computesSha256() throws Exception {
        assertEquals(HASH, AppUpdater.sha256("abc".getBytes("UTF-8")));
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
}
