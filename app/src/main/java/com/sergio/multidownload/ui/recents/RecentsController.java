package com.sergio.multidownload.ui.recents;

import com.sergio.multidownload.ui.MainActivity;

import com.sergio.multidownload.ui.vault.VaultController;

import android.net.Uri;
import android.os.Handler;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.StorageSpace;
import com.sergio.multidownload.ui.recents.RecentsActions;
import com.sergio.multidownload.ui.recents.RecentsCardBinder;
import com.sergio.multidownload.ui.recents.RecentsCardMenu;
import com.sergio.multidownload.ui.recents.RecentsMissingTracker;
import com.sergio.multidownload.ui.recents.RecentsPauseButton;
import com.sergio.multidownload.ui.recents.RecentsPlayer;
import com.sergio.multidownload.ui.recents.RecentsProbe;
import com.sergio.multidownload.ui.recents.RecentsRenderer;
import com.sergio.multidownload.ui.recents.RecentsSelection;

/** Ecra de Recentes: orquestra lista (ui.recents.
 *  RecentsRenderer/RecentsCardBinder/RecentsCardMenu),
 *  selecao (RecentsSelection), acoes (RecentsActions),
 *  eliminados (RecentsMissingTracker), sondas
 *  (RecentsProbe), pause/resume (RecentsPauseButton) e
 *  reproducao no leitor interno (RecentsPlayer, o mesmo
 *  leitor do Cofre sem PIN). */
public final class RecentsController {
    private final MainActivity activity;
    public LinearLayout recentsPanel;
    public LinearLayout recentsList;
    private TextView storageView;
    private long lastStorageCheckMs;

    private final RecentsMissingTracker missing;
    private final RecentsProbe probe;
    private final RecentsSelection selection;
    private final RecentsActions actions;
    private final RecentsPauseButton pauseButton;
    private final RecentsCardMenu menu;
    private final RecentsCardBinder binder;
    private final RecentsRenderer renderer;
    private final RecentsPlayer player;
    private final RecentsFilter filter;

