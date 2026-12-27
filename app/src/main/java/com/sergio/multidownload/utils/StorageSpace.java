package com.sergio.multidownload.utils;

import android.content.Context;
import android.os.Environment;
import android.os.StatFs;

import com.sergio.multidownload.R;

/** Espaco disponivel do armazenamento interno (onde vive
 *  /storage/emulated/0/MultiDownloader), mostrado no
 *  dialogo de download e nos Recentes. */
public final class StorageSpace {
    private StorageSpace() { }

    /** Bytes livres utilizaveis, ou -1 se nao der para ler. */
    public static long availableBytes() {
        try {
            return new StatFs(Environment
                    .getExternalStorageDirectory().getPath())
                    .getAvailableBytes();
        } catch (Exception e) {
            return -1;
        }
    }

    /** «Espaco livre no armazenamento interno: 45,67 GB»
     *  (base decimal e duas casas, como os tamanhos). */
    public static String label(Context context) {
        return label(context, availableBytes());
    }

    public static String label(Context context, long free) {
        if (free < 0) {
            return context.getString(
                    R.string.storage_free_unknown);
        }
        return context.getString(R.string.storage_free_internal,
                FormatUtils.formatSize(free));
    }
}
