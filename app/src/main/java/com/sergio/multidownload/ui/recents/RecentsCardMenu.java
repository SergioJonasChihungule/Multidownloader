package com.sergio.multidownload.ui.recents;

import com.sergio.multidownload.ui.download.DownloadOptionsDialog;

import com.sergio.multidownload.ui.clip.ClipParams;

import com.sergio.multidownload.download.engine.ErrorReport;

import com.sergio.multidownload.download.engine.StoragePaths;

import com.sergio.multidownload.download.engine.YtDlpService;

import com.sergio.multidownload.services.CookieHelper;

import android.app.Activity;
import android.net.Uri;
import android.os.Handler;
import android.view.View;

import com.sergio.multidownload.R;
import com.sergio.multidownload.data.DownloadStore;

/** Menu de opcoes (⋮) do cartao dos Recentes. Extraido de
 *  RecentsController sem mudar comportamento. */
public final class RecentsCardMenu {

    public interface Host {
        void toast(String text);
        boolean ensureStorageAccess(Runnable proceed);
        Handler uiHandler();
        void invalidate();
        void refresh();
        void invalidateAndRefresh();
        void sendPauseAction(String action, long itemId);
        void shareRecent(org.json.JSONObject item);
        Uri recentUri(org.json.JSONObject item);
    }

    private final Activity activity;
    private final Host host;

