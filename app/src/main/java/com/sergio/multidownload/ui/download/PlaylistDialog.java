package com.sergio.multidownload.ui.download;

import com.sergio.multidownload.data.AppSettings;
import com.sergio.multidownload.download.engine.DownloadStarter;
import com.sergio.multidownload.download.fetch.PlaylistLinks;
import com.sergio.multidownload.download.fetch.VideoLister;
import com.sergio.multidownload.ui.ThumbLoader;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.StorageSpace;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;

import com.sergio.multidownload.R;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Videos de uma playlist: escolher quais e o formato, e descarregar
 *  todos de uma vez. */
public final class PlaylistDialog {
    // Pela ordem da lista; 0 e so audio.
    private static final int[] HEIGHTS = {1080, 720, 480, 360, 0, 0};
    private static final int MP3_FORMAT = 4;

    private final Activity activity;
    private final Runnable afterStart;
    private final DownloadOptionsDialog.Host host;
    private final List<JSONObject> videos = new ArrayList<>();
    // Os que se tiraram: o que chega depois entra ja escolhido.
    private final Set<String> skipped = new HashSet<>();
    private final Adapter adapter = new Adapter();
    // A partilha abre numa Activity transparente, sem o tema.
    private final Context themed;
    private final Dialog dialog;
    private final VideoLister lister;
    private final TextView title;
    private final TextView status;
    private final CheckBox all;
    private final Spinner format;
    private final TextView download;
    private boolean loading = true;
    private boolean started;

    /** url: link com a playlist (ver PlaylistLinks). */
    public static void show(Activity activity, String url,
            Runnable afterStart, DownloadOptionsDialog.Host host) {
        new PlaylistDialog(activity, afterStart, host).open(url);
    }

