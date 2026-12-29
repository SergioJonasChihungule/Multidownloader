package com.sergio.multidownload.cleanup;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.os.Bundle;
import android.provider.MediaStore;

import com.sergio.multidownload.utils.Quiet;

/** Lista de todos os ficheiros que o Android ja tem feita: chega
 *  num instante, e percorrer as pastas uma a uma leva minutos. */
public final class PhoneIndex {
    private static final String[] COLUMNS = {
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.SIZE};

    private PhoneIndex() { }

    /** false se o indice nao respondeu ou esta vazio. */
    public static boolean addTo(Context context, PhoneScan scan) {
        Bundle all = new Bundle();
        // Sem isto, o que esta no lixo ou por acabar nao vem.
        all.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED,
                MediaStore.MATCH_INCLUDE);
        all.putInt(MediaStore.QUERY_ARG_MATCH_PENDING,
                MediaStore.MATCH_INCLUDE);
        ContentResolver resolver = context.getContentResolver();
        try (Cursor cursor = resolver.query(
                MediaStore.Files.getContentUri(
                        MediaStore.VOLUME_EXTERNAL_PRIMARY),
                COLUMNS, all, null)) {
            if (cursor == null || cursor.getCount() == 0) return false;
            while (cursor.moveToNext() && !scan.isCancelled()) {
                String path = cursor.getString(0);
                if (path != null) scan.add(path, cursor.getLong(1));
            }
            return true;
        } catch (RuntimeException unavailable) {
            Quiet.note(unavailable);
            return false;
        }
    }
}
