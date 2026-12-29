package com.sergio.multidownload.ui.recents;

import com.sergio.multidownload.download.engine.StoragePaths;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;

import com.sergio.multidownload.R;
import com.sergio.multidownload.data.DownloadStore;

import java.io.File;

/** Acoes sobre itens dos Recentes: eliminar/remover/
 *  partilhar/trancar (selecao) e partilhar um item. A
 *  reproducao e no leitor interno (RecentsPlayer). */
public final class RecentsActions {

    /** Eventos do trancar no Cofre (adaptados pelo
     *  controlador ao VaultController). */
    public interface LockEvents {
        void onLockStarted();
        void onItemLocked(long doneId);
        void onLocked(java.util.Set<Long> doneIds, int failed);
    }

    public interface Host {
        java.util.List<org.json.JSONObject> selectedItems();
        boolean isUnavailable(org.json.JSONObject item);
        boolean isMissing(org.json.JSONObject item);
        boolean contentExists(Uri uri);
        void exitSelection();
        void updateSelectionBar();
        void invalidateAndRefresh();
        void toast(String text);
        Uri recentUri(org.json.JSONObject item);
        String recentMime(org.json.JSONObject item);
        void forgetMissing(long id);
        void removeSelectedId(long id);
        boolean selectionEmpty();
        void lockVideos(java.util.List<org.json.JSONObject> videos,
                        LockEvents events);
    }

    private final Activity activity;
    private final Host host;

