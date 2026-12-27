package com.sergio.multidownload.services;

import android.app.Activity;
import android.os.Environment;

import com.sergio.multidownload.R;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.ui.status.StatusFiles;

import java.io.File;

/** Guardar um estado do WhatsApp na galeria
 *  (MultiDownloader/status). Extraido de StatusController
 *  sem mudar comportamento. */
public final class StatusSaver {

    private StatusSaver() { }

    /**
     * Copia para /storage/emulated/0/MultiDownloader/status (raiz),
     * escrita direta + MediaScanner. Devolve null se guardou, ou
     * o motivo da falha para o toast.
     */
    public static String save(Activity activity, File source) {
        if (!source.isFile() || source.length() <= 0) {
            return activity.getString(R.string.status_save_error_missing);
        }
        if (!Environment.isExternalStorageManager()) {
            return activity.getString(
                    R.string.status_save_error_permission);
        }
        try {
            StoragePaths.copyToRoot(activity, source,
                    StoragePaths.statusDir(), source.getName(),
                    StatusFiles.mimeOf(source));
            return null;
        } catch (Exception e) {
            String detail = e.getMessage();
            return activity.getString(R.string.status_save_error_copy,
                    detail == null || detail.isEmpty()
                            ? e.getClass().getSimpleName() : detail);
        }
    }
}
