package com.sergio.multidownload.ui.music;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.SectionIndexer;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.music.Covers;
import com.sergio.multidownload.music.Track;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Linhas da biblioteca: musicas ou grupos (album, artista,
 *  pasta, lista), com a letra do sitio ao rolar depressa. */
final class LibraryAdapter extends BaseAdapter
        implements SectionIndexer {

    static final class Row {
        /** Identifica o grupo mesmo que o nome se repita. */
        final String key;
        final String title;
        final String detail;
        final Track cover;
        /** null quando a linha e um grupo. */
        final Track track;
        /** Musicas do grupo. */
        final List<Track> tracks;
        /** Lista do utilizador, ou -1. */
        final long listId;

        Row(String key, String title, String detail, Track cover,
            Track track, List<Track> tracks, long listId) {
            this.key = key;
            this.title = title;
            this.detail = detail;
            this.cover = cover;
            this.track = track;
            this.tracks = tracks;
            this.listId = listId;
        }
    }

    interface Host {
        boolean isCurrent(Track track);
        void onMenu(View anchor, Row row);
        boolean selecting();
        boolean isSelected(Track track);
    }

    private final Activity activity;
    private final Host host;
    private final float density;
    private final List<Row> rows = new ArrayList<>();
    private boolean grid;
    private boolean lettered;
    private String[] letters = new String[0];
    private int[] letterStart = new int[0];

    LibraryAdapter(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
        density = activity.getResources().getDisplayMetrics().density;
    }

    /** lettered: as linhas estao por ordem alfabetica. */
    void show(List<Row> next, boolean grid, boolean lettered) {
        rows.clear();
        rows.addAll(next);
        this.grid = grid;
        this.lettered = lettered;
        indexLetters();
        notifyDataSetChanged();
    }

    private void indexLetters() {
        List<String> found = new ArrayList<>();
        List<Integer> starts = new ArrayList<>();
        for (int i = 0; lettered && i < rows.size(); i++) {
            String title = rows.get(i).title;
            String letter = title.isEmpty() ? "#"
                    : java.text.Normalizer.normalize(
                            title.substring(0, 1),
                            java.text.Normalizer.Form.NFD)
                    .substring(0, 1).toUpperCase(Locale.ROOT);
            if (!Character.isLetter(letter.charAt(0))) letter = "#";
            if (found.isEmpty()
                    || !found.get(found.size() - 1).equals(letter)) {
                found.add(letter);
                starts.add(i);
            }
        }
        letters = found.toArray(new String[0]);
        letterStart = new int[starts.size()];
        for (int i = 0; i < letterStart.length; i++) {
            letterStart[i] = starts.get(i);
        }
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
                    ? R.layout.item_album : R.layout.item_track,
                    parent, false);
            round(view.findViewById(R.id.track_cover),
                    (grid ? 14 : 10) * density);
        }
        Row row = rows.get(position);
        TextView title = view.findViewById(R.id.track_title);
        TextView detail = view.findViewById(R.id.track_detail);
        title.setText(row.title);
        detail.setText(row.detail);
        boolean current = row.track != null
                && host.isCurrent(row.track);
        title.setTextColor(activity.getColor(current
                ? R.color.music_playing : R.color.text_primary));
        detail.setTextColor(activity.getColor(current
                ? R.color.music_playing : R.color.text_secondary));
        ImageView cover = view.findViewById(R.id.track_cover);
        Covers.into(cover, row.cover,
                Math.round((grid ? 180 : 48) * density));
        View menu = view.findViewById(R.id.track_menu);
        if (menu != null) {
            // Albuns, artistas e pastas nao tem opcoes proprias.
            boolean has = row.track != null || row.listId >= 0;
            boolean selecting = row.track != null && host.selecting();
            menu.setVisibility(!has ? View.GONE
                    : selecting ? View.INVISIBLE : View.VISIBLE);
            menu.setOnClickListener(v -> host.onMenu(v, row));
            CheckBox check = view.findViewById(R.id.track_check);
            check.setVisibility(selecting ? View.VISIBLE : View.GONE);
            check.setChecked(selecting && host.isSelected(row.track));
        }
        return view;
    }

    static void round(View view, float radius) {
        view.setClipToOutline(true);
        view.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v,
                                   android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(),
                        v.getHeight(), radius);
            }
        });
    }

    @Override public Object[] getSections() { return letters; }

    @Override
    public int getPositionForSection(int section) {
        if (letterStart.length == 0) return 0;
        return letterStart[Math.max(0, Math.min(section,
                letterStart.length - 1))];
    }

    @Override
    public int getSectionForPosition(int position) {
        int section = 0;
        while (section + 1 < letterStart.length
                && letterStart[section + 1] <= position) section++;
        return section;
    }
}
