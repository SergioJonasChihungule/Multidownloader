package com.sergio.multidownload.ui;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;

import com.sergio.multidownload.R;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.utils.Quiet;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Partilhar e eliminar musicas e videos do telemovel, um ou
 *  muitos, sem prender o ecra. */
public final class DeviceFiles {
    private static final ExecutorService WORKER =
            Executors.newSingleThreadExecutor();

    private DeviceFiles() { }

    /** uris corre em segundo plano; links pode ir vazio. */
    public static void share(MainActivity activity, String mime,
                             Supplier<List<Uri>> uris, String links) {
        WORKER.execute(() -> {
            ArrayList<Uri> found = new ArrayList<>(uris.get());
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) {
                    send(activity, mime, found, links);
                }
            });
        });
    }

    private static void send(MainActivity activity, String mime,
                             ArrayList<Uri> uris, String links) {
        if (uris.isEmpty() && links.isEmpty()) {
            activity.toast(activity.getString(
                    R.string.recents_file_missing));
            return;
        }
        Intent send = new Intent(uris.size() > 1
                ? Intent.ACTION_SEND_MULTIPLE : Intent.ACTION_SEND);
        send.setType(uris.isEmpty() ? "text/plain" : mime);
        if (!links.isEmpty()) send.putExtra(Intent.EXTRA_TEXT, links);
        if (uris.size() == 1) {
            send.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        } else if (!uris.isEmpty()) {
            send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        }
        if (!uris.isEmpty()) {
            ClipData clip = ClipData.newRawUri("", uris.get(0));
            for (int i = 1; i < uris.size(); i++) {
                clip.addItem(new ClipData.Item(uris.get(i)));
            }
            send.setClipData(clip);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        try {
            activity.startActivity(Intent.createChooser(send, null));
        } catch (RuntimeException refused) {
            // O Android limita o tamanho do pedido entre apps, e um
            // ficheiro de outra app pode nao se deixar passar.
            Quiet.note(refused);
            activity.toast(activity.getString(uris.size() > 1
                    ? R.string.share_too_many
                    : R.string.recents_file_missing));
        }
    }

    /** gone recebe os caminhos que ja nao existem. */
    public static void confirmDelete(MainActivity activity, int title,
                                     String message, List<String> paths,
                                     Consumer<Set<String>> gone) {
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(R.string.menu_delete,
                        (d, w) -> delete(activity, paths, gone))
                .setNegativeButton(R.string.cancel, null)
                .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setTextColor(activity.getColor(R.color.error));
    }

    private static void delete(MainActivity activity, List<String> paths,
                               Consumer<Set<String>> gone) {
        WORKER.execute(() -> {
            Set<String> deleted = new LinkedHashSet<>();
            for (String path : paths) {
                File file = new File(path);
                if (file.exists() && !file.delete()) continue;
                StoragePaths.scanAsync(activity, file, null);
                deleted.add(path);
            }
            activity.runOnUiThread(() -> {
                if (activity.isDestroyed()) return;
                if (deleted.size() < paths.size()) {
                    activity.toast(activity.getString(
                            R.string.delete_failed));
                }
                if (!deleted.isEmpty()) gone.accept(deleted);
            });
        });
    }
}
