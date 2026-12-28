package com.sergio.multidownload.ui.video;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ContentUris;
import android.content.Intent;
import android.net.Uri;
import android.provider.MediaStore;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.PopupMenu;

import com.sergio.multidownload.R;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.ui.MainActivity;
import com.sergio.multidownload.ui.status.StatusFileProvider;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.video.Video;

import java.io.File;

/** O que se pode fazer a um video do telemovel (menu ⋮). */
final class VideoActions {
    private static final int RESTART = 1;
    private static final int SHARE = 2;
    private static final int DETAILS = 3;
    private static final int DELETE = 4;

    private final MainActivity activity;

    VideoActions(MainActivity activity) { this.activity = activity; }

    /** started: o video ficou a meio. */
    void showMenu(View anchor, Video video, boolean started,
                  Runnable onRestart, Runnable onDeleted) {
        PopupMenu popup = new PopupMenu(activity, anchor);
        if (started) {
            popup.getMenu().add(0, RESTART, 0, R.string.video_restart);
        }
        popup.getMenu().add(0, SHARE, 0, R.string.menu_share);
        popup.getMenu().add(0, DETAILS, 0, R.string.video_details);
        SpannableString red = new SpannableString(
                activity.getString(R.string.video_delete));
        red.setSpan(new ForegroundColorSpan(
                activity.getColor(R.color.error)), 0, red.length(), 0);
        popup.getMenu().add(0, DELETE, 0, red);
        popup.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == RESTART) {
                onRestart.run();
            } else if (item.getItemId() == SHARE) {
                share(video);
            } else if (item.getItemId() == DETAILS) {
                showDetails(video);
            } else {
                confirmDelete(video, onDeleted);
            }
            return true;
        });
        popup.show();
    }

    void share(Video video) {
        File file = new File(video.path);
        Uri uri = null;
        if (video.isOutside()) {
            uri = video.uri();
        } else if (file.isFile()) {
            // O provider da app so serve a pasta dela.
            uri = video.mediaId >= 0 ? ContentUris.withAppendedId(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    video.mediaId) : StatusFileProvider.uriFor(file);
        }
        if (uri == null) {
            activity.toast(activity.getString(
                    R.string.recents_file_missing));
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("video/*");
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.setClipData(ClipData.newRawUri("", uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        activity.startActivity(Intent.createChooser(send, null));
    }

    void showDetails(Video video) {
        String size = video.width > 0 && video.height > 0
                ? video.width + " × " + video.height : "—";
        new AlertDialog.Builder(activity)
                .setTitle(R.string.video_details)
                .setMessage(activity.getString(
                        R.string.video_details_text, video.title,
                        FormatUtils.formatDuration(
                                video.durationMs / 1000), size,
                        FormatUtils.formatSize(video.size),
                        video.isOutside() ? activity.getString(
                                R.string.video_outside)
                                : video.path))
                .setPositiveButton(R.string.music_done, null)
                .show();
    }

    private void confirmDelete(Video video, Runnable onDeleted) {
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.video_delete)
                .setMessage(activity.getString(
                        R.string.video_delete_message, video.title))
                .setPositiveButton(R.string.menu_delete, (d, w) -> {
                    File file = new File(video.path);
                    if (file.exists() && !file.delete()) {
                        activity.toast(activity.getString(
                                R.string.delete_failed));
                        return;
                    }
                    StoragePaths.scanAsync(activity, file, null);
                    onDeleted.run();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setTextColor(activity.getColor(R.color.error));
    }
}
