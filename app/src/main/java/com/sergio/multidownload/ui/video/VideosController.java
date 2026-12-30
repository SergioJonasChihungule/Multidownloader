package com.sergio.multidownload.ui.video;

import android.content.res.Configuration;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.PopupMenu;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.ui.MainActivity;
import com.sergio.multidownload.ui.MultiSelection;
import com.sergio.multidownload.ui.music.MusicTabs;
import com.sergio.multidownload.ui.nav.BottomNavController;
import com.sergio.multidownload.video.Video;
import com.sergio.multidownload.video.VideoLibrary;
import com.sergio.multidownload.video.VideoStore;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Aba Video: todos os videos do telemovel, os que ficaram a meio
 *  e as pastas, com procura, ordenacao e grelha ou lista. Os
 *  videos abrem no {@link VideoPlayerController}. */
public final class VideosController {
    private static final int ALL = 0;
    private static final int UNFINISHED = 1;
    private static final int FOLDERS = 2;
    private static final int MAX_COLUMNS = 7;

    private final MainActivity activity;
    private VideoStore store;
    private VideoActions actions;
    private VideoPlayerController player;
    private VideosAdapter adapter;
    private MultiSelection selection;
    private MusicTabs tabs;
    private View panel;
    private EditText filter;
    private TextView title;
    private PinchGridView grid;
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
    /** Biblioteca com que se desenhou o ecra. */
    private List<Video> rendered;

    public VideosController(MainActivity activity) {
        this.activity = activity;
    }

