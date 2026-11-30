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
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.nio.charset.StandardCharsets;

/** Провайдер отдаёт только чтение файла лога по фиксированному URI. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public final class LogProviderTest {
    private Application context;
    private LogStore log;
    private LogProvider provider;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        log = new LogStore(context);
        log.clear();
        provider = Robolectric.setupContentProvider(LogProvider.class);
    }

    @After
    public void tearDown() {
        log.clear();
    }

    @Test
    public void onCreateSucceeds() {
        assertEquals(true, provider.onCreate());
    }

    @Test
    public void getTypeReturnsTextPlainOnlyForLogUri() {
        assertEquals("text/plain", provider.getType(LogProvider.URI));
        assertNull(provider.getType(Uri.parse("content://" + LogProvider.AUTHORITY + "/other")));
    }

    @Test
    public void openFileReturnsCurrentLogContent() throws Exception {
        log.append("line-1");
        log.append("line-2");

        ParcelFileDescriptor descriptor = provider.openFile(LogProvider.URI, "r");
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

        assertEquals("line-1\nline-2\n",
                content.replaceAll("(?m)^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} ", ""));
    }

    @Test
    public void writeModeIsRejected() {
        assertThrows(FileNotFoundException.class, () -> provider.openFile(LogProvider.URI, "w"));
        assertThrows(FileNotFoundException.class, () -> provider.openFile(LogProvider.URI, "rw"));
    }

    @Test
    public void unknownUriIsRejected() {
        assertThrows(FileNotFoundException.class,
                () -> provider.openFile(Uri.parse("content://" + LogProvider.AUTHORITY + "/other"), "r"));
    }

    @Test
    public void missingLogFileIsReported() {
        log.clear();
        assertThrows(FileNotFoundException.class, () -> provider.openFile(LogProvider.URI, "r"));
    }

    @Test
    public void mutationOperationsAreNoOps() {
        assertNull(provider.query(LogProvider.URI, null, null, null, null));
        assertNull(provider.insert(LogProvider.URI, null));
        assertEquals(0, provider.delete(LogProvider.URI, null, null));
        assertEquals(0, provider.update(LogProvider.URI, null, null, null));
    }
}
