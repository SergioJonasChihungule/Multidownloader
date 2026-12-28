package com.sergio.multidownload.ui.video;

import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ImageButton;
import android.widget.PopupMenu;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.ui.MainActivity;
import com.sergio.multidownload.ui.music.MusicTabs;
import com.sergio.multidownload.video.Video;
import com.sergio.multidownload.video.VideoLibrary;
import com.sergio.multidownload.video.VideoStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Aba Video: todos os videos do telemovel, os que ficaram a meio
 *  e as pastas, com procura, ordenacao e grelha ou lista. Os
 *  videos abrem no {@link VideoPlayerController}. */
public final class VideosController {
    private static final int ALL = 0;
    private static final int UNFINISHED = 1;
    private static final int FOLDERS = 2;

    private final MainActivity activity;
    private VideoStore store;
    private VideoActions actions;
    private VideoPlayerController player;
    private VideosAdapter adapter;
    private MusicTabs tabs;
    private View panel;
    private EditText filter;
    private TextView title;
    private GridView grid;
    private View empty;
    private TextView emptyText;
    private View access;
    private View back;
    private View sort;
    private ImageButton layout;
    private int tab;
    /** Caminho da pasta aberta, ou null. */
    private String folder;
    private int foldersPosition;
    /** Videos no ecra, pela ordem em que tocam. */
    private List<Video> shown = new ArrayList<>();

    public VideosController(MainActivity activity) {
        this.activity = activity;
    }

