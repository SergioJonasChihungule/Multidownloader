package com.sergio.multidownload.ui.identify;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.BaseAdapter;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.recognize.Song;
import com.sergio.multidownload.recognize.SongHistory;
import com.sergio.multidownload.ui.ThumbLoader;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Musicas ja identificadas: tocar numa abre «Ouvir e baixar». */
public final class SongHistoryDialog {
    private final Activity activity;
    private final Consumer<Song> onSong;
    private final Dialog dialog;
    private final View empty;
    private final View clear;
    private final Rows rows = new Rows();
    private List<SongHistory.Entry> entries = new ArrayList<>();

    private SongHistoryDialog(Activity activity, Consumer<Song> onSong) {
        this.activity = activity;
        this.onSong = onSong;
        View view = LayoutInflater.from(activity)
                .inflate(R.layout.dialog_song_history, null);
        empty = view.findViewById(R.id.song_history_empty);
        clear = view.findViewById(R.id.song_history_clear);
        ListView list = view.findViewById(R.id.song_history_list);
        list.setAdapter(rows);
        dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(view);
        list.setOnItemClickListener((parent, row, position, id) -> {
            dialog.dismiss();
            onSong.accept(entries.get(position).song);
        });
        clear.setOnClickListener(v -> confirmClear());
        view.findViewById(R.id.song_history_close)
                .setOnClickListener(v -> dialog.dismiss());
        refresh();
    }

    public static Dialog show(Activity activity, Consumer<Song> onSong) {
        Dialog dialog = new SongHistoryDialog(activity, onSong).dialog;
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(
                    new ColorDrawable(Color.TRANSPARENT));
            android.util.DisplayMetrics screen =
                    activity.getResources().getDisplayMetrics();
            window.setLayout((int) (screen.widthPixels * 0.92),
                    (int) (screen.heightPixels * 0.8));
        }
        return dialog;
    }

    private void refresh() {
        entries = SongHistory.all(activity);
        rows.notifyDataSetChanged();
        empty.setVisibility(entries.isEmpty()
                ? View.VISIBLE : View.GONE);
        clear.setVisibility(entries.isEmpty()
                ? View.GONE : View.VISIBLE);
    }

    private void confirmClear() {
        new AlertDialog.Builder(activity)
                .setTitle(R.string.identify_history_clear_title)
                .setPositiveButton(R.string.delete, (d, w) -> {
                    SongHistory.clear(activity);
                    refresh();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return entries.size(); }
        @Override public Object getItem(int position) {
            return entries.get(position);
        }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View reused, ViewGroup parent) {
            View view = reused;
            if (view == null) {
                view = activity.getLayoutInflater().inflate(
                        R.layout.item_track, parent, false);
                View rounded = view.findViewById(R.id.track_cover);
                rounded.setBackgroundResource(
                        R.drawable.bg_identify_cover);
                rounded.setClipToOutline(true);
            }
            SongHistory.Entry entry = entries.get(position);
            Song song = entry.song;
            ((TextView) view.findViewById(R.id.track_title))
                    .setText(song.title);
            String when = DateUtils.formatDateTime(activity, entry.when,
                    DateUtils.FORMAT_SHOW_DATE
                            | DateUtils.FORMAT_SHOW_TIME
                            | DateUtils.FORMAT_ABBREV_MONTH);
            ((TextView) view.findViewById(R.id.track_detail))
                    .setText(song.artist.isEmpty() ? when
                            : song.artist + " · " + when);
            ImageView cover = view.findViewById(R.id.track_cover);
            cover.setTag(null);
            cover.setImageResource(R.drawable.music_cover_empty);
            ThumbLoader.load(cover, song.cover, null,
                    cover.getLayoutParams().width);
            ImageButton remove = view.findViewById(R.id.track_menu);
            remove.setImageResource(R.drawable.ic_close);
            remove.setContentDescription(activity.getString(
                    R.string.identify_history_remove, song.title));
            remove.setOnClickListener(v -> {
                SongHistory.remove(activity, song);
                refresh();
            });
            return view;
        }
    }
}
