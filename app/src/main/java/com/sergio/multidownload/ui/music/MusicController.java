package com.sergio.multidownload.ui.music;

import android.os.Handler;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.music.MusicSettings;
import com.sergio.multidownload.music.MusicStore;
import com.sergio.multidownload.music.StreamCache;
import com.sergio.multidownload.music.Track;
import com.sergio.multidownload.ui.MainActivity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Ecra de Musica: biblioteca do telemovel (LibraryController),
 *  pesquisa online (MusicSearch/MusicRowBinder) e reprodutor
 *  (MiniPlayer e NowPlayingController sobre o MusicPlayback). */
public final class MusicController {
    private static final long TICK_MS = 250;
    private static final int PREFETCH = 10;

    private final MainActivity activity;
    public View musicPanel;

    private final MusicSkeleton skeleton;
    private final MusicRowBinder binder;
    private final MusicSearch search;
    private MusicSettings settings;
    private MusicStore store;
    private MusicPlayback playback;
    private LibraryController library;
    private MusicActions actions;
    private MusicTabs tabs;
    private MiniPlayer mini;
    private NowPlayingController nowPlaying;
    private View homePanel;
    private int tab;
    private int navHeight;
    private int homePadding;
    private int recentsPadding;
    private String shownId = "";
    private boolean shownPlaying;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            refreshMini();
            if (mini.isVisible()) mini.updateProgress();
            nowPlaying.updateProgress();
            activity.uiHandler.postDelayed(this, TICK_MS);
        }
    };
    private final Runnable favouriteChanged = () -> {
        if (nowPlaying.isVisible()) nowPlaying.updateHeart();
    };

    public MusicController(MainActivity activity) {
        this.activity = activity;
        skeleton = new MusicSkeleton(activity);
        binder = new MusicRowBinder(activity,
                new MusicRowBinder.Host() {
                    @Override public void toggleMusic(Track track) {
                        if (playback.isCurrent(track)) {
                            playback.toggle();
                        } else {
                            List<Track> results = binder.tracks();
                            playback.play(results,
                                    results.indexOf(track));
                        }
                    }
                    @Override public boolean isCurrent(Track track) {
                        return playback.isCurrent(track);
                    }
                    @Override public boolean isPlaying() {
                        return playback.isPlaying();
                    }
                    @Override public boolean ensureStorageAccess(
                            Runnable proceed) {
                        return activity.ensureStorageAccess(proceed);
                    }
                    @Override public void toast(String text) {
                        activity.toast(text);
                    }
                    @Override public Handler uiHandler() {
                        return activity.uiHandler;
                    }
                    @Override public int skeletonInsertIndex() {
                        return skeleton.skeletonInsertIndex();
                    }
                    @Override public void showSkeleton(
                            int count, boolean replace) {
                        skeleton.showSkeleton(count, replace);
                    }
                    @Override public boolean isLoading() {
                        return search.isLoading();
                    }
                    @Override public boolean markSeen(String id) {
                        return search.markSeen(id);
                    }
                });
        search = new MusicSearch(activity,
                new MusicSearch.Host() {
                    @Override public void toast(String text) {
                        activity.toast(text);
                    }
                    @Override public Handler uiHandler() {
                        return activity.uiHandler;
                    }
                    @Override public void showSkeleton(
                            int count, boolean replace) {
                        skeleton.showSkeleton(count, replace);
                    }
                    @Override public void clearSkeletons() {
                        skeleton.clearSkeletons();
                    }
                    @Override public int skeletonInsertIndex() {
                        return skeleton.skeletonInsertIndex();
                    }
                    @Override public void appendEntry(
                            org.json.JSONObject entry) {
                        binder.append(entry);
                    }
                    @Override public void prefetchStreams(
                            org.json.JSONArray entries) {
                        List<String> ids = new ArrayList<>();
                        for (int i = 0; i < Math.min(PREFETCH,
                                entries.length()); i++) {
                            ids.add(entries.optJSONObject(i)
                                    .optString("id"));
                        }
                        StreamCache.prefetch(activity, ids);
                    }
                    @Override public boolean cardsEmpty() {
                        return binder.cardsEmpty();
                    }
                    @Override public void clearCards() {
                        binder.clearCards();
                    }
                });
    }

    public void bind() {
        musicPanel = activity.findViewById(R.id.music_panel);
        homePanel = activity.findViewById(R.id.home_panel);
        homePadding = homePanel.getPaddingBottom();
        recentsPadding = activity.findViewById(R.id.recents_panel)
                .getPaddingBottom();
        bindOnline();
        settings = new MusicSettings(activity);
        store = MusicStore.get(activity);
        playback = new MusicPlayback(activity, settings,
                new MusicPlayback.Listener() {
                    @Override public void onPlaybackChanged() {
                        MusicController.this.onPlaybackChanged();
                    }
                    @Override public void onPlaybackFailed(
                            Track track) {
                        if (track != null) {
                            activity.toast(activity.getString(
                                    R.string.music_failed,
                                    track.title));
                        }
                    }
                });
        actions = new MusicActions(activity, playback, store, () -> {
            library.refresh();
            // So a capa mudou: a lista e a mesma.
            library.onPlaybackChanged();
        });
        library = new LibraryController(activity, playback, store,
                settings, actions, this::openPlayer);
        library.bind();
        mini = new MiniPlayer(activity, playback, this::openPlayer);
        nowPlaying = new NowPlayingController(activity, playback,
                store, settings, actions, this::refreshMini);
        store.addListener(favouriteChanged);
        tabs = new MusicTabs(activity,
                activity.findViewById(R.id.music_tabs_scroll),
                R.array.music_tabs, this::showTab);
        showTab(settings.tab());
        // A altura da barra muda com o inset do sistema.
        activity.bottomNav.addOnLayoutChangeListener(
                (v, l, t, r, b, ol, ot, or, ob) -> {
                    if (b - t == navHeight) return;
                    navHeight = b - t;
                    v.post(this::applyPaddings);
                });
        playback.restore();
    }

    private void bindOnline() {
        LinearLayout musicResults =
                activity.findViewById(R.id.music_results);
        EditText musicInput = activity.findViewById(R.id.music_input);
        TextView musicStatus =
                activity.findViewById(R.id.music_status);
        View musicProgress = activity.findViewById(R.id.music_progress);
        skeleton.bind(musicResults);
        binder.bind(musicResults);
        search.bind(musicInput, musicStatus, musicProgress,
                musicResults);
        activity.findViewById(R.id.music_search_button)
                .setOnClickListener(v -> search.searchMusic());
        musicInput.setOnEditorActionListener((v, actionId, event) -> {
            search.searchMusic();
            return true;
        });
    }

    private void showTab(int next) {
        tab = next;
        settings.setTab(next);
        tabs.select(next);
        boolean online = next == LibraryController.ONLINE;
        library.exitSelection();
        library.setVisible(!online);
        activity.findViewById(R.id.online_box).setVisibility(
                online ? View.VISIBLE : View.GONE);
        if (!online) library.showTab(next);
    }

    private void onPlaybackChanged() {
        Track track = playback.current();
        refreshMini();
        mini.update(track);
        nowPlaying.update();
        String id = track == null ? "" : track.id;
        boolean playing = playback.isPlaying();
        if (id.equals(shownId) && playing == shownPlaying) return;
        shownId = id;
        shownPlaying = playing;
        library.onPlaybackChanged();
        binder.refreshRows();
    }

    // ------------------------------------------------ mini leitor

    /** Barra visivel onde nao tapa outro leitor nem o navegador. */
    public void refreshMini() {
        if (mini == null) return;
        boolean show = playback.current() != null
                && activity.selectedNav() != 1
                && !nowPlaying.isVisible()
                && !activity.cofre.isVisible()
                && !activity.cofre.isRecentPlayerVisible()
                && !activity.estados.isVisible();
        if (show == mini.isVisible()) return;
        mini.setVisible(show);
        applyPaddings();
    }

    /** O fim das listas nunca fica por baixo das barras. */
    private void applyPaddings() {
        int extra = mini.isVisible() ? mini.height() : 0;
        mini.setBottom(navHeight);
        padBottom(musicPanel, navHeight + extra);
        padBottom(activity.findViewById(R.id.videos_panel),
                navHeight + extra);
        padBottom(homePanel, homePadding + extra);
        padBottom(activity.findViewById(R.id.recents_panel),
                recentsPadding + extra);
    }

    private static void padBottom(View view, int bottom) {
        if (view.getPaddingBottom() == bottom) return;
        view.setPadding(view.getPaddingLeft(), view.getPaddingTop(),
                view.getPaddingRight(), bottom);
    }

    public void setInsets(int top, int bottom) {
        nowPlaying.setInsets(top, bottom);
    }

    // ------------------------------------------------------ ecra

    public void hidePanel() {
        if (musicPanel == null) return;
        library.exitSelection();
        musicPanel.setVisibility(View.GONE);
    }

    public void showMusic() {
        musicPanel.setVisibility(View.VISIBLE);
        if (activity.bottomNav != null) activity.bottomNav.bringToFront();
        if (activity.fab != null) activity.fab.setVisibility(View.GONE);
        activity.selectNav(2);
        library.refresh();
    }

    /** Voltar: reprodutor, depois grupo aberto da biblioteca. */
    public boolean onBack() {
        if (nowPlaying.isVisible()) {
            nowPlaying.onBack();
            return true;
        }
        return musicPanel.getVisibility() == View.VISIBLE
                && tab != LibraryController.ONLINE && library.onBack();
    }

    public void onStart() {
        activity.uiHandler.removeCallbacks(ticker);
        activity.uiHandler.post(ticker);
        // Autorizacao dada ou downloads feitos entretanto.
        if (musicPanel.getVisibility() == View.VISIBLE) library.refresh();
    }

    public void onStop() { activity.uiHandler.removeCallbacks(ticker); }

    // ------------------------------------------------ reproducao

    public void openPlayer() { nowPlaying.open(); }

    public boolean isPlayerVisible() { return nowPlaying.isVisible(); }

    public void closePlayer() { nowPlaying.close(); }

    /** Audios dos Recentes: tocam aqui, nao no leitor de video. */
    public void play(List<Track> tracks, int index) {
        playback.play(tracks, index);
        playback.whenReady(this::openPlayer);
    }

    public void playFromOutside(Track track) {
        playback.play(Collections.singletonList(track), 0);
        playback.whenReady(nowPlaying::openFromOutside);
    }

    /** So o som de um video, a partir do sitio onde ia. */
    public void playFrom(List<Track> tracks, int index,
                         long positionMs) {
        playback.play(tracks, index, positionMs);
        playback.whenReady(this::openPlayer);
    }

    /** Aberto pela notificacao do reprodutor. */
    public void openFromNotification() {
        playback.whenReady(this::openPlayer);
    }

    /** O leitor de video vai tocar: a musica espera. */
    public void pause() { playback.pause(); }

    public boolean isPlaying() { return playback.isPlaying(); }

    public void resume() {
        if (!playback.isPlaying()) playback.toggle();
    }

    /** Imagem escolhida para a capa; null se desistiram. */
    public void onCoverPicked(android.net.Uri image) {
        if (image != null) actions.onCoverPicked(image);
    }

    /** A Activity acabou; a musica continua no servico. */
    public void release() {
        actions.release();
        library.release();
        store.removeListener(favouriteChanged);
        playback.release();
    }
}
