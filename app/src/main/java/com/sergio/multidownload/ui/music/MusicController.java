package com.sergio.multidownload.ui.music;

import com.sergio.multidownload.ui.MainActivity;

import android.os.Handler;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.ui.music.MusicPlayer;
import com.sergio.multidownload.ui.music.MusicRowBinder;
import com.sergio.multidownload.ui.music.MusicSearch;
import com.sergio.multidownload.ui.music.MusicSkeleton;

/** Ecra de Musica: orquestra pesquisa (ui.music.MusicSearch),
 *  reproducao (ui.music.MusicPlayer), cartoes
 *  (ui.music.MusicRowBinder) e placeholder
 *  (ui.music.MusicSkeleton). Comportamento inalterado. */
public final class MusicController {
    private final MainActivity activity;
    public View musicPanel;

    private final MusicSkeleton skeleton;
    private final MusicRowBinder binder;
    private final MusicPlayer player;
    private final MusicSearch search;

    public MusicController(MainActivity activity) {
        this.activity = activity;
        skeleton = new MusicSkeleton(activity);
        binder = new MusicRowBinder(activity,
                new MusicRowBinder.Host() {
                    @Override public void toggleMusic(
                            String url, String title) {
                        player.toggleMusic(url, title);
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
                    @Override public void refreshRow(
                            String url, View card) {
                        player.refreshMusicRow(url, card);
                    }
                });
        player = new MusicPlayer(activity,
                new MusicPlayer.Host() {
                    @Override public void toast(String text) {
                        activity.toast(text);
                    }
                    @Override public Handler uiHandler() {
                        return activity.uiHandler;
                    }
                    @Override public View card(String url) {
                        return binder.card(url);
                    }
                });
        search = new MusicSearch(activity,
                new MusicSearch.Host() {
                    @Override public void stopMusic() {
                        player.stopMusic();
                    }
                    @Override public void hidePlayerBar() {
                        player.hideBar();
                    }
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
                        player.prefetchStreams(entries);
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
        player.bind(activity.findViewById(R.id.player_bar),
                activity.findViewById(R.id.player_title),
                activity.findViewById(R.id.player_time),
                activity.findViewById(R.id.player_toggle),
                activity.findViewById(R.id.player_seek));
        activity.findViewById(R.id.music_search_button)
                .setOnClickListener(v -> search.searchMusic());
        musicInput.setOnEditorActionListener((v, actionId, event) -> {
            search.searchMusic();
            return true;
        });
    }

    public void hidePanel() {
        if (musicPanel != null) musicPanel.setVisibility(View.GONE);
    }

    public void showMusic() {
        musicPanel.setVisibility(View.VISIBLE);
        if (activity.bottomNav != null) activity.bottomNav.bringToFront();
        if (activity.fab != null) activity.fab.setVisibility(View.GONE);
        activity.selectNav(2);
    }

    public void stopMusic() {
        player.stopMusic();
    }
}
