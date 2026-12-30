package com.sergio.multidownload.ui.status;

import com.sergio.multidownload.download.engine.StoragePaths;

import com.sergio.multidownload.ui.status.StatusController;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Serve estados do WhatsApp a outras apps (previsualizar) sem
 * dependencia AndroidX/FileProvider. So aceita ficheiros dentro
 * das pastas .Statuses conhecidas.
 */
public class StatusFileProvider extends ContentProvider {
    public static final String AUTHORITY =
            "com.sergio.multidownload.statusfiles";

    public static Uri uriFor(File file) {
        return new Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath(file.getAbsolutePath())
                .build();
    }

    private File resolve(Uri uri) throws FileNotFoundException {
        String path = uri.getLastPathSegment();
        if (path == null) throw new FileNotFoundException("sem caminho");
        try {
            File file = new File(path).getCanonicalFile();
            java.util.List<File> allowed =
                    new java.util.ArrayList<>(
                            StatusController.statusDirs());
            allowed.add(com.sergio.multidownload.download.engine
                    .StoragePaths.root());
            // Temporario desencriptado do Cofre (player externo):
            // cache interna da app, nunca pasta partilhada.
            if (getContext() != null) {
                allowed.add(new File(getContext().getCacheDir(),
                        "vault_temp"));
                // Erros guardados sem acesso aos ficheiros.
                allowed.add(com.sergio.multidownload.crash.CrashLog
                        .pendingFolder(getContext()));
            }
            for (File dir : allowed) {
                String base = dir.getCanonicalPath() + File.separator;
                if (file.getPath().startsWith(base) && file.isFile()) {
                    return file;
                }
            }
        } catch (Exception e) {
            throw new FileNotFoundException(String.valueOf(e));
        }
        throw new FileNotFoundException("fora das pastas permitidas");
    }

    @Override public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        return ParcelFileDescriptor.open(resolve(uri),
                ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        try {
            File f = resolve(uri);
            String n = f.getName().toLowerCase(java.util.Locale.ROOT);
            if (n.endsWith(".mp3")) return "audio/mpeg";
            if (n.endsWith(".m4a")) return "audio/mp4";
            if (n.endsWith(".txt")) return "text/plain";
            if (n.endsWith(".webm")) return "video/webm";
            return StatusController.mimeOf(f);
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        // Nome e tamanho: sem eles, um .txt chega ao email ou ao
        // WhatsApp como anexo sem nome.
        File file;
        try {
            file = resolve(uri);
        } catch (FileNotFoundException e) {
            return null;
        }
        String[] columns = projection != null ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME,
                        OpenableColumns.SIZE};
        Object[] row = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) {
                row[i] = file.getName();
            } else if (OpenableColumns.SIZE.equals(columns[i])) {
                row[i] = file.length();
            }
        }
        MatrixCursor cursor = new MatrixCursor(columns, 1);
        cursor.addRow(row);
        return cursor;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection,
                      String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }
}
