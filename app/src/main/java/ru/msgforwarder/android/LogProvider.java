package ru.msgforwarder.android;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.UriMatcher;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.FileNotFoundException;

/** Минимальный провайдер для разового доступа к файлу лога без androidx.FileProvider. */
public final class LogProvider extends ContentProvider {
    public static final String AUTHORITY = "ru.msgforwarder.android.logprovider";
    public static final Uri URI = Uri.parse("content://" + AUTHORITY + "/log");

    private static final UriMatcher MATCHER = new UriMatcher(UriMatcher.NO_MATCH);

    static {
        MATCHER.addURI(AUTHORITY, "log", 1);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (MATCHER.match(uri) != 1 || !"r".equals(mode)) {
            throw new FileNotFoundException("Only read-only access to the log is allowed");
        }
        return ParcelFileDescriptor.open(new LogStore(getContext()).currentFile(),
                ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return MATCHER.match(uri) == 1 ? "text/plain" : null;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
