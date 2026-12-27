package com.sergio.multidownload.ui.download;

import android.app.Activity;
import android.content.Intent;

/** Pedido de acesso a todo o armazenamento antes de
 *  descarregar. Extraido de MainActivity sem mudar
 *  comportamento. */
public final class StorageAccessGate {

    private StorageAccessGate() { }

    /** Pasta final na raiz exige todo o armazenamento; pacote
     *  novo comeca sem ele. Pedir ANTES de descarregar, nao
     *  falhar no «A guardar» depois de gastar os dados. */
    /** Pasta final na raiz exige todo o armazenamento; pacote
     *  novo comeca sem ele. Pedir ANTES de descarregar, nao
     *  falhar no «A guardar» depois de gastar os dados. */
    public static boolean ensure(Activity activity,
            Runnable proceed,
            java.util.function.Consumer<String> toast) {
        if (android.os.Environment.isExternalStorageManager()) {
            proceed.run();
            return true;
        }
        new android.app.AlertDialog.Builder(activity)
                .setTitle("Acesso ao armazenamento")
                .setMessage("Para guardar em MultiDownloader/audio, "
                        + "MultiDownloader/vídeo, MultiDownloader/status e "
                        + "o Cofre em MultiDownloader/.private na raiz "
                        + "do armazenamento, autoriza o acesso "
                        + "a todo o armazenamento interno. Sem isto o "
                        + "download não arranca.")
                .setPositiveButton("Autorizar", (d, w) -> {
                    try {
                        activity.startActivity(new Intent(
                                android.provider.Settings
                                        .ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                android.net.Uri.parse("package:"
                                        + activity.getPackageName())));
                    } catch (Exception e) {
                        toast.accept("Abre Definições > Apps > MultiDownloader "
                                + "> Acesso a todos os ficheiros.");
                    }
                })
                .setNegativeButton("Agora não", null)
                .show();
        return false;
    }
}