    public RecentsController(MainActivity activity) {
        this.activity = activity;
        missing = new RecentsMissingTracker(activity,
                new RecentsMissingTracker.Host() {
                    @Override public Handler uiHandler() {
                        return activity.uiHandler;
                    }
                    @Override public void invalidateAndRefresh() {
                        RecentsController.this.invalidateAndRefresh();
                    }
                });
        filter = new RecentsFilter(activity, this::onFilterChanged);
        probe = new RecentsProbe(activity);
        selection = new RecentsSelection(activity,
                new RecentsSelection.Host() {
                    @Override public void showSelectionNav(
                            Runnable onDelete, Runnable onRemove,
                            Runnable onShare, Runnable onLock,
                            boolean onlyRemove) {
                        activity.showSelectionNav(onDelete, onRemove,
                                onShare, onLock, onlyRemove);
                    }
                    @Override public void restoreBottomNav() {
                        activity.restoreBottomNav();
                    }
                    @Override public LinearLayout bottomNav() {
                        return activity.bottomNav;
                    }
                    @Override public boolean isMissing(
                            org.json.JSONObject item) {
                        return missing.isMissing(item);
                    }
                    @Override public boolean isShown(
                            org.json.JSONObject item) {
                        return filter.accepts(item);
                    }
                    @Override public void invalidateAndRefresh() {
                        RecentsController.this.invalidateAndRefresh();
                    }
                    @Override public void deleteSelected() {
                        actions.deleteSelected();
                    }
                    @Override public void removeSelected() {
                        actions.removeSelected();
                    }
                    @Override public void shareSelected() {
                        actions.shareSelected();
                    }
                    @Override public void lockSelected() {
                        actions.lockSelected();
                    }
                });
        actions = new RecentsActions(activity,
                new RecentsActions.Host() {
                    @Override public java.util.List<org.json.JSONObject>
                            selectedItems() {
                        return selection.selectedItems();
                    }
                    @Override public boolean isUnavailable(
                            org.json.JSONObject item) {
                        return selection.isUnavailable(item);
                    }
                    @Override public boolean isMissing(
                            org.json.JSONObject item) {
                        return missing.isMissing(item);
                    }
                    @Override public boolean contentExists(Uri uri) {
                        return missing.contentExists(uri);
                    }
                    @Override public void exitSelection() {
                        selection.exit();
                    }
                    @Override public void updateSelectionBar() {
                        selection.updateBar();
                    }
                    @Override public void invalidateAndRefresh() {
                        RecentsController.this.invalidateAndRefresh();
                    }
                    @Override public void toast(String text) {
                        activity.toast(text);
                    }
                    @Override public Uri recentUri(
                            org.json.JSONObject item) {
                        return probe.uri(item);
                    }
                    @Override public String recentMime(
                            org.json.JSONObject item) {
                        return probe.mime(item);
                    }
                    @Override public void forgetMissing(long id) {
                        missing.forget(id);
                    }
                    @Override public void removeSelectedId(long id) {
                        selection.ids().remove(id);
                    }
                    @Override public boolean selectionEmpty() {
                        return selection.ids().isEmpty();
                    }
                    @Override public void lockVideos(
                            java.util.List<org.json.JSONObject> videos,
                            RecentsActions.LockEvents events) {
                        activity.cofre.lockVideosFromRecents(videos,
                                new VaultController.LockCallback() {
                                    @Override
                                    public void onLockStarted() {
                                        events.onLockStarted();
                                    }
                                    @Override
                                    public void onItemLocked(
                                            long doneId) {
                                        events.onItemLocked(doneId);
                                    }
                                    @Override
                                    public void onLocked(
                                            java.util.Set<Long> doneIds,
                                            int failed) {
                                        events.onLocked(doneIds, failed);
                                    }
                                });
                    }
                });
        pauseButton = new RecentsPauseButton(activity,
                new RecentsPauseButton.Host() {
                    @Override public boolean selectionMode() {
                        return selection.isMode();
                    }
                    @Override public int dp(int value) {
                        return activity.dp(value);
                    }
                    @Override public Handler uiHandler() {
                        return activity.uiHandler;
                    }
                    @Override public void invalidate() {
                        renderer.invalidate();
                    }
                    @Override public void refresh() {
                        renderer.refresh();
                    }
                });
        menu = new RecentsCardMenu(activity,
                new RecentsCardMenu.Host() {
                    @Override public void toast(String text) {
                        activity.toast(text);
                    }
                    @Override public boolean ensureStorageAccess(
                            Runnable proceed) {
                        return activity.ensureStorageAccess(proceed);
                    }
                    @Override public Handler uiHandler() {
                        return activity.uiHandler;
                    }
                    @Override public void invalidate() {
                        renderer.invalidate();
                    }
                    @Override public void refresh() {
                        renderer.refresh();
                    }
                    @Override public void invalidateAndRefresh() {
                        RecentsController.this.invalidateAndRefresh();
                    }
                    @Override public void sendPauseAction(
                            String action, long itemId) {
                        pauseButton.send(action, itemId);
                    }
                    @Override public void shareRecent(
                            org.json.JSONObject item) {
                        actions.shareRecent(item);
                    }
                    @Override public Uri recentUri(
                            org.json.JSONObject item) {
                        return probe.uri(item);
                    }
                });
        binder = new RecentsCardBinder(activity,
                new RecentsCardBinder.Host() {
                    @Override public boolean isMissing(
                            org.json.JSONObject item) {
                        return missing.isMissing(item);
                    }
                    @Override public boolean markSizeProbed(long id) {
                        return probe.markSizeProbed(id);
                    }
                    @Override public long probeSize(
                            org.json.JSONObject item) {
                        return probe.size(item);
                    }
                    @Override public boolean markDurationProbed(
                            long id) {
                        return probe.markDurationProbed(id);
                    }
                    @Override public long probeDuration(
                            org.json.JSONObject item) {
                        return probe.duration(item);
                    }
                    @Override public void bindPauseButton(
                            View card, long itemId, String status) {
                        pauseButton.bind(card, itemId, status);
                    }
                    @Override public boolean selectionMode() {
                        return selection.isMode();
                    }
                    @Override public boolean isSelected(long itemId) {
                        return selection.ids().contains(itemId);
                    }
                    @Override public void toggleSelected(long itemId) {
                        selection.toggle(itemId);
                    }
                    @Override public void showMenu(View anchor,
                            org.json.JSONObject item, long itemId) {
                        menu.show(anchor, item, itemId);
                    }
                    @Override public void enterSelection(long itemId) {
                        selection.setMode(true);
                        selection.ids().add(itemId);
                        selection.updateBar();
                        invalidateAndRefresh();
                    }
                    @Override public void toast(String text) {
                        activity.toast(text);
                    }
                    @Override public void playRecent(
                            org.json.JSONObject item) {
                        player.play(item);
                    }
                });
        renderer = new RecentsRenderer(activity,
                new RecentsRenderer.Host() {
                    @Override public boolean isMissing(
                            org.json.JSONObject item) {
                        return missing.isMissing(item);
                    }
                    @Override public boolean isRecentInVault(
                            org.json.JSONObject item) {
                        return activity.cofre.isRecentInVault(item);
                    }
                    @Override public void removeRecordAndThumb(
                            org.json.JSONObject item) {
                        actions.removeRecordAndThumb(item);
                    }
                    @Override public RecentsSelection selection() {
                        return selection;
                    }
                    @Override public void updateSelectionBar() {
                        selection.updateBar();
                    }
                    @Override public String missingSignature() {
                        return missing.signature();
                    }
                    @Override public View bindCard(
                            org.json.JSONObject item) {
                        return binder.bind(item);
                    }
                    @Override public void bindPauseButton(
                            View card, long itemId, String status) {
                        pauseButton.bind(card, itemId, status);
                    }
                    @Override public int dp(int value) {
                        return activity.dp(value);
                    }
                    @Override public RecentsFilter filter() {
                        return filter;
                    }
                });
        player = new RecentsPlayer(activity,
                new RecentsPlayer.Host() {
                    @Override public Uri recentUri(
                            org.json.JSONObject item) {
                        return probe.uri(item);
                    }
                    @Override public boolean isMissing(
                            org.json.JSONObject item) {
                        return missing.isMissing(item);
                    }
                    @Override public void showPlayer(Uri uri,
                            String title, int index, int count,
                            boolean audio, String coverPath) {
                        // Sem duas reproducoes ao mesmo tempo:
                        // a musica fica em pausa.
                        activity.music.pause();
                        activity.music.closePlayer();
                        activity.cofre.showRecentPlayer(uri,
                                title, index, count, audio,
                                coverPath);
                    }
                    @Override public void playMusic(
                            java.util.List<com.sergio.multidownload
                                    .music.Track> tracks,
                            int index) {
                        // Vindo da notificacao, pode haver um
                        // video aberto: fecha-se primeiro.
                        if (activity.cofre.isRecentPlayerVisible()) {
                            player.close();
                        }
                        activity.music.play(tracks, index);
                    }
                    @Override public void hidePlayer() {
                        activity.cofre.hideRecentPlayer();
                    }
                    @Override public void onNoPlayableItem() {
                        activity.cofre.showRecentPlayerControls();
                    }
                    @Override public void toast(String text) {
                        activity.toast(text);
                    }
                });
    }