    public void bind() {
        store = new VideoStore(activity);
        actions = new VideoActions(activity);
        player = new VideoPlayerController(activity, store, actions,
                this::onPlayerClosed);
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
            @Override public boolean selecting() {
                return selection.isActive();
            }
            @Override public boolean isSelected(Video video) {
                return selection.contains(video.path);
            }
            @Override public boolean isLast(Video video) {
                return video.path.equals(store.last());
            }
        });
        selection = new MultiSelection(activity,
                activity.findViewById(R.id.videos_header),
                activity.findViewById(R.id.videos_selection),
                new MultiSelection.Host() {
                    @Override public List<String> selectable() {
                        List<String> paths = new ArrayList<>();
                        for (Video video : shown) paths.add(video.path);
                        return paths;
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
        grid.setOnItemClickListener((list, view, position, id) -> {
            VideosAdapter.Row row = adapter.getItem(position);
            if (selection.isActive()) {
                selection.toggle(row.videos.get(0).path);
                return;
            }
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
            selection.toggle(row.videos.get(0).path);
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
            int first = grid.getFirstVisiblePosition();
            int center = grid.centerOf(first);
            store.setGrid(!store.grid());
            arrange();
            grid.place(first, center);
        });
        grid.setPinchListener(this::onPinch);
        access.setOnClickListener(v ->
                activity.ensureStorageAccess(this::refresh));
        tabs = new MusicTabs(activity,
                activity.findViewById(R.id.videos_tabs_scroll),
                R.array.video_tabs, this::showTab);
        showTab(store.tab());
        // Rodar o ecra pode mudar o numero de colunas.
        grid.addOnLayoutChangeListener(
                (v, l, t, r, b, ol, ot, or, ob) -> {
                    if (r - l != or - ol) v.post(this::onWidthChanged);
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
        selection.exit();
        player.close();
        player.forgetSettings();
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
        if (!isVisible()) return false;
        if (selection.isActive()) {
            selection.exit();
            return true;
        }
        return closeInner();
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
        selection.exit();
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
        VideoLibrary.refresh(activity, () -> {
            if (isVisible() && rendered != VideoLibrary.videos()) {
                render();
            }
        });
    }

    private void render() {
        rendered = VideoLibrary.videos();
        String query = filter.getText().toString().trim();
        boolean groups = showsFolders();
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
        adapter.show(rows);
        arrange();
        selection.retainVisible();
        back.setVisibility(folder != null ? View.VISIBLE : View.GONE);
        // «Por acabar» tem ordem propria: o ultimo visto primeiro.
        sort.setVisibility(groups || tab == UNFINISHED
                ? View.GONE : View.VISIBLE);
        String count = activity.getResources().getQuantityString(
                groups ? R.plurals.video_folder_count
                        : R.plurals.video_count,
                rows.size(), rows.size());
        title.setText(folder == null ? count
                : VideoLibrary.nameOf(folder) + "\n" + count);
        renderEmpty(rows.isEmpty(), query);
    }

    // -------------------------------------------------- colunas

    /** As pastas aparecem sempre em lista. */
    private boolean showsFolders() {
        return tab == FOLDERS && folder == null && filter.getText()
                .toString().trim().isEmpty();
    }

    private void arrange() {
        boolean groups = showsFolders();
        boolean tiles = store.grid() && !groups;
        adapter.setColumns(tiles ? columns() : 0);
        grid.setNumColumns(tiles ? columns() : 1);
        layout.setVisibility(groups ? View.GONE : View.VISIBLE);
        layout.setImageResource(tiles ? R.drawable.ic_menu
                : R.drawable.ic_grid);
        layout.setContentDescription(activity.getString(tiles
                ? R.string.video_as_list : R.string.video_as_grid));
    }

    private int columns() {
        int chosen = store.columns(landscape());
        return chosen > 0 ? chosen : Math.min(MAX_COLUMNS, Math.max(2,
                activity.getResources().getConfiguration()
                        .screenWidthDp / 200));
    }

    private boolean landscape() {
        return activity.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
    }

    private void onPinch(int steps, int position, int centerY) {
        if (showsFolders()) return;
        // A lista conta como uma coluna.
        int now = store.grid() ? columns() : 1;
        int next = Math.max(1, Math.min(MAX_COLUMNS, now + steps));
        if (store.grid() && next == now) return;
        store.setColumns(landscape(), next);
        store.setGrid(true);
        grid.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        arrange();
        grid.place(position, centerY);
    }

    private void onWidthChanged() {
        // Ao sair do leitor deitado, o video visto nao se perde.
        int last = lastPosition();
        int kept = grid.holds(last) ? last
                : grid.getFirstVisiblePosition();
        int center = grid.centerOf(kept);
        arrange();
        grid.place(kept, center);
    }

    // ----------------------------------------------- ultimo visto

    /** Onde esta na lista o ultimo video visto, ou -1. */
    private int lastPosition() {
        String last = store.last();
        for (int i = 0; i < shown.size(); i++) {
            if (shown.get(i).path.equals(last)) return i;
        }
        return -1;
    }

    /** O leitor pode ter passado a videos que nao estavam a vista. */
    private void onPlayerClosed() {
        // Aberto fora desta aba (Recentes, notificacao, outra app):
        // nao ha lista a que voltar, os ajustes acabam aqui.
        if (!isVisible()) player.forgetSettings();
        render();
        int last = lastPosition();
        if (last >= 0 && !grid.shows(last)) {
            grid.place(last, grid.getHeight() / 2);
        }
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
                store.position(video.path) > 0,
                () -> selection.toggle(video.path), () -> {
                    store.forget(video.path);
                    // Em «Por acabar» o video sai da lista.
                    List<Video> list = shown;
                    player.open(list, list.indexOf(video));
                }, this::onDeleted);
    }

    private void onDeleted(Set<String> paths) {
        for (String path : paths) store.forget(path);
        selection.exit();
        refresh();
    }

    /** Os escolhidos, pela ordem do ecra. */
    private List<Video> selected() {
        List<Video> videos = new ArrayList<>();
        for (Video video : shown) {
            if (selection.contains(video.path)) videos.add(video);
        }
        return videos;
    }

    private List<BottomNavController.Action> selectionActions() {
        return Arrays.asList(
                new BottomNavController.Action(
                        R.string.nav_selection_delete,
                        R.string.menu_delete, R.drawable.ic_delete,
                        R.color.error, () -> actions.confirmDelete(
                                selected(), this::onDeleted)),
                new BottomNavController.Action(
                        R.string.nav_selection_share,
                        R.string.menu_share, R.drawable.ic_share,
                        R.color.nav_unselected, () -> {
                            actions.share(selected());
                            selection.exit();
                        }),
                new BottomNavController.Action(
                        R.string.nav_selection_play,
                        R.string.menu_play, R.drawable.ic_play,
                        R.color.nav_selected, () -> {
                            List<Video> videos = selected();
                            selection.exit();
                            player.open(videos, 0);
                        }));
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
