package com.sergio.multidownload.ui.music;

import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ImageButton;
import android.widget.PopupMenu;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.music.MusicLibrary;
import com.sergio.multidownload.music.MusicSettings;
import com.sergio.multidownload.music.MusicStore;
import com.sergio.multidownload.music.Track;
import com.sergio.multidownload.ui.MainActivity;
import com.sergio.multidownload.ui.MultiSelection;
import com.sergio.multidownload.ui.nav.BottomNavController;
import com.sergio.multidownload.utils.FormatUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Musicas do telemovel, por musica, lista, album, artista e
 *  pasta, com procura, ordenacao e reproducao de cada grupo. */
final class LibraryController {
    static final int SONGS = 0;
    static final int ONLINE = 1;
    static final int LISTS = 2;
    static final int ALBUMS = 3;
    static final int ARTISTS = 4;
    static final int FOLDERS = 5;
    private static final int AUTO_LIST_MAX = 100;
    private static final int FAST_SCROLL_MS = 1500;

    private final MainActivity activity;
    private final MusicPlayback playback;
    private final MusicStore store;
    private final MusicSettings settings;
    private final MusicActions actions;
    private final Runnable openPlayer;
    private final LibraryAdapter adapter;
    private MultiSelection selection;
    private View box;
    private EditText filter;
    private TextView title;
    private GridView grid;
    private View empty;
    private TextView emptyText;
    private View access;
    private ImageButton back;
    private ImageButton add;
    private ImageButton sort;
    private View shuffle;
    private View play;
    private int tab;
    /** Chave do grupo aberto; null = a lista de grupos. */
    private String open;
    private String openTitle = "";
    private long openList = -1;
    private int groupsPosition;
    /** Musicas no ecra, pela ordem em que tocam. */
    private List<Track> shown = new ArrayList<>();
    /** Biblioteca com que se desenhou o ecra. */
    private List<Track> rendered;

    LibraryController(MainActivity activity, MusicPlayback playback,
                      MusicStore store, MusicSettings settings,
                      MusicActions actions, Runnable openPlayer) {
        this.openPlayer = openPlayer;
        this.activity = activity;
        this.playback = playback;
        this.store = store;
        this.settings = settings;
        this.actions = actions;
        adapter = new LibraryAdapter(activity,
                new LibraryAdapter.Host() {
                    @Override public boolean isCurrent(Track track) {
                        return playback.isCurrent(track);
                    }
                    @Override public void onMenu(View anchor,
                            LibraryAdapter.Row row) {
                        showMenu(anchor, row);
                    }
                    @Override public boolean selecting() {
                        return selection.isActive();
                    }
                    @Override public boolean isSelected(Track track) {
                        return selection.contains(track.id);
                    }
                });
    }

