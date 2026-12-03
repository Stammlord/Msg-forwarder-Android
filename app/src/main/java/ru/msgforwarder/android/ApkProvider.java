package ru.msgforwarder.android;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.UriMatcher;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/** Отдаёт скачанный APK системному установщику без androidx.FileProvider. */
public final class ApkProvider extends ContentProvider {
    public static final String AUTHORITY = "ru.msgforwarder.android.apkprovider";
    public static final Uri URI = Uri.parse("content://" + AUTHORITY + "/update.apk");

    private static final UriMatcher MATCHER = new UriMatcher(UriMatcher.NO_MATCH);

    static {
        MATCHER.addURI(AUTHORITY, "update.apk", 1);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (MATCHER.match(uri) != 1 || !"r".equals(mode)) {
            throw new FileNotFoundException("Only read-only access to the update APK is allowed");
        }
        File apk = AppUpdater.apkFile(getContext());
        if (!apk.exists() || apk.length() == 0) {
            throw new FileNotFoundException("Update APK is not downloaded");
        }
        return ParcelFileDescriptor.open(apk, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return MATCHER.match(uri) == 1 ? "application/vnd.android.package-archive" : null;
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
