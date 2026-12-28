package com.sergio.multidownload.ui.download;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;

import com.sergio.multidownload.R;

/** Pedido de acesso aos ficheiros do telemovel, com o mesmo
 *  texto em toda a app. */
public final class StorageAccessGate {

    private StorageAccessGate() { }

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
        ask(activity, toast, () -> { });
        return false;
    }

    /** onClose: depois de fechado, com ou sem autorizacao. */
    public static void ask(Activity activity,
            java.util.function.Consumer<String> toast,
            Runnable onClose) {
        new AlertDialog.Builder(activity)
                .setTitle(R.string.storage_ask_title)
                .setMessage(R.string.storage_ask_message)
                .setPositiveButton(R.string.storage_ask_yes, (d, w) -> {
                    try {
                        activity.startActivity(new Intent(
                                android.provider.Settings
                                        .ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                android.net.Uri.parse("package:"
                                        + activity.getPackageName())));
                    } catch (Exception e) {
                        toast.accept(activity.getString(
                                R.string.storage_ask_manual));
                    }
                })
                .setNegativeButton(R.string.storage_ask_no, null)
                .setOnDismissListener(d -> onClose.run())
                .show();
    }
}
