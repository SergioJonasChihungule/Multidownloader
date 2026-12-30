package com.sergio.multidownload.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.widget.Toast;

import com.sergio.multidownload.R;
import com.sergio.multidownload.crash.CrashLog;
import com.sergio.multidownload.crash.CrashText;
import com.sergio.multidownload.ui.status.StatusFileProvider;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** Erros que fecharam a app: ver, enviar e apagar. */
final class CrashDialog {
    /** Um registo de «nao responde» pode ter centenas de KB; no
     *  ecra chega o principio, e enviado segue inteiro. */
    private static final int MAX_SHOWN = 20_000;

    private final Activity activity;
    private final Runnable onChange;

    CrashDialog(Activity activity, Runnable onChange) {
        this.activity = activity;
        this.onChange = onChange;
    }

    void open() {
        List<File> files = CrashLog.files(activity);
        String[] names = new String[files.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = CrashText.label(files.get(i).getName());
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.settings_errors_saved)
                .setItems(names, (d, which) -> show(files.get(which)))
                .setNeutralButton(R.string.settings_errors_clear,
                        (d, w) -> confirmClear(files))
                .setNegativeButton(R.string.close, null)
                .show();
    }

    private void show(File file) {
        String text;
        try (InputStream in = Files.newInputStream(file.toPath())) {
            text = new String(in.readNBytes(MAX_SHOWN),
                    StandardCharsets.UTF_8);
            if (file.length() > MAX_SHOWN) text += "…";
        } catch (IOException e) {
            text = activity.getString(R.string.settings_errors_unreadable);
        }
        new AlertDialog.Builder(activity)
                .setTitle(CrashText.label(file.getName()))
                .setMessage(text)
                .setPositiveButton(R.string.settings_errors_send,
                        (d, w) -> send(file))
                .setNeutralButton(R.string.delete, (d, w) -> {
                    file.delete();
                    onChange.run();
                })
                .setNegativeButton(R.string.close, null)
                .show();
    }

    private void send(File file) {
        try {
            activity.startActivity(Intent.createChooser(
                    new Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "MultiDownloader "
                                    + CrashText.label(file.getName()))
                            .putExtra(Intent.EXTRA_STREAM,
                                    StatusFileProvider.uriFor(file))
                            .addFlags(Intent
                                    .FLAG_GRANT_READ_URI_PERMISSION),
                    activity.getString(R.string.settings_errors_send)));
        } catch (RuntimeException refused) {
            Toast.makeText(activity, R.string.settings_open_failed,
                    Toast.LENGTH_LONG).show();
        }
    }

    private void confirmClear(List<File> files) {
        new AlertDialog.Builder(activity)
                .setTitle(R.string.settings_errors_clear_title)
                .setPositiveButton(R.string.delete, (d, w) -> {
                    for (File file : files) file.delete();
                    onChange.run();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
