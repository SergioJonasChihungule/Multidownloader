package com.sergio.multidownload.ui.download;

import com.sergio.multidownload.download.fetch.LinkResolver;

import android.app.Activity;
import android.app.AlertDialog;

import com.sergio.multidownload.R;

/** Aviso de que o link colocado nao e de um video. */
public final class NotVideoDialog {

    private NotVideoDialog() { }

    /** onClose: depois de fechado, de qualquer maneira. */
    public static void show(Activity activity, String url,
                            Runnable onClose) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        new AlertDialog.Builder(activity)
                .setTitle(R.string.not_video_title)
                .setMessage(activity.getString(
                        R.string.not_video_message,
                        LinkResolver.platformName(url)))
                .setPositiveButton(R.string.not_video_ok, null)
                .setOnDismissListener(d -> onClose.run())
                .show();
    }
}
