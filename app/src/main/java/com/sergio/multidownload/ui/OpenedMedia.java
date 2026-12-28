package com.sergio.multidownload.ui;

import android.content.Intent;
import android.net.Uri;

import com.sergio.multidownload.R;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.music.MusicLibrary;
import com.sergio.multidownload.music.Track;
import com.sergio.multidownload.utils.OpenedFile;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.video.Video;
import com.sergio.multidownload.video.VideoLibrary;

import java.io.File;

/** Ficheiro aberto a partir de outra app: o audio vai para o
 *  reprodutor de musica e o video para o leitor da aba Video. */
final class OpenedMedia {
    private final MainActivity activity;
    /** So o ultimo pedido abre. */
    private int request;
    private boolean started;
    private Runnable waiting;

    OpenedMedia(MainActivity activity) { this.activity = activity; }

    static boolean isIn(Intent intent) {
        if (intent == null || intent.getData() == null
                || !Intent.ACTION_VIEW.equals(intent.getAction())
                // Reaberta pelos recentes do Android: ja foi vista.
                || (intent.getFlags() & Intent
                        .FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) {
            return false;
        }
        String scheme = intent.getData().getScheme();
        return "content".equals(scheme) || "file".equals(scheme);
    }

    void open(Intent intent) {
        Uri uri = intent.getData();
        String type = intent.getType();
        if ("file".equals(uri.getScheme())
                && !StoragePaths.hasAccess()) {
            activity.ensureStorageAccess(() -> { });
            return;
        }
        int mine = ++request;
        waiting = null;
        new Thread(() -> {
            try {
                OpenedFile opened = new OpenedFile(activity, uri, type);
                Runnable play = opened.audio ? music(opened)
                        : video(opened);
                show(mine, play);
            } catch (Exception unreadable) {
                Quiet.note(unreadable);
                show(mine, () -> activity.toast(activity.getString(
                        R.string.recents_play_failed)));
            }
        }).start();
    }

    private Runnable music(OpenedFile opened) throws Exception {
        File file = opened.file;
        if (file == null || !Track.isValidId(file.getPath())) {
            file = opened.copy(activity);
        }
        Track track = MusicLibrary.of(file);
        return () -> activity.playOpened(track);
    }

    private Runnable video(OpenedFile opened) {
        Video video = opened.file != null
                ? VideoLibrary.of(activity, opened.file)
                : VideoLibrary.outside(activity, opened.uri,
                        opened.name, opened.size);
        return () -> activity.playOpened(video);
    }

    private void show(int from, Runnable action) {
        activity.uiHandler.post(() -> {
            if (from != request || activity.isDestroyed()) return;
            if (started) {
                action.run();
            } else {
                waiting = action;
            }
        });
    }

    /** Se a app saiu do ecra entretanto, abre quando voltar. */
    void onStart() {
        started = true;
        Runnable action = waiting;
        waiting = null;
        if (action != null) action.run();
    }

    void onStop() { started = false; }
}