    public RecentsCardMenu(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    public void show(View v, org.json.JSONObject item, long itemId) {
        // Estado fresco no toque: o cartao pode ter sido
        // construido antes de Guardado/Cancelado e o menu
        // oferecia Cancelar/Repetir do estado antigo.
        org.json.JSONObject fresh = item;
        org.json.JSONArray all = DownloadStore.read(activity);
        for (int j = 0; j < all.length(); j++) {
            org.json.JSONObject cand = all.optJSONObject(j);
            if (cand != null && cand.optLong("id") == itemId) {
                fresh = cand;
                break;
            }
        }
        final org.json.JSONObject freshItem = fresh;
        final String freshStatus = fresh.optString("status", "");
        final boolean freshDone = freshStatus.startsWith("Guardado");
        final boolean freshFailed = freshStatus.startsWith("Falhou");
        final String freshDetail = fresh.optString("detail", "");
        android.widget.PopupMenu menu =
                new android.widget.PopupMenu(activity, v);
        // Partilhar/Eliminar só com o ficheiro já guardado:
        // a meio de um download ainda não há ficheiro, e
        // eliminar só o registo deixava o download acabar e
        // guardar o ficheiro na mesma.
        if (freshDone) {
            menu.getMenu().add(0, 2, 1, R.string.menu_share);
        }
        if (!freshDone && !freshFailed
                && !freshStatus.startsWith("Cancelado")) {
            menu.getMenu().add(0, 5, 0, R.string.cancel);
        }
        if (freshStatus.startsWith("Pendente")) {
            menu.getMenu().add(0, 7, 0, R.string.menu_prioritize);
            if (pendingCount(all) > 1) {
                menu.getMenu().add(0, 11, 1,
                        R.string.menu_cancel_pending);
            }
        }
        boolean canPause = RecentsPauseButton.canPause(freshStatus);
        if (canPause) {
            menu.getMenu().add(0, 8, 0, R.string.menu_pause);
        }
        if (!canPause && freshStatus.startsWith("Pausado")) {
            menu.getMenu().add(0, 9, 0, R.string.menu_resume);
        }
        if (freshFailed || freshStatus.startsWith("Cancelado")) {
            menu.getMenu().add(0, 6, 0, R.string.menu_retry);
        }
        if (freshFailed) {
            menu.getMenu().add(0, 10, 1, R.string.menu_copy_error);
        }
        // Remover so terminados: remover um pendente/em curso
        // so apagava o registo e o download guardava o
        // ficheiro na mesma, invisivel. Para esses: Cancelar.
        if (freshDone || freshFailed || freshStatus.startsWith("Cancelado")) {
            menu.getMenu().add(0, 3, 2, R.string.menu_remove);
        }
        if (freshDone) {
            android.view.MenuItem deleteItem =
                    menu.getMenu().add(0, 4, 3, R.string.menu_delete);
            android.text.SpannableString red =
                    new android.text.SpannableString(
                            activity.getString(R.string.menu_delete));
            red.setSpan(new android.text.style.ForegroundColorSpan(
                            activity.getColor(R.color.error)),
                    0, red.length(),
                    android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            deleteItem.setTitle(red);
        }
        menu.setOnMenuItemClickListener(mi -> {
            if (mi.getItemId() == 8 || mi.getItemId() == 9) {
                host.sendPauseAction(mi.getItemId() == 8
                        ? "pause" : "resume", itemId);
                host.invalidate();
                        host.uiHandler().postDelayed(
                                host::refresh, 350);
            } else if (mi.getItemId() == 5) {
                android.content.Intent cancel = new android.content.Intent(
                        activity, com.sergio.multidownload.download.engine
                                .YtDlpService.class);
                cancel.setAction("cancel");
                cancel.putExtra("cancel_id", itemId);
                activity.startService(cancel);
                host.invalidateAndRefresh();
            } else if (mi.getItemId() == 7) {
                // Priorizar move o pendente para a frente da
                // fila no servico; arrancar outro download aqui
                // duplicava a entrada e baixava duas vezes.
                android.content.Intent prioritize =
                        new android.content.Intent(activity,
                                com.sergio.multidownload.download.engine
                                        .YtDlpService.class);
                prioritize.setAction("prioritize");
                prioritize.putExtra("prioritize_id", itemId);
                if (android.os.Build.VERSION.SDK_INT
                        >= android.os.Build.VERSION_CODES.O) {
                    activity.startForegroundService(prioritize);
                } else {
                    activity.startService(prioritize);
                }
                host.toast(activity.getString(
                        R.string.recents_prioritized));
                host.invalidateAndRefresh();
            } else if (mi.getItemId() == 6) {
                // Repetir volta a mostrar o dialogo de opcoes
                // (video/audio/trecho), nao arranca directo.
                // Se era um trecho, os parametros (inicio/fim,
                // qualidade e formato) vao lembrados para o
                // dialogo/recorte.
                String retryUrl = freshItem.optString("url", "");
                if (retryUrl.isEmpty()) {
                    host.toast(activity.getString(
                            R.string.recents_no_link));
                    return true;
                }
                String retryCookies = com.sergio.multidownload
                        .services.CookieHelper.sessionCookies(retryUrl);
                com.sergio.multidownload.ui.download
                        .DownloadOptionsDialog.show(activity, retryUrl,
                        retryCookies,
                        host::invalidateAndRefresh,
                        new com.sergio.multidownload.ui.download
                                .DownloadOptionsDialog.Host() {
                            @Override public boolean ensureStorageAccess(
                                    Runnable proceed) {
                                return host.ensureStorageAccess(proceed);
                            }
                            @Override public void toast(String text) {
                                host.toast(text);
                            }
                        },
                        com.sergio.multidownload.ui.clip
                                .ClipParams.fromRecord(freshItem));
            } else if (mi.getItemId() == 11) {
                android.content.Intent cancelAll =
                        new android.content.Intent(activity,
                                YtDlpService.class);
                cancelAll.setAction("cancel_pending");
                activity.startForegroundService(cancelAll);
            } else if (mi.getItemId() == 10) {
                copyError(freshItem);
            } else if (mi.getItemId() == 2) {
                host.shareRecent(freshItem);
            } else if (mi.getItemId() == 4) {
                android.app.AlertDialog dialog =
                        new android.app.AlertDialog.Builder(activity)
                        .setTitle(R.string.delete_file_title)
                        .setMessage(R.string.delete_file_message)
                        .setPositiveButton(R.string.menu_delete,
                                (d, w) -> {
                                    int deleted = 0;
                                    String rawUri = freshItem
                                            .optString("uri", "");
                                    try {
                                        if (rawUri.startsWith(
                                                "file:")) {
                                            java.io.File f =
                                                    new java.io.File(
                                                    android.net.Uri
                                                    .parse(rawUri)
                                                    .getPath());
                                            if (f.delete()) {
                                                deleted = 1;
                                                com.sergio
                                                .multidownload
                                                .download
                                                .engine
                                                .StoragePaths
                                                .scanAsync(
                                                activity, f,
                                                null);
                                            }
                                        } else {
                                            android.net.Uri uri =
                                                    host.recentUri(
                                                    freshItem);
                                            if (uri != null) {
                                                deleted = activity
                                                    .getContentResolver()
                                                    .delete(uri,
                                                    null, null);
                                            }
                                        }
                                    } catch (Exception e) {
                                        host.toast(activity
                                                .getString(R.string
                                                .delete_failed));
                                        return;
                                    }
                                    DownloadStore.remove(activity, itemId);
                                    String thumbFile =
                                            freshItem.optString("thumb", "");
                                    if (!thumbFile.isEmpty()) {
                                        new java.io.File(thumbFile).delete();
                                    }
                                    host.invalidateAndRefresh();
                                    host.toast(activity.getString(deleted > 0
                                            ? R.string.delete_done
                                            : R.string.delete_not_found));
                                })
                        .setNegativeButton(R.string.cancel, null)
                        .show();
                dialog.getButton(
                        android.app.AlertDialog.BUTTON_POSITIVE)
                        .setTextColor(activity.getColor(R.color.error));
            } else {
                DownloadStore.remove(activity, itemId);
                String thumbFile = freshItem.optString("thumb", "");
                if (!thumbFile.isEmpty()) {
                    new java.io.File(thumbFile).delete();
                }
                host.refresh();
                host.toast(activity.getString(
                        R.string.recents_removed));
            }
            return true;
        });
        menu.show();
    }

    private static int pendingCount(org.json.JSONArray all) {
        int count = 0;
        for (int i = 0; i < all.length(); i++) {
            org.json.JSONObject item = all.optJSONObject(i);
            if (item != null && item.optString("status")
                    .startsWith("Pendente")) count++;
        }
        return count;
    }

    private void copyError(org.json.JSONObject item) {
        android.content.ClipboardManager clipboard =
                activity.getSystemService(
                        android.content.ClipboardManager.class);
        clipboard.setPrimaryClip(android.content.ClipData
                .newPlainText(ErrorReport.CLIP_LABEL,
                        ErrorReport.read(activity, item)));
        host.toast(activity.getString(R.string.error_copied));
    }
}