    public RecentsActions(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    public void removeRecordAndThumb(org.json.JSONObject item) {
        DownloadStore.remove(activity, item.optLong("id"));
        String thumb = item.optString("thumb", "");
        if (!thumb.isEmpty()) new File(thumb).delete();
        host.forgetMissing(item.optLong("id"));
    }

    public void deleteSelected() {
        // Mista: Eliminar apaga os disponiveis; os
        // indisponiveis/eliminados ficam selecionados e a
        // barra passa a so Remover para eles.
        java.util.List<org.json.JSONObject> items =
                new java.util.ArrayList<>();
        for (org.json.JSONObject item : host.selectedItems()) {
            if (!host.isUnavailable(item)) items.add(item);
        }
        if (items.isEmpty()) return;
        android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(activity)
                .setTitle(R.string.recents_delete_selected_title)
                .setMessage(R.string.recents_delete_selected_message)
                .setPositiveButton(R.string.menu_delete, (d, w) -> {
                    int deleted = 0;
                    for (org.json.JSONObject item : items) {
                        if (deleteRecentFile(item)) deleted++;
                        removeRecordAndThumb(item);
                        host.removeSelectedId(item.optLong("id"));
                    }
                    if (host.selectionEmpty()) {
                        host.exitSelection();
                    } else {
                        host.updateSelectionBar();
                        host.invalidateAndRefresh();
                    }
                    host.toast(activity.getString(
                            R.string.recents_deleted_count, deleted));
                    if (deleted < items.size()) {
                        host.toast(activity.getString(
                                R.string.delete_failed));
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .setTextColor(activity.getColor(R.color.error));
    }

    /** Apaga o ficheiro guardado; true se apagou ou ja nao
     *  existia (o registo sai na mesma). */
    private boolean deleteRecentFile(org.json.JSONObject item) {
        String rawUri = item.optString("uri", "");
        try {
            if (rawUri.startsWith("file:")) {
                File f = new File(Uri.parse(rawUri).getPath());
                boolean gone = !f.exists() || f.delete();
                if (gone) {
                    com.sergio.multidownload.download.engine.StoragePaths
                            .scanAsync(activity, f, null);
                }
                return gone;
            }
            Uri uri = host.recentUri(item);
            if (uri == null) return true;
            return activity.getContentResolver()
                    .delete(uri, null, null) > 0
                    || !host.contentExists(uri);
        } catch (Exception e) {
            return false;
        }
    }

    public void removeSelected() {
        java.util.List<org.json.JSONObject> items = host.selectedItems();
        if (items.isEmpty()) return;
        for (org.json.JSONObject item : items) {
            removeRecordAndThumb(item);
        }
        host.exitSelection();
        host.toast(activity.getString(
                R.string.recents_removed_count, items.size()));
    }

    public void shareSelected() {
        java.util.ArrayList<Uri> uris = new java.util.ArrayList<>();
        String commonType = null;
        for (org.json.JSONObject item : host.selectedItems()) {
            if (!item.optString("status", "")
                    .startsWith("Guardado")) continue;
            if (host.isMissing(item)) continue;
            Uri uri = host.recentUri(item);
            if (uri == null) continue;
            uris.add(uri);
            String type = host.recentMime(item);
            commonType = commonType == null ? type
                    : commonType.equals(type) ? commonType : "*/*";
        }
        if (uris.isEmpty()) {
            host.toast(activity.getString(
                    R.string.recents_share_none));
            return;
        }
        Intent intent = new Intent(uris.size() == 1
                ? Intent.ACTION_SEND
                : Intent.ACTION_SEND_MULTIPLE);
        intent.setType(commonType == null ? "*/*" : commonType);
        if (uris.size() == 1) {
            intent.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        } else {
            intent.putParcelableArrayListExtra(
                    Intent.EXTRA_STREAM, uris);
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        android.content.ClipData clip = null;
        for (Uri uri : uris) {
            if (clip == null) {
                clip = android.content.ClipData.newUri(
                        activity.getContentResolver(), "partilhar",
                        uri);
            } else {
                clip.addItem(new android.content.ClipData.Item(uri));
            }
        }
        intent.setClipData(clip);
        activity.startActivity(
                Intent.createChooser(intent,
                        activity.getString(R.string.menu_share)));
    }

    public void lockSelected() {
        java.util.List<org.json.JSONObject> videos =
                new java.util.ArrayList<>();
        int ignored = 0;
        for (org.json.JSONObject item : host.selectedItems()) {
            if (RecentsStatusText.isVideoRecent(item)
                    && item.optString("status", "")
                            .startsWith("Guardado")
                    && !host.isMissing(item)) {
                videos.add(item);
            } else {
                ignored++;
            }
        }
        if (ignored > 0) {
            host.toast(activity.getString(
                    R.string.recents_lock_ignored, ignored));
        }
        if (videos.isEmpty()) {
            host.toast(activity.getString(
                    R.string.recents_lock_none));
            return;
        }
        host.lockVideos(videos, new LockEvents() {
                    @Override
                    public void onLockStarted() {
                        // PIN aceite e encriptacao a arrancar:
                        // sai ja do modo selecao; o progresso
                        // vive no snackbar.
                        host.exitSelection();
                    }

                    @Override
                    public void onItemLocked(long doneId) {
                        for (org.json.JSONObject item : videos) {
                            if (item.optLong("id") == doneId) {
                                removeRecordAndThumb(item);
                                break;
                            }
                        }
                        host.invalidateAndRefresh();
                    }

                    @Override
                    public void onLocked(
                            java.util.Set<Long> doneIds,
                            int failed) {
                        if (doneIds == null) return; // cancelado
                        // Trancados saem da lista; resultado
                        // no snackbar (VaultController).
                        for (org.json.JSONObject item : videos) {
                            if (doneIds.contains(
                                    item.optLong("id"))) {
                                removeRecordAndThumb(item);
                            }
                        }
                        host.invalidateAndRefresh();
                    }
                });
    }

    // Reproducao e no leitor interno (RecentsPlayer), nao
    // em app exterior. Partilhar continua pelo dialogo do
    // sistema.
    public void shareRecent(org.json.JSONObject item) {
        android.net.Uri uri = host.recentUri(item);
        if (uri == null) {
            host.toast(activity.getString(
                    R.string.recents_file_missing));
            return;
        }
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType(host.recentMime(item));
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        activity.startActivity(Intent.createChooser(intent,
                        activity.getString(R.string.menu_share)));
    }
}
