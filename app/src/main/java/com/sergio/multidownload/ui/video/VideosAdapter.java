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
    }

    private final Activity activity;
    private final Host host;
    private List<Row> rows = new ArrayList<>();
    private boolean grid;

    VideosAdapter(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    void show(List<Row> next, boolean grid) {
        rows = next;
        this.grid = grid;
        notifyDataSetChanged();
    }

    @Override public int getCount() { return rows.size(); }
    @Override public Row getItem(int position) { return rows.get(position); }
    @Override public long getItemId(int position) { return position; }
    @Override public int getViewTypeCount() { return 2; }
    @Override public int getItemViewType(int position) { return grid ? 1 : 0; }

    @Override
    public View getView(int position, View reused, ViewGroup parent) {
        View view = reused;
        if (view == null) {
            view = activity.getLayoutInflater().inflate(grid
                    ? R.layout.item_device_video_tile
                    : R.layout.item_device_video, parent, false);
        }
        Row row = rows.get(position);
        Video video = row.videos.get(0);
        boolean folder = row.folder != null;
        TextView title = view.findViewById(R.id.device_video_title);
        TextView detail = view.findViewById(R.id.device_video_detail);
        TextView duration = view.findViewById(R.id.device_video_duration);
        title.setText(folder ? VideoLibrary.nameOf(row.folder)
                : video.title);
        detail.setText(folder ? count(row.videos.size()) + "\n"
                + row.folder : detailOf(video));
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
                R.id.device_video_thumb), video);
        View menu = view.findViewById(R.id.device_video_menu);
        boolean selecting = !folder && host.selecting();
        CheckBox check = view.findViewById(R.id.device_video_check);
        check.setVisibility(selecting ? View.VISIBLE : View.GONE);
        check.setChecked(selecting && host.isSelected(video));
        menu.setVisibility(folder ? View.GONE
                : selecting ? View.INVISIBLE : View.VISIBLE);
        menu.setOnClickListener(v -> host.onMenu(v, video));
        return view;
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