    private PlaylistDialog(Activity activity, Runnable afterStart,
                           DownloadOptionsDialog.Host host) {
        this.activity = activity;
        this.afterStart = afterStart;
        this.host = host;
        themed = new ContextThemeWrapper(activity, R.style.AppTheme);
        View view = LayoutInflater.from(themed)
                .inflate(R.layout.dialog_playlist, null);
        title = view.findViewById(R.id.playlist_title);
        status = view.findViewById(R.id.playlist_status);
        all = view.findViewById(R.id.playlist_all);
        format = view.findViewById(R.id.playlist_format);
        download = view.findViewById(R.id.playlist_download);
        ListView list = view.findViewById(R.id.playlist_videos);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, row, position, id) -> {
            String video = videos.get(position).optString("id");
            if (!skipped.remove(video)) skipped.add(video);
            refresh();
        });
        all.setOnClickListener(v -> {
            skipped.clear();
            if (!all.isChecked()) {
                for (JSONObject video : videos) {
                    skipped.add(video.optString("id"));
                }
            }
            refresh();
        });
        bindFormats();
        dialog = new Dialog(themed);
        dialog.requestWindowFeature(
                android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(view);
        view.findViewById(R.id.playlist_cancel)
                .setOnClickListener(v -> dialog.cancel());
        download.setOnClickListener(v -> start());
        lister = new VideoLister(activity,
                new Handler(Looper.getMainLooper()),
                new VideoLister.Listener() {
                    @Override public void onVideo(JSONObject video) {
                        videos.add(video);
                        String name = video.optString("playlist_title");
                        if (!name.isEmpty()
                                && !video.isNull("playlist_title")) {
                            title.setText(name);
                        }
                        refresh();
                    }
                    @Override public void onFinished(boolean failed) {
                        loading = false;
                        refresh();
                    }
                });
    }

    /** O formato e a qualidade das Definicoes. */
    private int preferredFormat() {
        AppSettings settings = new AppSettings(activity);
        if (settings.format() == AppSettings.FORMAT_MP3) {
            return MP3_FORMAT;
        }
        if (settings.format() == AppSettings.FORMAT_M4A) {
            return MP3_FORMAT + 1;
        }
        for (int i = 0; i < MP3_FORMAT; i++) {
            if (HEIGHTS[i] == settings.quality()) return i;
        }
        return 1;
    }

    private void bindFormats() {
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < MP3_FORMAT; i++) {
            labels.add(activity.getString(R.string.type_video) + " "
                    + HEIGHTS[i] + "p");
        }
        String audio = activity.getString(R.string.type_audio);
        labels.add(audio + " MP3");
        labels.add(audio + " M4A");
        ArrayAdapter<String> formats = new ArrayAdapter<>(themed,
                R.layout.spinner_item, labels);
        formats.setDropDownViewResource(
                R.layout.spinner_dropdown_item);
        format.setAdapter(formats);
        format.setSelection(preferredFormat());
    }

    private void open(String url) {
        dialog.setOnDismissListener(d -> {
            lister.cancel();
            if (!started) host.onCancel();
        });
        refresh();
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(
                            android.graphics.Color.TRANSPARENT));
            android.util.DisplayMetrics screen =
                    activity.getResources().getDisplayMetrics();
            dialog.getWindow().setLayout(
                    (int) (screen.widthPixels * 0.94),
                    (int) (screen.heightPixels * 0.85));
        }
        lister.playlist(PlaylistLinks.playlistOf(url));
    }

    private List<JSONObject> chosen() {
        List<JSONObject> chosen = new ArrayList<>();
        for (JSONObject video : videos) {
            if (!skipped.contains(video.optString("id"))) {
                chosen.add(video);
            }
        }
        return chosen;
    }

    private void refresh() {
        List<JSONObject> chosen = chosen();
        status.setText(statusText(chosen));
        all.setVisibility(videos.isEmpty()
                ? View.INVISIBLE : View.VISIBLE);
        all.setChecked(!videos.isEmpty()
                && chosen.size() == videos.size());
        download.setText(chosen.isEmpty()
                ? activity.getString(R.string.download_action)
                : activity.getString(R.string.playlist_download,
                        chosen.size()));
        download.setEnabled(!chosen.isEmpty());
        download.setAlpha(chosen.isEmpty() ? 0.45f : 1f);
        adapter.notifyDataSetChanged();
    }

    private String statusText(List<JSONObject> chosen) {
        if (videos.isEmpty()) {
            return activity.getString(loading
                    ? R.string.playlist_loading
                    : R.string.playlist_failed);
        }
        long seconds = 0;
        for (JSONObject video : chosen) {
            seconds += video.optLong("duration", 0);
        }
        StringBuilder text = new StringBuilder(
                activity.getResources().getQuantityString(
                        R.plurals.playlist_videos, videos.size(),
                        videos.size()));
        if (seconds > 0) {
            text.append(" · ").append(
                    FormatUtils.formatDuration(seconds));
        }
        text.append('\n').append(StorageSpace.label(activity));
        if (videos.size() >= VideoLister.MAX_PLAYLIST) {
            text.append('\n').append(activity.getString(
                    R.string.playlist_cut, videos.size()));
        }
        return text.toString();
    }

    private void start() {
        List<JSONObject> chosen = chosen();
        if (chosen.isEmpty()) return;
        int position = format.getSelectedItemPosition();
        boolean audio = position >= MP3_FORMAT;
        started = true;
        dialog.dismiss();
        host.ensureStorageAccess(() -> {
            DownloadStarter.startPlaylist(activity, chosen, audio,
                    position == MP3_FORMAT,
                    audio ? 1080 : HEIGHTS[position]);
            host.toast(activity.getResources().getQuantityString(
                    R.plurals.playlist_started, chosen.size(),
                    chosen.size()));
        });
        if (afterStart != null) afterStart.run();
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return videos.size(); }

        @Override public Object getItem(int position) {
            return videos.get(position);
        }

        @Override public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View row, ViewGroup parent) {
            if (row == null) {
                row = LayoutInflater.from(themed).inflate(
                        R.layout.item_playlist_video, parent, false);
            }
            JSONObject video = videos.get(position);
            String id = video.optString("id");
            CheckBox check = row.findViewById(R.id.playlist_check);
            check.setChecked(!skipped.contains(id));
            TextView name = row.findViewById(R.id.playlist_name);
            name.setText(video.optString("title"));
            long duration = video.optLong("duration", 0);
            TextView detail = row.findViewById(R.id.playlist_detail);
            detail.setText((position + 1) + (duration > 0
                    ? " · " + FormatUtils.formatDuration(duration)
                    : ""));
            ImageView thumb = row.findViewById(R.id.playlist_thumb);
            String cover = "https://i.ytimg.com/vi/" + id
                    + "/mqdefault.jpg";
            // A mesma linha e refeita a cada video que chega.
            if (!cover.equals(thumb.getTag())) {
                thumb.setImageDrawable(null);
                ThumbLoader.load(thumb, cover, null, 180);
            }
            return row;
        }
    }
}
