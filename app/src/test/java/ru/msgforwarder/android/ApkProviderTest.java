package ru.msgforwarder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import android.app.Application;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** Провайдер отдаёт скачанный APK только на чтение и только по фиксированному URI. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public final class ApkProviderTest {
    private Application context;
    private ApkProvider provider;
    private File apk;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        provider = Robolectric.setupContentProvider(ApkProvider.class);
        apk = AppUpdater.apkFile(context);
        apk.delete();
    }

    @After
    public void tearDown() {
        apk.delete();
        new File(context.getFilesDir(), "update.apk.tmp").delete();
    }

    @Test
    public void onCreateSucceeds() {
        assertEquals(true, provider.onCreate());
    }

    @Test
    public void getTypeReturnsApkMimeOnlyForUpdateUri() {
        assertEquals("application/vnd.android.package-archive", provider.getType(ApkProvider.URI));
        assertNull(provider.getType(Uri.parse("content://" + ApkProvider.AUTHORITY + "/other")));
    }

    @Test
    public void openFileReturnsDownloadedApk() throws Exception {
        byte[] bytes = "PK\u0003\u0004payload".getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream out = new FileOutputStream(apk)) {
            out.write(bytes);
        }

        ParcelFileDescriptor descriptor = provider.openFile(ApkProvider.URI, "r");
        String content;
        try (FileInputStream in = new FileInputStream(descriptor.getFileDescriptor())) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[256];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            content = new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            descriptor.close();
        }

        assertEquals(new String(bytes, StandardCharsets.UTF_8), content);
    }

    @Test
    public void writeModeIsRejected() {
        assertThrows(FileNotFoundException.class, () -> provider.openFile(ApkProvider.URI, "w"));
        assertThrows(FileNotFoundException.class, () -> provider.openFile(ApkProvider.URI, "rw"));
    }

    @Test
    public void unknownUriIsRejected() {
        assertThrows(FileNotFoundException.class,
                () -> provider.openFile(Uri.parse("content://" + ApkProvider.AUTHORITY + "/other"), "r"));
    }

    @Test
    public void missingApkIsReported() {
        assertThrows(FileNotFoundException.class, () -> provider.openFile(ApkProvider.URI, "r"));
    }

    @Test
    public void mutationOperationsAreNoOps() {
        assertNull(provider.query(ApkProvider.URI, null, null, null, null));
        assertNull(provider.insert(ApkProvider.URI, null));
        assertEquals(0, provider.delete(ApkProvider.URI, null, null));
        assertEquals(0, provider.update(ApkProvider.URI, null, null, null));
    }
}
