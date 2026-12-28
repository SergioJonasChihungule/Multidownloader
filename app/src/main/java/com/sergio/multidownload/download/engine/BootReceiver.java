package com.sergio.multidownload.download.engine;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Depois de um reinicio (ou actualizacao da app), restaura
 *  os downloads pausados como «Pausado» nos Recentes, com o
 *  \u25b6 pronto. Retomar e sempre toque do utilizador,
 *  menos nos que aguardavam pela ligacao: esses continuam
 *  sozinhos, sobre os parciais persistidos. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || "com.htc.intent.action.QUICKBOOT_POWERON"
                        .equals(action)) {
            PausedJobs.restorePausedOnBootOrOpen(context);
        }
    }
}