    public void bind() {
        store = new VideoStore(activity);
        actions = new VideoActions(activity);
        player = new VideoPlayerController(activity, store, actions,
                this::render);
        player.bind();
        panel = activity.findViewById(R.id.videos_panel);
        filter = activity.findViewById(R.id.videos_filter);
        title = activity.findViewById(R.id.videos_title);
        grid = activity.findViewById(R.id.videos_grid);
        empty = activity.findViewById(R.id.videos_empty);
        emptyText = activity.findViewById(R.id.videos_empty_text);
        access = activity.findViewById(R.id.videos_access);
        back = activity.findViewById(R.id.videos_back);
        sort = activity.findViewById(R.id.videos_sort);
        layout = activity.findViewById(R.id.videos_layout);
        adapter = new VideosAdapter(activity, new VideosAdapter.Host() {
            @Override public float progress(Video video) {
                return store.progress(video.path);
            }
            @Override public void onMenu(View anchor, Video video) {
                showMenu(anchor, video);
            }
        });
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((list, view, position, id) -> {
            VideosAdapter.Row row = adapter.getItem(position);
            if (row.folder == null) {
                player.open(shown, position);
                return;
            }
            foldersPosition = grid.getFirstVisiblePosition();
            folder = row.folder;
            render();
            grid.setSelection(0);
        });
        grid.setOnItemLongClickListener((list, view, position, id) -> {
            VideosAdapter.Row row = adapter.getItem(position);
            if (row.folder != null) return false;
            showMenu(view, row.videos.get(0));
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
        back.setOnClickListener(v -> closeInner());
        sort.setOnClickListener(this::showSort);
        layout.setOnClickListener(v -> {
            store.setGrid(!store.grid());
            render();
        });
        access.setOnClickListener(v ->
                activity.ensureStorageAccess(this::refresh));
        tabs = new MusicTabs(activity,
                activity.findViewById(R.id.videos_tabs_scroll),
                R.array.video_tabs, this::showTab);
        showTab(store.tab());
        // Rodar o ecra muda o numero de colunas.
        grid.addOnLayoutChangeListener(
                (v, l, t, r, b, ol, ot, or, ob) -> {
                    if (r - l != or - ol) v.post(this::render);
                });
    }

    // ------------------------------------------------------ ecra

    /** Desde o Android 15 a app desenha por baixo da barra de estado,
     *  que em alguns telemoveis e mais alta do que a margem. */
    public void setTopInset(int top) {
        panel.setPadding(panel.getPaddingLeft(),
                Math.max(activity.dp(24), top + activity.dp(8)),
                panel.getPaddingRight(), panel.getPaddingBottom());
    }

    public void show() {
        panel.setVisibility(View.VISIBLE);
        activity.bottomNav.bringToFront();
        activity.fab.setVisibility(View.GONE);
        activity.selectNav(4);
        refresh();
    }

    public void hidePanel() {
        player.close();
        panel.setVisibility(View.GONE);
    }

    public boolean isVisible() {
        return panel.getVisibility() == View.VISIBLE;
    }

    public boolean isPlayerVisible() { return player.isVisible(); }

    public void closePlayer() { player.close(); }

    /** Aberto fora desta aba (notificacao de video concluido). */
    public void play(List<Video> videos, int index) {
        player.open(videos, index);
    }

    public void playFromOutside(Video video) {
        player.openFromOutside(video);
    }

    /** Voltar: leitor, procura, pasta aberta e so depois a aba. */
    public boolean onBack() {
        if (player.isVisible()) {
            player.onBack();
            return true;
        }
        return isVisible() && closeInner();
    }

    private boolean closeInner() {
        if (filter.length() > 0) {
            filter.setText("");
            return true;
        }
        if (folder == null) return false;
        folder = null;
        render();
        grid.setSelection(foldersPosition);
        return true;
    }

    private void showTab(int next) {
        tab = next;
        folder = null;
        store.setTab(next);
        tabs.select(next);
        if (filter.length() > 0) {
            filter.setText("");
        } else {
            render();
        }
        grid.setSelection(0);
    }

    /** Reler o telemovel: ha videos novos ou apagados. */
    private void refresh() {
        render();
        if (!StoragePaths.hasAccess()) return;
        VideoLibrary.refresh(activity, changed -> {
            if (changed) render();
        });
    }

    private void render() {
        String query = filter.getText().toString().trim();
        boolean groups = tab == FOLDERS && folder == null
                && query.isEmpty();
        List<VideosAdapter.Row> rows = new ArrayList<>();
        shown = groups ? new ArrayList<>() : videos();
        if (!query.isEmpty()) shown = VideoLibrary.filter(shown, query);
        if (groups) {
            for (Map.Entry<String, List<Video>> one : VideoLibrary
                    .folders(VideoLibrary.sorted(VideoLibrary.videos(),
                            VideoLibrary.SORT_ADDED)).entrySet()) {
                rows.add(new VideosAdapter.Row(one.getKey(),
                        one.getValue()));
            }
        } else {
            for (Video video : shown) {
                rows.add(new VideosAdapter.Row(null,
                        Collections.singletonList(video)));
            }
        }
        boolean tiles = store.grid() && !groups;
        grid.setNumColumns(tiles ? Math.max(2, activity.getResources()
                .getConfiguration().screenWidthDp / 200) : 1);
        adapter.show(rows, tiles);
        back.setVisibility(folder != null ? View.VISIBLE : View.GONE);
        // «Por acabar» tem ordem propria: o ultimo visto primeiro.
        sort.setVisibility(groups || tab == UNFINISHED
                ? View.GONE : View.VISIBLE);
        layout.setVisibility(groups ? View.GONE : View.VISIBLE);
        layout.setImageResource(tiles ? R.drawable.ic_menu
                : R.drawable.ic_grid);
        layout.setContentDescription(activity.getString(tiles
                ? R.string.video_as_list : R.string.video_as_grid));
        String count = activity.getResources().getQuantityString(
                groups ? R.plurals.video_folder_count
                        : R.plurals.video_count,
                rows.size(), rows.size());
        title.setText(folder == null ? count
                : VideoLibrary.nameOf(folder) + "\n" + count);
        renderEmpty(rows.isEmpty(), query);
    }

    private void renderEmpty(boolean none, String query) {
        boolean allowed = StoragePaths.hasAccess();
        empty.setVisibility(none ? View.VISIBLE : View.GONE);
        access.setVisibility(allowed ? View.GONE : View.VISIBLE);
        emptyText.setText(!allowed ? R.string.video_no_access
                : !VideoLibrary.isLoaded() ? R.string.video_loading
                : !query.isEmpty() ? R.string.video_no_match
                : tab == UNFINISHED ? R.string.video_empty_unfinished
                : R.string.video_empty);
    }

    private List<Video> videos() {
        List<Video> all = VideoLibrary.videos();
        if (tab == UNFINISHED) return store.unfinished(all);
        if (folder != null) {
            all = VideoLibrary.folders(all).getOrDefault(folder,
                    new ArrayList<>());
        }
        return VideoLibrary.sorted(all, store.sort());
    }

    private void showMenu(View anchor, Video video) {
        actions.showMenu(anchor, video,
                store.position(video.path) > 0, () -> {
                    store.forget(video.path);
                    // Em «Por acabar» o video sai da lista.
                    List<Video> list = shown;
                    player.open(list, list.indexOf(video));
                }, () -> {
                    store.forget(video.path);
                    refresh();
                });
    }

    private void showSort(View anchor) {
        PopupMenu popup = new PopupMenu(activity, anchor);
        String[] names = activity.getResources().getStringArray(
                R.array.video_sorts);
        for (int i = 0; i < names.length; i++) {
            popup.getMenu().add(1, i, i, names[i])
                    .setChecked(i == store.sort());
        }
        popup.getMenu().setGroupCheckable(1, true, true);
        popup.setOnMenuItemClickListener(item -> {
            store.setSort(item.getItemId());
            render();
            grid.setSelection(0);
            return true;
        });
        popup.show();
    }

    // -------------------------------------------------- Activity

    public void onStart() {
        // Autorizacao dada ou downloads feitos entretanto.
        if (isVisible()) refresh();
    }

    public void onPause() { player.onPause(); }

    public void onStop() { player.onStop(); }

    public void onFloatingModeChanged(boolean floating) {
        player.onFloatingModeChanged(floating);
    }

    public void release() { player.release(); }
}