    private void onFilterChanged() {
        invalidateAndRefresh();
        // «Selecionar tudo» conta so com o que se ve.
        if (selection.isMode()) selection.updateBar();
    }

    private void invalidateAndRefresh() {
        renderer.invalidate();
        renderer.refresh();
    }

    public final Runnable recentsRefresher = new Runnable() {
        @Override
        public void run() {
            if (recentsPanel != null
                    && recentsPanel.getVisibility() == View.VISIBLE) {
                // Leitor aberto por cima: nao reinflar a lista
                // escondida a cada 300 ms.
                if (!activity.cofre.isRecentPlayerVisible()) {
                    refreshRecents();
                }
                activity.uiHandler.postDelayed(this, 300);
            }
        }
    };

    public void bind() {
        recentsPanel = activity.findViewById(R.id.recents_panel);
        recentsList = activity.findViewById(R.id.recents_list);
        storageView = activity.findViewById(R.id.recents_storage);
        selection.bind(
                activity.findViewById(R.id.recents_selection_bar),
                activity.findViewById(R.id.recents_selection_count),
                activity.findViewById(R.id.recents_selection_all));
        binder.bindList(recentsList);
        renderer.bind(recentsList);
        filter.bind();
        // Fechar/navegar do leitor partilhado, neste modo.
        activity.cofre.setRecentPlayerCallbacks(
                player::close, player::navigate,
                player::skipAfterError);
    }

