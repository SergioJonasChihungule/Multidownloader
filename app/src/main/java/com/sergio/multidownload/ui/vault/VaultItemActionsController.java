package com.sergio.multidownload.ui.vault;

import android.app.Activity;
import android.util.Log;

import com.sergio.multidownload.R;
import com.sergio.multidownload.data.models.VerifiedPin;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.services.vault.VaultIndexStore;
import com.sergio.multidownload.services.vault.VaultPinLockout;
import com.sergio.multidownload.services.vault.VaultPinVerifier;
import com.sergio.multidownload.services.vault.VaultShareService;
import com.sergio.multidownload.utils.vault.VaultCrypto;
import com.sergio.multidownload.utils.vault.VaultErrors;
import com.sergio.multidownload.utils.vault.VaultFileUtils;
import com.sergio.multidownload.utils.vault.VaultNames;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Acoes sobre itens selecionados do Cofre: Restaurar,
 * Partilhar (PIN outra vez) e Eliminar, item a item com
 * progresso no snackbar e a lista a atualizar ja.
 */
public final class VaultItemActionsController {
    private final Activity activity;
    private final VaultSession session;
    private final VaultListController vaultList;
    private final VaultSnackbar snackbar;
    private final VaultPinDialog pinDialogs;
    private final VaultPinLockout lockout;
    private final VaultPinVerifier verifier;
    private final VaultIndexStore indexStore;
    private final VaultShareService shareService;
    private final VaultThumbLoader thumbLoader;
    private final VaultProgressReporter.Host progressHost;

    public VaultItemActionsController(Activity activity,
                                      VaultSession session,
                                      VaultListController vaultList,
                                      VaultSnackbar snackbar,
                                      VaultPinDialog pinDialogs,
                                      VaultPinLockout lockout,
                                      VaultPinVerifier verifier,
                                      VaultIndexStore indexStore,
                                      VaultShareService shareService,
                                      VaultThumbLoader thumbLoader,
                                      VaultProgressReporter.Host progressHost) {
        this.activity = activity;
        this.session = session;
        this.vaultList = vaultList;
        this.snackbar = snackbar;
        this.pinDialogs = pinDialogs;
        this.lockout = lockout;
        this.verifier = verifier;
        this.indexStore = indexStore;
        this.shareService = shareService;
        this.thumbLoader = thumbLoader;
        this.progressHost = progressHost;
    }

    /** Item acabado de sair do Cofre (restaurado/eliminado):
     *  some ja da lista, sem esperar pelos restantes. */
    private void publishVaultItemRemoved(int gen) {
        activity.runOnUiThread(() -> {
            if (gen == session.generation() && session.pinPresent()) {
                vaultList.invalidate();
                vaultList.renderList();
            }
        });
    }

    /**
     * Retornar/Restaurar: desencripta para MultiDownloader/video
     * (videos) ou MultiDownloader/status (imagens) com o nome
     * original (nome livre se ja existir), faz MediaScanner e
     * so depois de confirmado remove do Cofre, item a item.
     * Qualquer falha mantem esse item encriptado intacto; os
     * ja restaurados nao voltam atras. Progresso como antes:
     * «a desencriptar... x/y• nx% · total n%».
     */
    public void restoreSelected() {
        if (session.selectionBusy()) return;
        List<JSONObject> items = vaultList.selectedItems();
        if (!items.isEmpty()) restoreItems(items, true);
    }

