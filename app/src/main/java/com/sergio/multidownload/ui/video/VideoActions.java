package com.sergio.multidownload.ui.video;

import android.app.AlertDialog;
import android.content.ContentUris;
import android.net.Uri;
import android.provider.MediaStore;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.PopupMenu;

import com.sergio.multidownload.R;
import com.sergio.multidownload.ui.DeviceFiles;
import com.sergio.multidownload.ui.MainActivity;
import com.sergio.multidownload.ui.status.StatusFileProvider;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.video.Video;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** O que se pode fazer a um video do telemovel (menu ⋮). */
final class VideoActions {
    private static final int RESTART = 1;
    private static final int SHARE = 2;
    private static final int DETAILS = 3;
    private static final int DELETE = 4;
    private static final int SELECT = 5;

    private final MainActivity activity;

    VideoActions(MainActivity activity) { this.activity = activity; }

    /** started: o video ficou a meio. */
    void showMenu(View anchor, Video video, boolean started,
                  Runnable onSelect, Runnable onRestart,
                  Consumer<Set<String>> onDeleted) {
        PopupMenu popup = new PopupMenu(activity, anchor);
        if (started) {
            popup.getMenu().add(0, RESTART, 0, R.string.video_restart);
        }
        popup.getMenu().add(0, SELECT, 0, R.string.selection_start);
        popup.getMenu().add(0, SHARE, 0, R.string.menu_share);
        popup.getMenu().add(0, DETAILS, 0, R.string.video_details);
        SpannableString red = new SpannableString(
                activity.getString(R.string.video_delete));
        red.setSpan(new ForegroundColorSpan(
                activity.getColor(R.color.error)), 0, red.length(), 0);
        popup.getMenu().add(0, DELETE, 0, red);
        popup.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == SELECT) {
                onSelect.run();
            } else if (item.getItemId() == RESTART) {
                onRestart.run();
            } else if (item.getItemId() == SHARE) {
                share(Collections.singletonList(video));
            } else if (item.getItemId() == DETAILS) {
                showDetails(video);
            } else {
                confirmDelete(Collections.singletonList(video),
                        onDeleted);
            }
            return true;
        });
        popup.show();
    }

    void share(List<Video> videos) {
        DeviceFiles.share(activity, "video/*", () -> {
            List<Uri> uris = new ArrayList<>();
            for (Video video : videos) {
                if (video.isOutside()) {
                    uris.add(video.uri());
                    continue;
                }
                File file = new File(video.path);
                if (!file.isFile()) continue;
                // O provider da app so serve a pasta dela.
                uris.add(video.mediaId >= 0 ? ContentUris.withAppendedId(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        video.mediaId) : StatusFileProvider.uriFor(file));
            }
            return uris;
        }, "");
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

    /** onDeleted recebe os caminhos eliminados. */
    void confirmDelete(List<Video> videos,
                       Consumer<Set<String>> onDeleted) {
        List<String> paths = new ArrayList<>();
        for (Video video : videos) paths.add(video.path);
        int count = videos.size();
        String message = count == 1 ? activity.getString(
                R.string.video_delete_message, videos.get(0).title)
                : activity.getResources().getQuantityString(
                        R.plurals.video_delete_many, count, count);
        DeviceFiles.confirmDelete(activity, R.string.video_delete,
                message, paths, onDeleted);
    }
}
