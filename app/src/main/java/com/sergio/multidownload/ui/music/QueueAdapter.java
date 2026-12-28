package com.sergio.multidownload.ui.music;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.music.Covers;
import com.sergio.multidownload.music.Track;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/** Fila de reproducao, pela ordem em que vai tocar. */
final class QueueAdapter extends BaseAdapter {
    private final Activity activity;
    private final DragListView list;
    private final IntConsumer onRemove;
    private final float density;
    private List<Track> tracks = new ArrayList<>();
    private int current = -1;

    QueueAdapter(Activity activity, DragListView list,
                 IntConsumer onRemove) {
        this.activity = activity;
        this.list = list;
        this.onRemove = onRemove;
        density = activity.getResources().getDisplayMetrics().density;
    }

    void show(List<Track> tracks, int current) {
        this.tracks = tracks;
        this.current = current;
        notifyDataSetChanged();
    }

    /** Troca so no ecra, enquanto se arrasta. */
    void swap(int from, int to) {
        tracks.add(to, tracks.remove(from));
        if (current == from) {
            current = to;
        } else if (from < current && to >= current) {
            current--;
        } else if (from > current && to <= current) {
            current++;
        }
        notifyDataSetChanged();
    }

    @Override public int getCount() { return tracks.size(); }
    @Override public Track getItem(int position) { return tracks.get(position); }
    @Override public long getItemId(int position) { return position; }

    @Override
    public View getView(int position, View reused, ViewGroup parent) {
        View view = reused;
        if (view == null) {
            view = activity.getLayoutInflater().inflate(
                    R.layout.item_queue, parent, false);
            LibraryAdapter.round(view.findViewById(R.id.track_cover),
                    8 * density);
        }
        Track track = tracks.get(position);
        boolean playing = position == current;
        TextView title = view.findViewById(R.id.track_title);
        TextView detail = view.findViewById(R.id.track_detail);
        title.setText(track.title);
        detail.setText(track.artist.isEmpty() ? activity.getString(
                R.string.music_unknown_artist) : track.artist);
        title.setTextColor(activity.getColor(playing
                ? R.color.music_playing : R.color.text_primary));
        detail.setTextColor(activity.getColor(playing
                ? R.color.music_playing : R.color.text_secondary));
        Covers.into(view.findViewById(R.id.track_cover), track,
                Math.round(48 * density));
        View remove = view.findViewById(R.id.queue_remove);
        // A que esta a tocar para-se no botao, nao se retira.
        remove.setVisibility(playing ? View.INVISIBLE : View.VISIBLE);
        remove.setOnClickListener(v -> onRemove.accept(position));
        view.setBackgroundColor(position == list.draggedPosition()
                ? activity.getColor(R.color.music_track) : 0);
        return view;
    }
}