    private void restoreItems(List<JSONObject> items,
                              boolean fromSelection) {
        if (!session.pinPresent() || items.isEmpty()) return;
        List<JSONObject> todo = new ArrayList<>();
        synchronized (session.returning()) {
            for (JSONObject item : items) {
                String id = item.optString("id", "");
                if (!id.isEmpty() && session.returning().add(id)) {
                    todo.add(item);
                }
            }
        }
        if (todo.isEmpty()) return;
        if (!StoragePaths.hasAccess()) {
            synchronized (session.returning()) {
                for (JSONObject item : todo) {
                    session.returning().remove(item.optString("id", ""));
                }
            }
            session.toast(activity.getString(
                    R.string.vault_return_no_access));
            return;
        }
        if (fromSelection) {
            session.setSelectionBusy(true);
            // Sai ja da selecao; progresso no snackbar.
            vaultList.clearSelection();
            vaultList.refreshSelectionUi();
            snackbar.show(activity.getString(
                    R.string.vault_returning_progress, 1,
                    todo.size(), 0, 0), true);
        }
        char[] pinCopy = session.clonePin();
        byte[] keyCopy = session.cloneKeyOrNull();
        final int gen = session.generation();
        new Thread(() -> {
            List<String> restoredIds = new ArrayList<>();
            int failed = 0;
            final String[] firstReason = {null};
            long totalBytes = 0;
            long[] sizes = new long[todo.size()];
            for (int i = 0; i < todo.size(); i++) {
                JSONObject item = todo.get(i);
                long size = item.optLong("size", 0);
                if (size <= 0) {
                    size = new File(StoragePaths.privateDir(),
                            item.optString("id", "") + ".vault")
                            .length();
                }
                sizes[i] = Math.max(0, size);
                totalBytes += sizes[i];
            }
            VaultProgressReporter progress = new VaultProgressReporter(activity, progressHost,
                    todo.size(), totalBytes, gen,
                    VaultProgressReporter.PROGRESS_DECRYPT_SNACKBAR);
            long baseBytes = 0;
            for (int i = 0; i < todo.size(); i++) {
                JSONObject item = todo.get(i);
                String id = item.optString("id", "");
                boolean image = "image".equals(
                        item.optString("type"));
                String name = item.optString("name",
                        image ? "imagem.jpg" : "video.mp4");
                long expectedSize = item.optLong("size", 0);
                progress.startItem(i + 1, baseBytes, sizes[i]);
                File temp = null;
                File dest = null;
                boolean committed = false;
                try {
                    if (gen != session.generation()) {
                        throw new IllegalStateException(
                                "bloqueado");
                    }
                    File dir = StoragePaths.ensure(image
                            ? StoragePaths.statusDir()
                            : StoragePaths.videoDir());
                    // Temporario na mesma pasta: a galeria nunca
                    // ve ficheiro parcial e a falha nao deixa
                    // destino.
                    temp = StoragePaths.uniqueFile(dir, "."
                            + StoragePaths.safeFileName(name)
                            + ".part");
                    if (expectedSize > 0
                            && dir.getUsableSpace() > 0
                            && dir.getUsableSpace()
                                    < expectedSize) {
                        throw new IOException("ENOSPC");
                    }
                    File encFile = new File(StoragePaths.privateDir(),
                            id + ".vault");
                    VaultCrypto.decryptFile(encFile, temp, pinCopy, keyCopy,
                            progress::bytes);
                    if (temp.length() <= 0 || (expectedSize > 0
                            && temp.length() != expectedSize)) {
                        throw new IllegalStateException("tamanho");
                    }
                    if (gen != session.generation()) {
                        throw new IllegalStateException(
                                "bloqueado");
                    }
                    dest = StoragePaths.uniqueFile(dir, name);
                    if (!temp.renameTo(dest)) {
                        throw new IllegalStateException("renomear");
                    }
                    temp = null;
                    StoragePaths.scan(activity, dest, VaultNames.mimeOf(name));
                    if (gen != session.generation()) {
                        throw new IllegalStateException(
                                "bloqueado");
                    }
                    // Sucesso confirmado: remover do indice
                    // (guardado encriptado) e apagar encriptado
                    // + capa, antes de passar ao seguinte.
                    synchronized (session.monitor()) {
                        JSONArray next = new JSONArray();
                        for (int k = 0; k < session.index().length(); k++) {
                            JSONObject it = session.index().optJSONObject(k);
                            if (it != null && !id.equals(
                                    it.optString("id"))) {
                                next.put(it);
                            }
                        }
                        JSONArray previous = session.index();
                        session.setIndex(next);
                        try {
                            indexStore.saveIndexData(next, keyCopy);
                        } catch (Exception e) {
                            session.setIndex(previous);
                            throw e;
                        }
                    }
                    committed = true;
                    new File(StoragePaths.privateDir(), id + ".vault").delete();
                    new File(StoragePaths.privateDir(), id + ".thumb").delete();
                    thumbLoader.remove(id);
                    restoredIds.add(id);
                    // Some ja da lista, sem esperar pelos
                    // restantes itens a restaurar.
                    publishVaultItemRemoved(gen);
                } catch (Exception e) {
                    if (temp != null) temp.delete();
                    if (!committed && dest != null
                            && dest.delete()) {
                        StoragePaths.scanAsync(activity, dest,
                                VaultNames.mimeOf(name));
                    }
                    failed++;
                    if (firstReason[0] == null) {
                        firstReason[0] = VaultErrors.failureReason(activity, e);
                    }
                    if (gen != session.generation()) {
                        // Trancou a meio: os ja restaurados
                        // ficam restaurados, o resto fica no
                        // Cofre.
                        progress.finishItem();
                        break;
                    }
                }
                progress.finishItem();
                baseBytes += sizes[i];
            }
            progress.finish();
            session.hideProgress(gen);
            Arrays.fill(pinCopy, '\0');
            if (keyCopy != null) Arrays.fill(keyCopy, (byte) 0);
            synchronized (session.returning()) {
                for (JSONObject item : todo) {
                    session.returning().remove(item.optString("id", ""));
                }
            }
            final int restored = restoredIds.size();
            final int errors = failed;
            activity.runOnUiThread(() -> {
                if (fromSelection) session.setSelectionBusy(false);
                if (gen != session.generation() || !session.pinPresent()) return;
                vaultList.invalidate();
                vaultList.renderList();
                if (!fromSelection) {
                    if (restored > 0) {
                        session.toast(activity.getString(
                                R.string.vault_returned));
                    } else {
                        session.toast(firstReason[0] != null
                                ? firstReason[0]
                                : activity.getString(
                                        R.string
                                                .vault_return_failed));
                    }
                    return;
                }
                // Resultado no snackbar, nao em toasts.
                String result;
                if (restored > 0 && errors == 0) {
                    result = activity.getString(
                            R.string.vault_restored_count,
                            restored);
                } else if (restored > 0) {
                    result = activity.getString(
                            R.string.vault_restored_count,
                            restored) + " " + (firstReason[0] != null
                            ? firstReason[0]
                            : activity.getString(
                                    R.string
                                            .vault_restore_failed_count,
                                    errors));
                } else {
                    result = firstReason[0] != null
                            ? firstReason[0]
                            : activity.getString(
                                    R.string
                                            .vault_restore_failed_count,
                                    errors);
                }
                snackbar.finish(result);
            });
        }).start();
    }

