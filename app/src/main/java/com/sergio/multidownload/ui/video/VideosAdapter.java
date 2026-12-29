package com.sergio.multidownload.ui.video;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.video.Video;
import com.sergio.multidownload.video.VideoLibrary;
import com.sergio.multidownload.video.VideoThumbs;

import java.util.ArrayList;
import java.util.List;

/** Videos ou pastas da aba Video, em grelha ou em lista. */
final class VideosAdapter extends BaseAdapter {
    /** Com estas colunas ou mais, so a imagem. */
    static final int BARE_COLUMNS = 3;
    /** Com estas, a imagem e tao pequena que basta uma reduzida. */
    private static final int SMALL_COLUMNS = 5;
    private static final int[] LAYOUTS = {R.layout.item_device_video,
            R.layout.item_device_video_tile,
            R.layout.item_device_video_small};

    static final class Row {
        /** Caminho da pasta, ou null quando a linha e um video. */
        final String folder;
        /** O video, ou os da pasta. */
        final List<Video> videos;

        Row(String folder, List<Video> videos) {
            this.folder = folder;
            this.videos = videos;
        }
    }

    interface Host {
        /** 0..1 do video ja visto. */
        float progress(Video video);
        void onMenu(View anchor, Video video);
        boolean selecting();
        boolean isSelected(Video video);
        boolean isLast(Video video);
    }

    private final Activity activity;
    private final Host host;
    private List<Row> rows = new ArrayList<>();
    /** 0 = em lista. */
    private int columns;

    VideosAdapter(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    void show(List<Row> next) {
        rows = next;
        notifyDataSetChanged();
    }

    /** 0 = em lista. */
    void setColumns(int columns) {
        if (this.columns == columns) return;
        this.columns = columns;
        notifyDataSetChanged();
    }

    @Override public int getCount() { return rows.size(); }
    @Override public Row getItem(int position) { return rows.get(position); }
    @Override public long getItemId(int position) { return position; }
    @Override public int getViewTypeCount() { return LAYOUTS.length; }
    @Override public int getItemViewType(int position) {
        return columns == 0 ? 0 : columns < BARE_COLUMNS ? 1 : 2;
    }

    @Override
    public View getView(int position, View reused, ViewGroup parent) {
        View view = reused;
        if (view == null) {
            view = activity.getLayoutInflater().inflate(
                    LAYOUTS[getItemViewType(position)], parent, false);
        }
        Row row = rows.get(position);
        Video video = row.videos.get(0);
        boolean folder = row.folder != null;
        TextView duration = view.findViewById(R.id.device_video_duration);
        duration.setText(folder ? "" : FormatUtils.formatDuration(
                video.durationMs / 1000));
        duration.setVisibility(folder || video.durationMs == 0
                ? View.GONE : View.VISIBLE);
        ProgressBar progress = view.findViewById(
                R.id.device_video_progress);
        float seen = folder ? 0 : host.progress(video);
        progress.setVisibility(seen > 0 ? View.VISIBLE : View.GONE);
        progress.setProgress(Math.round(seen * progress.getMax()));
        VideoThumbs.into((ImageView) view.findViewById(
                R.id.device_video_thumb), video,
                columns >= SMALL_COLUMNS);
        boolean selecting = !folder && host.selecting();
        CheckBox check = view.findViewById(R.id.device_video_check);
        check.setVisibility(selecting ? View.VISIBLE : View.GONE);
        check.setChecked(selecting && host.isSelected(video));
        boolean last = !folder && host.isLast(video);
        view.setActivated(last);
        view.setStateDescription(last ? activity.getString(
                R.string.video_last_seen) : null);
        if (columns >= BARE_COLUMNS) {
            // Sem titulo a vista, o leitor de ecra ainda o diz.
            view.setContentDescription(video.title);
        } else {
            bindText(view, row, video, selecting);
        }
        return view;
    }

    private void bindText(View view, Row row, Video video,
                          boolean selecting) {
        boolean folder = row.folder != null;
        TextView title = view.findViewById(R.id.device_video_title);
        TextView detail = view.findViewById(R.id.device_video_detail);
        title.setText(folder ? VideoLibrary.nameOf(row.folder)
                : video.title);
        detail.setText(folder ? count(row.videos.size()) + "\n"
                + row.folder : detailOf(video));
        View menu = view.findViewById(R.id.device_video_menu);
        menu.setVisibility(folder ? View.GONE
                : selecting ? View.INVISIBLE : View.VISIBLE);
        menu.setOnClickListener(v -> host.onMenu(v, video));
    }

    private String count(int videos) {
        return activity.getResources().getQuantityString(
                R.plurals.video_count, videos, videos);
    }

    private static String detailOf(Video video) {
        String size = FormatUtils.formatSize(video.size);
        return video.quality().isEmpty() ? size
                : video.quality() + " · " + size;
    }
}