    /** Voltar: leitor aberto fecha para a lista; selecao
     *  ativa cancela a selecao e a pesquisa limpa-se, sem
     *  sair. */
    public boolean onBack() {
        if (activity.cofre.isRecentPlayerVisible()) {
            player.close();
            return true;
        }
        if (selection.isMode()) {
            selection.exit();
            return true;
        }
        return filter.reset();
    }

    public boolean isMissing(org.json.JSONObject item) {
        return missing.isMissing(item);
    }

    public void showRecents() {
        recentsPanel.setVisibility(View.VISIBLE);
        if (activity.bottomNav != null
                && !activity.cofre.isRecentPlayerVisible()) {
            activity.bottomNav.bringToFront();
        }
        if (activity.fab != null) activity.fab.setVisibility(View.GONE);
        activity.selectNav(3);
        updateStorage(true);
        refreshRecents();
        activity.uiHandler.removeCallbacks(recentsRefresher);
        activity.uiHandler.postDelayed(recentsRefresher, 1000);
    }

    /** Notificacao de concluido: Recentes por baixo e o
     *  ficheiro aberto no leitor interno, como tocar no
     *  cartao. Registo sumido/eliminado: fica a lista e
     *  o aviso de ficheiro em falta do proprio leitor. */
    public void openCompleted(long downloadId) {
        showRecents();
        org.json.JSONArray raw =
                com.sergio.multidownload.data.DownloadStore
                        .read(activity);
        for (int i = 0; i < raw.length(); i++) {
            org.json.JSONObject item = raw.optJSONObject(i);
            if (item != null
                    && item.optLong("id") == downloadId) {
                player.play(item);
                return;
            }
        }
        activity.toast(activity.getString(
                R.string.recents_file_missing));
    }

    public void hideRecents() {
        if (activity.cofre.isRecentPlayerVisible()) {
            player.close();
        }
        selection.setMode(false);
        selection.ids().clear();
        selection.updateBar();
        recentsPanel.setVisibility(View.GONE);
        filter.reset();
        activity.selectNav(0);
        activity.uiHandler.removeCallbacks(recentsRefresher);
    }

    public void refreshRecents() {
        updateStorage(false);
        renderer.refresh();
    }

    /** Espaco livre sob o titulo; o refresher corre a cada
     *  300 ms, por isso so relê o StatFs de 5 em 5 s
     *  (forcado ao abrir o ecra). */
    private void updateStorage(boolean force) {
        if (storageView == null) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (!force && now - lastStorageCheckMs < 5000) return;
        lastStorageCheckMs = now;
        String label = StorageSpace.label(activity);
        if (!label.contentEquals(storageView.getText())) {
            storageView.setText(label);
        }
    }
}