    /**
     * Partilhar selecionados: pede o PIN outra vez mesmo com
     * o Cofre aberto (verificacao sem trancar: a sessao, o
     * indice e a chave em memoria ficam como estavam) e
     * respeita o bloqueio escalonado — em espera nem o
     * dialogo abre, PIN errado conta para a espera. Certo o
     * PIN, desencripta para temporario na cache interna
     * (vault_temp/share-..., servido pelo provider como o
     * temporario do leitor) e abre o chooser; o temporario
     * apaga-se depois (a app destino le de forma assincrona).
     */
    public void shareSelected() {
        if (session.selectionBusy() || !session.pinPresent()) return;
        List<JSONObject> items = vaultList.selectedItems();
        if (items.isEmpty()) return;
        long waitMs = lockout.pinLockRemainingMs();
        if (waitMs > 0) {
            session.toast(lockout.pinWaitMessage(waitMs));
            return;
        }
        shareService.cleanupStaleShareTemps();
        pinDialogs.show(R.string.vault_pin_for_share,
                activity.getString(
                        R.string.vault_share_pin_message),
                false, R.string.menu_share, 0,
                (pd, entered, confirmEntered) -> {
                    if (session.selectionBusy()) return;
                    long wait = lockout.pinLockRemainingMs();
                    if (wait > 0) {
                        pinDialogs.setError(pd, lockout.pinWaitMessage(wait));
                        return;
                    }
                    if (entered.length() < 4) {
                        pinDialogs.setError(pd, activity.getString(
                                R.string.vault_pin_incomplete));
                        return;
                    }
                    pinDialogs.setError(pd, null);
                    session.setSelectionBusy(true);
                    pinDialogs.setBusy(pd, true,
                            R.string.vault_verifying,
                            R.string.menu_share);
                    verifyPinThenShare(pd, items,
                            entered.toCharArray());
                },
                null,
                () -> session.setSelectionBusy(false));
    }