    void bind() {
        box = activity.findViewById(R.id.library_box);
        filter = activity.findViewById(R.id.library_filter);
        title = activity.findViewById(R.id.library_title);
        grid = activity.findViewById(R.id.library_grid);
        empty = activity.findViewById(R.id.library_empty);
        emptyText = activity.findViewById(R.id.library_empty_text);
        access = activity.findViewById(R.id.library_access);
        back = activity.findViewById(R.id.library_back);
        add = activity.findViewById(R.id.library_add);
        sort = activity.findViewById(R.id.library_sort);
        shuffle = activity.findViewById(R.id.library_shuffle);
        play = activity.findViewById(R.id.library_play);
        selection = new MultiSelection(activity,
                activity.findViewById(R.id.library_header),
                activity.findViewById(R.id.library_selection),
                new MultiSelection.Host() {
                    @Override public List<String> selectable() {
                        List<String> ids = new ArrayList<>();
                        for (Track track : shown) ids.add(track.id);
                        return ids;
                    }
                    @Override public List<BottomNavController.Action>
                            actions() {
                        return selectionActions();
                    }
                    @Override public void onSelectionChanged() {
                        adapter.notifyDataSetChanged();
                    }
                });
        grid.setAdapter(adapter);
        // Parada, a barra de rolar depressa ficava por cima do ⋮ e
        // apanhava-lhe os toques: so existe enquanto se rola.
        Runnable hideBar = () -> grid.setFastScrollEnabled(false);
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(
                    AbsListView list, int state) {
                grid.removeCallbacks(hideBar);
                if (state == SCROLL_STATE_IDLE) {
                    grid.postDelayed(hideBar, FAST_SCROLL_MS);
                } else {
                    grid.setFastScrollEnabled(true);
                }
            }
            @Override public void onScroll(AbsListView list,
                    int first, int visible, int total) { }
        });
        grid.setOnItemClickListener((list, view, position, id) ->
                onRow(adapter.getItem(position), position));
        grid.setOnItemLongClickListener((list, view, position, id) -> {
            LibraryAdapter.Row row = adapter.getItem(position);
            if (row.track == null && row.listId < 0) return false;
            if (row.track != null) {
                selection.toggle(row.track.id);
            } else {
                showMenu(view, row);
            }
            return true;
        });
        filter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,
                    int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s,
                    int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                render();
                grid.setSelection(0);
            }
        });
        back.setOnClickListener(v -> onBack());
        add.setOnClickListener(v ->
                actions.createList(new ArrayList<>()));
        sort.setOnClickListener(this::showSort);
        shuffle.setOnClickListener(v -> playback.playShuffled(shown));
        play.setOnClickListener(v -> playback.play(shown, 0));
        access.setOnClickListener(v ->
                activity.ensureStorageAccess(this::refresh));
        // Listas/favoritas mudam por outros ecras e pela notificacao.
        store.addListener(storeChanged);
    }

    private final Runnable storeChanged = () -> {
        if (isShown() && tab == LISTS) render();
    };

    void release() { store.removeListener(storeChanged); }

    private boolean isShown() { return box != null && box.isShown(); }

    void setVisible(boolean visible) {
        box.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    void exitSelection() { selection.exit(); }

    void showTab(int next) {
        selection.exit();
        tab = next;
        open = null;
        openList = -1;
        if (filter.length() > 0) {
            filter.setText("");
        } else {
            render();
        }
        grid.setSelection(0);
    }

    /** Reler o telemovel: ha downloads novos ou apagados. */
    void refresh() {
        if (!StoragePaths.hasAccess()) {
            render();
            return;
        }
        renderNew();
        MusicLibrary.refresh(activity, this::renderNew);
    }

    private void renderNew() {
        if (isShown() && rendered != MusicLibrary.tracks()) render();
    }

    /** Fecha a procura ou o grupo aberto; false = nada a fechar. */
    boolean onBack() {
        if (selection.isActive()) {
            selection.exit();
            return true;
        }
        if (filter.length() > 0) {
            filter.setText("");
            return true;
        }
        if (open == null) return false;
        open = null;
        openList = -1;
        render();
        grid.setSelection(groupsPosition);
        return true;
    }

    void onPlaybackChanged() {
        if (isShown()) adapter.notifyDataSetChanged();
    }

    // ----------------------------------------------------- ecra

    private void render() {
        rendered = MusicLibrary.tracks();
        boolean allowed = StoragePaths.hasAccess();
        String query = filter.getText().toString().trim();
        boolean groups = tab != SONGS && open == null && query.isEmpty();
        List<LibraryAdapter.Row> rows = new ArrayList<>();
        shown = new ArrayList<>();
        if (groups) {
            rows = groupRows();
        } else {
            shown = songs();
            if (!query.isEmpty()) {
                shown = MusicLibrary.filter(shown, query);
            }
            for (Track track : shown) rows.add(rowOf(track));
        }
        boolean albums = groups && tab == ALBUMS;
        grid.setNumColumns(albums ? Math.max(2, activity.getResources()
                .getConfiguration().screenWidthDp / 180) : 1);
        adapter.show(rows, albums, sortedByTitle(groups));
        selection.retainVisible();
        boolean list = open != null;
        back.setVisibility(list ? View.VISIBLE : View.GONE);
        add.setVisibility(groups && tab == LISTS
                ? View.VISIBLE : View.GONE);
        sort.setVisibility(!groups && !ownOrder()
                ? View.VISIBLE : View.GONE);
        int buttons = shown.isEmpty() ? View.GONE : View.VISIBLE;
        shuffle.setVisibility(buttons);
        play.setVisibility(buttons);
        String count = activity.getResources().getQuantityString(
                R.plurals.music_count, shown.size(), shown.size());
        title.setText(groups ? activity.getResources().getStringArray(
                R.array.music_tabs)[tab]
                : list ? openTitle + "\n" + count : count);
        renderEmpty(rows.isEmpty(), allowed, query);
    }

    private void renderEmpty(boolean none, boolean allowed,
                             String query) {
        empty.setVisibility(none ? View.VISIBLE : View.GONE);
        access.setVisibility(allowed ? View.GONE : View.VISIBLE);
        if (!none) return;
        emptyText.setText(!allowed ? R.string.music_no_access
                : !MusicLibrary.isLoaded() ? R.string.music_loading
                : !query.isEmpty() ? R.string.music_no_match
                : tab == LISTS ? R.string.music_empty_list
                : R.string.music_empty);
    }

    private LibraryAdapter.Row rowOf(Track track) {
        String detail = actions.artistOf(track);
        if (track.durationMs > 0) {
            detail += " · " + FormatUtils.formatDuration(
                    track.durationMs / 1000);
        }
        return new LibraryAdapter.Row(track.id, track.title, detail, track,
                track, null, openList);
    }

    /** Listas automaticas e do utilizador tem ordem propria. */
    private boolean ownOrder() { return tab == LISTS && open != null; }

    private boolean sortedByTitle(boolean groups) {
        return groups ? tab != LISTS
                : !ownOrder() && settings.sort()
                        == MusicLibrary.SORT_TITLE;
    }

    /** Musicas do sitio atual (grupo aberto ou tudo). */
    private List<Track> songs() {
        if (open != null) {
            for (LibraryAdapter.Row row : groupRows()) {
                if (row.key.equals(open)) {
                    openTitle = row.title;
                    return ownOrder() ? row.tracks
                            : MusicLibrary.sorted(row.tracks,
                                    settings.sort());
                }
            }
            return new ArrayList<>();
        }
        return MusicLibrary.sorted(MusicLibrary.tracks(),
                settings.sort());
    }

    private List<LibraryAdapter.Row> groupRows() {
        List<LibraryAdapter.Row> rows = new ArrayList<>();
        List<Track> all = MusicLibrary.tracks();
        if (tab == LISTS) {
            rows.add(listRow(activity.getString(
                    R.string.music_list_favourites),
                    store.favourites(), -1));
            List<Track> added = MusicLibrary.sorted(all,
                    MusicLibrary.SORT_ADDED);
            rows.add(listRow(activity.getString(
                    R.string.music_list_added), added.subList(0,
                    Math.min(AUTO_LIST_MAX, added.size())), -2));
            rows.add(listRow(activity.getString(
                    R.string.music_list_most),
                    store.mostPlayed(AUTO_LIST_MAX), -3));
            rows.add(listRow(activity.getString(
                    R.string.music_list_last),
                    store.lastPlayed(AUTO_LIST_MAX), -4));
            for (MusicStore.Playlist list : store.playlists()) {
                rows.add(listRow(list.name, list.tracks, list.id));
            }
            return rows;
        }
        Map<String, List<Track>> groups = MusicLibrary.group(all,
                tab == ALBUMS ? track -> track.album
                        : tab == ARTISTS ? track -> track.artist
                        : Track::folder);
        for (Map.Entry<String, List<Track>> group : groups.entrySet()) {
            String name = group.getKey();
            List<Track> tracks = group.getValue();
            String detail = count(tracks);
            if (tab == ALBUMS && !name.isEmpty()) {
                detail = actions.artistOf(tracks.get(0)) + " · "
                        + detail;
            }
            if (tab == FOLDERS) {
                // Duas pastas podem ter o mesmo nome.
                detail += " · " + name;
                name = name.substring(name.lastIndexOf('/') + 1);
            } else if (name.isEmpty()) {
                name = activity.getString(tab == ALBUMS
                        ? R.string.music_unknown_album
                        : R.string.music_unknown_artist);
            }
            rows.add(new LibraryAdapter.Row(group.getKey(), name,
                    detail, tracks.get(0), null, tracks, -1));
        }
        return rows;
    }

    private LibraryAdapter.Row listRow(String name, List<Track> saved,
                                       long id) {
        List<Track> tracks = new ArrayList<>();
        for (Track track : saved) {
            // Ficheiro apagado noutra app: nao aparece.
            if (MusicLibrary.isPresent(track)) {
                tracks.add(MusicLibrary.known(track));
            }
        }
        return new LibraryAdapter.Row("lista:" + id, name,
                count(tracks),
                tracks.isEmpty() ? null : tracks.get(0), null,
                tracks, id);
    }

    private String count(List<Track> tracks) {
        return activity.getResources().getQuantityString(
                R.plurals.music_count, tracks.size(), tracks.size());
    }

    // --------------------------------------------------- toques

    private void onRow(LibraryAdapter.Row row, int position) {
        if (row.track == null) {
            groupsPosition = grid.getFirstVisiblePosition();
            open = row.key;
            openList = row.listId;
            render();
            grid.setSelection(0);
        } else if (selection.isActive()) {
            selection.toggle(row.track.id);
        } else if (playback.isCurrent(row.track)) {
            openPlayer.run();
        } else {
            playback.play(shown, position);
        }
    }

    private void showMenu(View anchor, LibraryAdapter.Row row) {
        MusicStore.Playlist list = store.playlist(row.listId);
        if (row.track != null) {
            actions.showMenu(anchor, row.track, list,
                    () -> selection.toggle(row.track.id));
        } else if (list != null) {
            actions.showListMenu(anchor, list);
        }
    }

    /** As escolhidas, pela ordem do ecra. */
    private List<Track> selected() {
        List<Track> tracks = new ArrayList<>();
        for (Track track : shown) {
            if (selection.contains(track.id)) tracks.add(track);
        }
        return tracks;
    }

    private List<BottomNavController.Action> selectionActions() {
        List<BottomNavController.Action> found = new ArrayList<>();
        boolean files = false;
        for (Track track : selected()) files |= !track.isOnline();
        if (files) {
            found.add(new BottomNavController.Action(
                    R.string.nav_selection_delete, R.string.menu_delete,
                    R.drawable.ic_delete, R.color.error,
                    () -> actions.confirmDelete(selected(),
                            selection::exit)));
        }
        if (store.playlist(openList) != null) {
            found.add(new BottomNavController.Action(
                    R.string.nav_selection_take_out,
                    R.string.music_remove_from_list,
                    R.drawable.ic_remove, R.color.nav_unselected, () -> {
                        List<Track> tracks = selected();
                        selection.exit();
                        store.remove(openList, tracks);
                    }));
        }
        found.add(new BottomNavController.Action(
                R.string.nav_selection_share, R.string.menu_share,
                R.drawable.ic_share, R.color.nav_unselected, () -> {
                    actions.share(selected());
                    selection.exit();
                }));
        found.add(new BottomNavController.Action(
                R.string.nav_selection_list, R.string.music_add_to_list,
                R.drawable.ic_add, R.color.nav_unselected,
                () -> actions.addToList(selected(), selection::exit)));
        found.add(new BottomNavController.Action(
                R.string.nav_selection_play, R.string.menu_play,
                R.drawable.ic_play, R.color.nav_selected, () -> {
                    List<Track> tracks = selected();
                    selection.exit();
                    playback.play(tracks, 0);
                }));
        return found;
    }

    private void showSort(View anchor) {
        PopupMenu popup = new PopupMenu(activity, anchor);
        String[] names = activity.getResources().getStringArray(
                R.array.music_sorts);
        for (int i = 0; i < names.length; i++) {
            popup.getMenu().add(1, i, i, names[i])
                    .setChecked(i == settings.sort());
        }
        popup.getMenu().setGroupCheckable(1, true, true);
        popup.setOnMenuItemClickListener(item -> {
            settings.setSort(item.getItemId());
            render();
            grid.setSelection(0);
            return true;
        });
        popup.show();
    }
}