    private void verifyPinThenShare(VaultPinDialog.State pd,
                                    List<JSONObject> items,
                                    char[] candidate) {
        final int gen = session.generation();
        new Thread(() -> {
            byte[] key = null;
            File shareDir = null;
            boolean verifiedOk = false;
            boolean[] dialogClosed = {false};
            try {
                // Mesma verificacao de abrir o Cofre/Trancar,
                // com a mesma repeticao interna em erro frio
                // de armazenamento (nunca em PIN errado).
                VerifiedPin verified = null;
                Exception failure = null;
                for (int attempt = 0; attempt < 2
                        && verified == null; attempt++) {
                    try {
                        StoragePaths.ensurePrivate();
                        verified = verifier.verifyExistingPin(candidate);
                    } catch (Exception e) {
                        failure = e;
                        if (VaultCrypto.isWrongPin(e)) break;
                        Log.w("MultiDownloader",
                                "partilhar verificar PIN tentativa "
                                        + (attempt + 1)
                                        + " falhou: "
                                        + e.getClass()
                                                .getSimpleName()
                                        + "/" + e.getMessage());
                    }
                }
                if (verified == null) throw failure;
                verifiedOk = true;
                key = verified.key;
                // PIN certo repoe o escalao, mas nao tranca nem
                // troca a sessao aberta: o indice verificado
                // descarta-se e a chave verificada serve so
                // para desencriptar esta partilha.
                lockout.resetPinFailures();
                if (gen != session.generation() || pd.externallyDismissed
                        || !session.pinPresent()) {
                    throw new IllegalStateException("bloqueado");
                }
                // PIN certo: fecha o dialogo, sai ja da
                // selecao e o progresso de desencriptar vive
                // no snackbar ate abrir o chooser.
                dialogClosed[0] = true;
                activity.runOnUiThread(() -> {
                    pinDialogs.close(pd);
                    vaultList.clearSelection();
                    vaultList.refreshSelectionUi();
                    snackbar.show(activity.getString(
                            R.string.vault_returning_progress, 1,
                            items.size(), 0, 0), true);
                });
                File tempRoot = new File(activity.getCacheDir(),
                        "vault_temp");
                if (!tempRoot.isDirectory()) tempRoot.mkdirs();
                shareDir = new File(tempRoot,
                        "share-" + UUID.randomUUID());
                if (!shareDir.mkdirs()) {
                    throw new IOException("cache");
                }
                long totalBytes = 0;
                long[] sizes = new long[items.size()];
                for (int i = 0; i < items.size(); i++) {
                    long size = items.get(i).optLong("size", 0);
                    if (size <= 0) {
                        size = new File(StoragePaths.privateDir(), items.get(i)
                                .optString("id", "") + ".vault")
                                .length();
                    }
                    sizes[i] = Math.max(0, size);
                    totalBytes += sizes[i];
                }
                if (totalBytes > 0
                        && shareDir.getUsableSpace() > 0
                        && shareDir.getUsableSpace() < totalBytes) {
                    throw new IOException("ENOSPC");
                }
                List<File> files = new ArrayList<>();
                String commonType = null;
                long baseBytes = 0;
                VaultProgressReporter progress = new VaultProgressReporter(activity, progressHost,
                        items.size(), totalBytes, gen,
                        VaultProgressReporter.PROGRESS_DECRYPT_SNACKBAR);
                for (int i = 0; i < items.size(); i++) {
                    if (gen != session.generation()
                            || pd.externallyDismissed) {
                        throw new IllegalStateException(
                                "bloqueado");
                    }
                    JSONObject item = items.get(i);
                    String id = item.optString("id", "");
                    boolean image = "image".equals(
                            item.optString("type"));
                    String name = item.optString("name",
                            image ? "imagem.jpg" : "video.mp4");
                    File enc = new File(StoragePaths.privateDir(), id + ".vault");
                    File dest = StoragePaths.uniqueFile(
                            shareDir, name);
                    progress.startItem(i + 1, baseBytes,
                            sizes[i]);
                    VaultCrypto.decryptFile(enc, dest, candidate, key,
                            progress::bytes);
                    progress.finishItem();
                    long expectedSize = item.optLong("size", 0);
                    if (dest.length() <= 0 || (expectedSize > 0
                            && dest.length() != expectedSize)) {
                        throw new IllegalStateException("tamanho");
                    }
                    files.add(dest);
                    String type = VaultNames.mimeOf(name);
                    if (commonType == null) {
                        commonType = type;
                    } else if (!commonType.equals(type)) {
                        String top = commonType.split("/")[0];
                        commonType = type.startsWith(top + "/")
                                ? top + "/*" : "*/*";
                    }
                    baseBytes += sizes[i];
                }
                progress.finish();
                if (gen != session.generation() || pd.externallyDismissed
                        || !session.pinPresent()) {
                    throw new IllegalStateException("bloqueado");
                }
                final File launchedDir = shareDir;
                final List<File> shareFiles = files;
                final String shareType = commonType;
                // A thread da UI trata do lancamento/apagar;
                // o catch ja nao apaga o temporario.
                shareDir = null;
                activity.runOnUiThread(() -> {
                    session.setSelectionBusy(false);
                    if (gen != session.generation()
                            || pd.externallyDismissed) {
                        VaultFileUtils.deleteRecursively(launchedDir);
                        return;
                    }
                    snackbar.hide();
                    if (!shareService.launchShare(shareFiles, shareType)) {
                        VaultFileUtils.deleteRecursively(launchedDir);
                        snackbar.finish(activity.getString(
                                R.string.vault_share_failed));
                        return;
                    }
                    shareService.scheduleShareTempDeletion(launchedDir);
                });
            } catch (Exception e) {
                if (shareDir != null) VaultFileUtils.deleteRecursively(shareDir);
                boolean wrongPin = !verifiedOk && VaultCrypto.isWrongPin(e);
                boolean changePending = !verifiedOk
                        && VaultCrypto.isPinChangePending(e);
                long lockMs = wrongPin ? lockout.registerWrongPin() : 0;
                if (gen != session.generation() || pd.externallyDismissed) {
                    // Trancou/saiu a meio: o lock ja pos
                    // selectionBusy=false e fechou o dialogo;
                    // o PIN errado contou na mesma.
                    return;
                }
                String msg = String.valueOf(e.getMessage());
                String error = lockMs > 0
                        ? lockout.pinWaitMessage(lockMs)
                        : wrongPin ? activity.getString(
                                R.string.vault_wrong_pin_left,
                                lockout.pinAttemptsLeft())
                        : changePending ? activity.getString(
                                R.string.vault_pin_change_pending)
                        : !verifiedOk ? activity.getString(
                                R.string.vault_pin_verify_failed)
                        : msg.contains("ENOSPC")
                                || msg.contains("No space")
                                ? activity.getString(
                                        R.string.vault_no_space)
                                : activity.getString(
                                        R.string.vault_share_failed);
                activity.runOnUiThread(() -> {
                    session.setSelectionBusy(false);
                    if (dialogClosed[0]) {
                        snackbar.finish(error);
                    } else {
                        pinDialogs.failed(pd, R.string.menu_share,
                                error, lockMs);
                    }
                });
            } finally {
                Arrays.fill(candidate, '\0');
                if (key != null) Arrays.fill(key, (byte) 0);
            }
        }).start();
    }

    /** Eliminar selecionados um a um: confirma, e por item
     *  grava o indice sem ele, apaga encriptado + capa e some
     *  ja da lista. Se o indice falhar num item, esse fica. */
    public void confirmDeleteSelected() {
        if (session.selectionBusy() || !session.pinPresent()) return;
        List<JSONObject> items = vaultList.selectedItems();
        if (items.isEmpty()) return;
        android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(activity)
                .setTitle(R.string.vault_delete_selected_title)
                .setMessage(R.string.vault_delete_selected_message)
                .setPositiveButton(R.string.menu_delete, (d, w) -> {
                    if (session.selectionBusy() || !session.pinPresent()
                            || !session.keyPresent()) {
                        return;
                    }
                    session.setSelectionBusy(true);
                    // Sai ja da selecao; progresso no snackbar.
                    vaultList.clearSelection();
                    vaultList.refreshSelectionUi();
                    snackbar.show(activity.getString(
                            R.string.vault_deleting_progress, 1,
                            items.size()), true);
                    byte[] keyCopy = session.cloneKey();
                    final int gen = session.generation();
                    new Thread(() -> {
                        int deleted = 0;
                        try {
                            // Um a um: indice gravado sem o item,
                            // encriptado apagado e some ja da
                            // lista, sem esperar pelos restantes.
                            for (JSONObject item : items) {
                                if (gen != session.generation()) break;
                                String id = item.optString("id", "");
                                if (id.isEmpty()) continue;
                                int current = deleted + 1;
                                activity.runOnUiThread(() ->
                                        snackbar.show(activity
                                                .getString(R.string
                                                        .vault_deleting_progress,
                                                        current,
                                                        items.size()),
                                                true));
                                synchronized (session.monitor()) {
                                    JSONArray next =
                                            new JSONArray();
                                    for (int i = 0;
                                         i < session.index().length(); i++) {
                                        JSONObject it = session.index()
                                                .optJSONObject(i);
                                        if (it != null && !id.equals(
                                                it.optString(
                                                        "id"))) {
                                            next.put(it);
                                        }
                                    }
                                    JSONArray previous = session.index();
                                    session.setIndex(next);
                                    try {
                                        indexStore.saveIndexData(next,
                                                keyCopy);
                                    } catch (Exception e) {
                                        session.setIndex(previous);
                                        throw e;
                                    }
                                }
                                new File(StoragePaths.privateDir(),
                                        id + ".vault").delete();
                                new File(StoragePaths.privateDir(),
                                        id + ".thumb").delete();
                                thumbLoader.remove(id);
                                deleted++;
                                publishVaultItemRemoved(gen);
                            }
                        } catch (Exception ignored) {
                        } finally {
                            Arrays.fill(keyCopy, (byte) 0);
                        }
                        final int doneCount = deleted;
                        activity.runOnUiThread(() -> {
                            session.setSelectionBusy(false);
                            if (gen != session.generation()
                                    || !session.pinPresent()) {
                                return;
                            }
                            vaultList.invalidate();
                            vaultList.renderList();
                            if (doneCount > 0) {
                                snackbar.finish(activity.getString(
                                        R.string
                                                .vault_deleted_count,
                                        doneCount));
                            } else {
                                snackbar.finish(activity.getString(
                                        R.string
                                                .vault_delete_failed));
                            }
                        });
                    }).start();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .setTextColor(activity.getColor(R.color.error));
    }
}
