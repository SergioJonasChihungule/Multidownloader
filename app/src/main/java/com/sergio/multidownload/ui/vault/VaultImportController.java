package com.sergio.multidownload.ui.vault;

import android.app.Activity;
import android.net.Uri;
import android.util.Log;

import com.sergio.multidownload.R;
import com.sergio.multidownload.data.models.PickItem;
import com.sergio.multidownload.data.models.VerifiedPin;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.services.vault.VaultDeviceMedia;
import com.sergio.multidownload.services.vault.VaultEntryWriter;
import com.sergio.multidownload.services.vault.VaultIndexStore;
import com.sergio.multidownload.services.vault.VaultOriginMatcher;
import com.sergio.multidownload.services.vault.VaultPinLockout;
import com.sergio.multidownload.services.vault.VaultPinVerifier;
import com.sergio.multidownload.utils.vault.VaultCrypto;
import com.sergio.multidownload.utils.vault.VaultErrors;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Entradas no Cofre: Mover do Adicionar e Trancar dos
 * Recentes. Encripta item a item em streaming, grava o
 * indice e so depois apaga o original; progresso no
 * snackbar, item a aparecer ja na lista.
 */
public final class VaultImportController {
    /** Resultado do Trancar vindo dos Recentes. done=null =
     *  cancelado (PIN nao dado): a selecao fica como estava. */
    public interface Callback {
        void onLocked(Set<Long> doneIds, int failed);

        /** Encriptacao a arrancar (PIN ja aceite): quem
         *  chamou sai ja do modo selecao. */
        default void onLockStarted() { }

        /** Um item acabou de trancar (indice gravado e
         *  original apagado): sai ja da lista de quem chamou,
         *  sem esperar pelos restantes. */
        default void onItemLocked(long doneId) { }
    }

    private final Activity activity;
    private final VaultSession session;
    private final VaultListController vaultList;
    private final VaultPickerController picker;
    private final VaultSnackbar snackbar;
    private final VaultPinDialog pinDialogs;
    private final VaultPinLockout lockout;
    private final VaultPinVerifier verifier;
    private final VaultIndexStore indexStore;
    private final VaultDeviceMedia deviceMedia;
    private final VaultOriginMatcher originMatcher;
    private final VaultProgressReporter.Host progressHost;

    public VaultImportController(Activity activity,
                                 VaultSession session,
                                 VaultListController vaultList,
                                 VaultPickerController picker,
                                 VaultSnackbar snackbar,
                                 VaultPinDialog pinDialogs,
                                 VaultPinLockout lockout,
                                 VaultPinVerifier verifier,
                                 VaultIndexStore indexStore,
                                 VaultDeviceMedia deviceMedia,
                                 VaultOriginMatcher originMatcher,
                                 VaultProgressReporter.Host progressHost) {
        this.activity = activity;
        this.session = session;
        this.vaultList = vaultList;
        this.picker = picker;
        this.snackbar = snackbar;
        this.pinDialogs = pinDialogs;
        this.lockout = lockout;
        this.verifier = verifier;
        this.indexStore = indexStore;
        this.deviceMedia = deviceMedia;
        this.originMatcher = originMatcher;
        this.progressHost = progressHost;
    }

    /** Item acabado de encriptar e ja no indice gravado:
     *  aparece ja na lista do Cofre (e sai do picker), sem
     *  esperar pelos restantes. */
    private void publishVaultItemAdded(PickItem item,
                                       boolean images, int gen) {
        activity.runOnUiThread(() -> {
            picker.removePublished(item, images);
            if (gen == session.generation() && session.pinPresent()) {
                vaultList.invalidate();
                vaultList.renderList();
            }
        });
    }

    public void moveSelected() {
        // Nenhuma saida silenciosa: cada recusa diz o motivo.
        if (session.moving()) {
            session.toast(activity.getString(
                    R.string.vault_locking));
            return;
        }
        if (!session.pinPresent() || !session.keyPresent()) {
            session.toast(activity.getString(
                    R.string.vault_pin_verify_failed));
            session.showLocked();
            return;
        }
        if (!StoragePaths.hasAccess()) {
            session.toast(activity.getString(
                    R.string.vault_no_access));
            // Encriptados vao para MultiDownloader/.private:
            // sem autorizacao nao arranca nem grava nos dados
            // internos.
            session.ensureStorageAccess();
            return;
        }
        List<PickItem> selected = new ArrayList<>();
        for (PickItem item : picker.items()) {
            if (item.selected) selected.add(item);
        }
        if (selected.isEmpty()) {
            session.toast(activity.getString(
                    R.string.vault_pick_none));
            picker.updatePickButton();
            return;
        }
        final byte[] keyCopy = session.cloneKey();
        final int gen = session.generation();
        // Indice base fotografado ja: se o Cofre trancar a meio
        // (onPause/ecra preto), o mover conclui na mesma com a
        // chave copiada em vez de descartar tudo encriptado.
        final JSONArray baseIndex;
        try {
            baseIndex = new JSONArray(session.index().toString());
        } catch (Exception e) {
            Arrays.fill(keyCopy, (byte) 0);
            session.toast(activity.getString(
                    R.string.vault_add_failed));
            return;
        }
        session.setMoving(true);
        // Sai ja do modo selecao (picker) para a lista do
        // Cofre; o progresso vive no snackbar ate terminar e
        // o resultado aparece nele no fim.
        for (PickItem item : picker.items()) item.selected = false;
        picker.updatePickButton();
        session.showUnlocked();
        snackbar.show(activity.getString(
                R.string.vault_working_progress, 1,
                selected.size(), 0, 0), true);
        final boolean images = session.imagesTab();
        new Thread(() -> {
            List<PickItem> encrypted = new ArrayList<>();
            int failed = 0;
            final String[] failureReason = {null};
            long totalBytes = 0;
            for (PickItem item : selected) {
                totalBytes += deviceMedia.itemBytes(item);
            }
            VaultProgressReporter progress = new VaultProgressReporter(activity, progressHost,
                    selected.size(), totalBytes, gen,
                    VaultProgressReporter.PROGRESS_ENCRYPT_SNACKBAR);
            progress.startItem(1, 0,
                    selected.isEmpty() ? 0
                            : deviceMedia.itemBytes(selected.get(0)));
            // Espaco: o encriptado ocupa ~o tamanho do original
            // no armazenamento interno; sem espaco falha ja com
            // motivo, em vez de a meio da encriptacao.
            try {
                StoragePaths.ensurePrivate();
            } catch (Exception noDir) {
                activity.runOnUiThread(() -> {
                    session.setMoving(false);
                    picker.updatePickButton();
                    snackbar.finish(activity.getString(
                            R.string.vault_no_access));
                });
                Arrays.fill(keyCopy, (byte) 0);
                return;
            }
            long usable = StoragePaths.privateDir().getUsableSpace();
            if (totalBytes > 0 && usable > 0
                    && usable < totalBytes + 8L * 1024 * 1024) {
                activity.runOnUiThread(() -> {
                    session.setMoving(false);
                    picker.updatePickButton();
                    snackbar.finish(activity.getString(
                            R.string.vault_no_space));
                });
                Arrays.fill(keyCopy, (byte) 0);
                return;
            }
            long baseBytes = 0;
            // Indice corrente: cada item confirma-se (indice
            // gravado) logo que encripta, aparece na lista e
            // so depois o original apaga. Falhar um item nao
            // desfaz os ja confirmados nem espera pelo fim.
            JSONArray currentIndex = baseIndex;
            try {
                int done = 0;
                for (PickItem item : selected) {
                    done++;
                    progress.startItem(done, baseBytes, deviceMedia.itemBytes(item));
                    File[] pair = new File[2];
                    boolean committed = false;
                    try {
                        byte[] thumb = deviceMedia.captureThumb(item);
                        long duration = item.image ? 0
                                : item.durationSec > 0
                                        ? item.durationSec
                                        : deviceMedia.probeDuration(item.path,
                                                item.uri);
                        JSONObject entry;
                        try (InputStream in = deviceMedia.openItem(item)) {
                            if (in == null) {
                                throw new IOException(
                                        "sem leitura do original");
                            }
                            entry = VaultEntryWriter.encryptToVault(in, item.name,
                                    item.image, duration, thumb,
                                    keyCopy, pair, progress::bytes);
                            VaultOriginMatcher.addOriginKeys(entry, item.path,
                                    item.uri == null ? null
                                            : item.uri.toString(),
                                    item.name,
                                    entry.optLong("size", 0));
                            VaultOriginMatcher.addOriginKeys(entry, null, null,
                                    item.name, item.size);
                        }
                        synchronized (session.monitor()) {
                            JSONArray base = gen == session.generation()
                                    && session.pinPresent()
                                    ? session.index() : currentIndex;
                            JSONArray updated = new JSONArray(
                                    base.toString());
                            updated.put(entry);
                            indexStore.saveIndexData(updated, keyCopy);
                            currentIndex = updated;
                            if (gen == session.generation() && session.pinPresent()) {
                                session.setIndex(updated);
                                vaultList.invalidate();
                            }
                        }
                        committed = true;
                        encrypted.add(item);
                        deviceMedia.deleteOriginal(item);
                        originMatcher.removeMissingRecentsInVault(currentIndex);
                        publishVaultItemAdded(item, images, gen);
                    } catch (Throwable t) {
                        Log.w("MultiDownloader",
                                "cofre mover falhou", t);
                        if (!committed) {
                            if (pair[0] != null) pair[0].delete();
                            if (pair[1] != null) pair[1].delete();
                        }
                        if (failureReason[0] == null) {
                            failureReason[0] = VaultErrors.failureReason(activity, t);
                        }
                        if (!committed) failed++;
                    }
                    progress.finishItem();
                    baseBytes += deviceMedia.itemBytes(item);
                }
                progress.finish();
            } catch (Throwable t) {
                Log.w("MultiDownloader", "cofre mover falhou", t);
                if (failureReason[0] == null) {
                    failureReason[0] = VaultErrors.failureReason(activity, t);
                }
            } finally {
                Arrays.fill(keyCopy, (byte) 0);
            }
            final int moved = encrypted.size();
            final int errors = failed;
            final List<PickItem> movedItems =
                    new ArrayList<>(encrypted);
            activity.runOnUiThread(() -> {
                session.setMoving(false);
                // Movidos saem do picker/cache por chave (o
                // refresco pode ter criado objetos novos).
                Set<String> movedKeys = new HashSet<>();
                for (PickItem item : movedItems) {
                    movedKeys.add(VaultDeviceMedia.pickKey(item));
                }
                picker.removeMoved(movedKeys, images);
                // Resultado no snackbar; se o Cofre trancou a
                // meio (onPause/chamada), toast na mesma.
                String result;
                if (errors > 0) {
                    result = failureReason[0] != null
                            ? failureReason[0]
                            : activity.getString(
                                    R.string.vault_add_failed);
                    if (moved > 0) {
                        result = activity.getString(
                                R.string.vault_added_count, moved)
                                + " " + result;
                    }
                } else {
                    result = activity.getString(
                            R.string.vault_added_count, moved);
                }
                if (gen == session.generation() && session.pinPresent()) {
                    vaultList.invalidate();
                    vaultList.renderList();
                    snackbar.finish(result);
                } else {
                    snackbar.hide();
                    session.toast(result);
                }
            });
        }).start();
    }

    /**
     * Trancar videos dos Recentes: encripta para o Cofre e so
     * depois de o indice estar gravado apaga o original (quem
     * chama remove o registo). Cofre trancado pede o PIN aqui
     * mesmo, sem o deixar aberto; PIN errado nao mexe em nada.
     */
    public void lockVideosFromRecents(List<JSONObject> recents,
                               Callback callback) {
        if (recents.isEmpty()) {
            callback.onLocked(new HashSet<>(), 0);
            return;
        }
        if (!StoragePaths.hasAccess()) {
            session.ensureStorageAccess();
            callback.onLocked(null, 0);
            return;
        }
        if (session.moving()) {
            // Outra mudanca para o Cofre a decorrer: dizer,
            // em vez de o Trancar nao fazer nada em silencio.
            session.toast(activity.getString(
                    R.string.vault_locking));
            callback.onLocked(null, 0);
            return;
        }
        // Reivindica JA, antes do dialogo/verificacao do PIN:
        // a derivacao PBKDF2 demora e sem sinal nenhum um
        // segundo toque em Trancar abria outro dialogo e
        // lancava um segundo Trancar em paralelo sobre os
        // mesmos originais/indice (o ultimo a gravar o indice
        // apagava as entradas do primeiro, com os originais
        // ja apagados). Cancelar/falhar liberta (failLock);
        // concluir liberta no fim do doLockVideos.
        session.setMoving(true);
        if (session.pinPresent() && session.keyPresent()) {
            doLockVideos(recents, session.cloneKey(), session.index(), true,
                    callback);
            return;
        }
        if (!indexStore.vaultExists()) {
            // Ainda nao ha chave: leva a criacao do PIN
            // (PIN + confirmacao) e tranca logo a seguir,
            // sem mandar o utilizador ao Mais -> Cofre.
            showCreatePinThenLock(recents, callback);
            return;
        }
        long waitMs = lockout.pinLockRemainingMs();
        if (waitMs > 0) {
            // Em espera: nem o dialogo do PIN abre.
            session.toast(lockout.pinWaitMessage(waitMs));
            failLock(callback);
            return;
        }
        pinDialogs.show(R.string.vault_pin_for_lock, null, false,
                R.string.menu_lock_vault, 0,
                (pd, entered, confirmEntered) -> {
                    if (entered.length() < 4) {
                        pinDialogs.setError(pd, activity.getString(
                                R.string.vault_pin_incomplete));
                        return;
                    }
                    long wait = lockout.pinLockRemainingMs();
                    if (wait > 0) {
                        pinDialogs.setError(pd, lockout.pinWaitMessage(wait));
                        return;
                    }
                    pinDialogs.setError(pd, null);
                    pinDialogs.setBusy(pd, true,
                            R.string.vault_verifying,
                            R.string.menu_lock_vault);
                    verifyPinThenLock(pd, recents,
                            entered.toCharArray(), callback);
                },
                () -> failLock(callback),
                () -> failLock(callback));
    }

    /** Cancela o Trancar reivindicado: liberta o moving e
     *  avisa quem chamou (selecao fica como estava). */
    private void failLock(Callback callback) {
        session.setMoving(false);
        callback.onLocked(null, 0);
    }

    /** Sem chave ainda: dialogo de criacao (PIN + confirmacao)
     *  e, criado o Cofre, tranca os selecionados. Cancelar nao
     *  mexe em nada (selecao fica); PIN invalido fica no
     *  dialogo para corrigir, com o moving reivindicado. */
    private void showCreatePinThenLock(List<JSONObject> recents,
                                       Callback callback) {
        pinDialogs.show(R.string.vault_create_pin,
                activity.getString(R.string.vault_no_recovery),
                true, R.string.menu_lock_vault, 0,
                (pd, entered, confirmEntered) -> {
                    if (entered.length() < 6) {
                        pinDialogs.setError(pd, activity.getString(
                                R.string.vault_pin_short));
                        return;
                    }
                    if (!entered.equals(confirmEntered)) {
                        pinDialogs.setError(pd, activity.getString(
                                R.string.vault_pin_mismatch));
                        return;
                    }
                    pinDialogs.setError(pd, null);
                    pinDialogs.setBusy(pd, true,
                            R.string.vault_verifying,
                            R.string.menu_lock_vault);
                    createPinThenLock(pd, recents,
                            entered.toCharArray(), callback);
                },
                () -> failLock(callback),
                () -> failLock(callback));
    }

    private void createPinThenLock(VaultPinDialog.State pd,
                                   List<JSONObject> recents,
                                   char[] candidate,
                                   Callback callback) {
        new Thread(() -> {
            byte[] key = null;
            try {
                VerifiedPin created = null;
                Exception failure = null;
                // Como na verificacao: uma repeticao interna
                // em erro frio de armazenamento, para funcionar
                // a primeira sem o utilizador repetir o PIN.
                for (int attempt = 0; attempt < 2
                        && created == null; attempt++) {
                    try {
                        created = verifier.createNewVault(candidate);
                    } catch (Exception e) {
                        failure = e;
                        Log.w("MultiDownloader",
                                "trancar criar PIN tentativa "
                                        + (attempt + 1)
                                        + " falhou: "
                                        + e.getClass()
                                                .getSimpleName()
                                        + "/" + e.getMessage());
                    }
                }
                if (created == null) throw failure;
                key = created.key;
                lockout.resetPinFailures();
                if (pd.externallyDismissed) {
                    // Saiu da app a meio: o failLock do fechar
                    // por fora ja respondeu; nao trancar nem
                    // responder outra vez.
                    Arrays.fill(key, (byte) 0);
                    key = null;
                    return;
                }
                activity.runOnUiThread(() -> pinDialogs.close(pd));
                doLockVideos(recents, key, created.index, false,
                        callback);
                key = null; // doLockVideos apaga a copia
            } catch (Exception e) {
                if (key != null) Arrays.fill(key, (byte) 0);
                Log.w("MultiDownloader",
                        "trancar criar PIN falhou", e);
                if (pd.externallyDismissed) return;
                activity.runOnUiThread(() -> pinDialogs.failed(pd,
                        R.string.menu_lock_vault,
                        activity.getString(
                                R.string.vault_create_failed),
                        0));
            } finally {
                Arrays.fill(candidate, '\0');
            }
        }).start();
    }

    private void verifyPinThenLock(VaultPinDialog.State pd,
                                   List<JSONObject> recents,
                                   char[] candidate,
                                   Callback callback) {
        new Thread(() -> {
            byte[] key = null;
            try {
                // Mesma verificacao de abrir o Cofre: mesmo
                // salt/derivacao/indice, sem copia divergente.
                // Abrir o Cofre prepara .private antes de
                // verificar e o Trancar nao preparava: a 1a
                // tentativa fazia esse trabalho frio (criar
                // pasta/.nomedia, reparar/gravar indice) e
                // falhava generico com o PIN certo, a 2a ja
                // encontrava tudo quente e trancava. Prepara
                // antes e repete UMA vez internamente so em
                // erro que nao seja PIN errado: funciona a
                // primeira e nada conta para o bloqueio.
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
                                "trancar verificar PIN tentativa "
                                        + (attempt + 1)
                                        + " falhou: "
                                        + e.getClass()
                                                .getSimpleName()
                                        + "/" + e.getMessage());
                    }
                }
                if (verified == null) throw failure;
                key = verified.key;
                lockout.resetPinFailures(); // PIN certo repoe o escalao
                if (pd.externallyDismissed) {
                    // Saiu da app a meio: o failLock do fechar
                    // por fora ja respondeu; nao trancar nem
                    // responder outra vez.
                    Arrays.fill(key, (byte) 0);
                    key = null;
                    return;
                }
                activity.runOnUiThread(() -> pinDialogs.close(pd));
                if (verified.recovered) {
                    activity.runOnUiThread(() -> session.toast(
                            activity.getString(
                                    R.string
                                            .vault_index_recovered)));
                }
                doLockVideos(recents, key, verified.index, false,
                        callback);
                key = null; // doLockVideos apaga a copia
            } catch (Exception e) {
                if (key != null) Arrays.fill(key, (byte) 0);
                Log.w("MultiDownloader",
                        "trancar verificar PIN falhou: "
                                + e.getClass().getSimpleName()
                                + "/" + e.getMessage());
                final boolean wrongPin = VaultCrypto.isWrongPin(e);
                final boolean changePending =
                        VaultCrypto.isPinChangePending(e);
                final long lockMs = wrongPin
                        ? lockout.registerWrongPin() : 0;
                if (pd.externallyDismissed) return;
                activity.runOnUiThread(() -> {
                    String error = lockMs > 0
                            ? lockout.pinWaitMessage(lockMs)
                            : wrongPin ? activity.getString(
                                    R.string
                                            .vault_wrong_pin_left,
                                    lockout.pinAttemptsLeft())
                            // Nao e PIN errado: nao dizer que e.
                            : activity.getString(changePending
                                    ? R.string
                                            .vault_pin_change_pending
                                    : R.string
                                            .vault_pin_verify_failed);
                    pinDialogs.failed(pd, R.string.menu_lock_vault,
                            error, lockMs);
                });
            } finally {
                Arrays.fill(candidate, '\0');
            }
        }).start();
    }

    private void doLockVideos(List<JSONObject> recents, byte[] key,
                              JSONArray baseIndex,
                              boolean keepUnlocked,
                              Callback callback) {
        session.setMoving(true);
        final int gen = session.generation();
        // Nos caminhos PIN/criar isto corre na thread de fundo
        // da verificacao: UI sempre na thread principal. Sai
        // da selecao e o progresso vive no snackbar (visivel
        // nos Recentes, na raiz da activity).
        activity.runOnUiThread(() -> {
            callback.onLockStarted();
            snackbar.show(activity.getString(
                    R.string.vault_working_progress, 1,
                    recents.size(), 0, 0), true);
        });
        new Thread(() -> {
          try {
            Set<Long> done = new HashSet<>();
            int failed = 0;
            final String[] lockFailure = {null};
            long totalBytes = 0;
            long[] sizes = new long[recents.size()];
            for (int i = 0; i < recents.size(); i++) {
                JSONObject r = recents.get(i);
                long size = r.optLong("size_bytes", 0);
                String uri = r.optString("uri", "");
                if (uri.startsWith("file:")) {
                    long len = new File(Uri.parse(uri)
                            .getPath()).length();
                    if (len > 0) size = len;
                }
                sizes[i] = Math.max(0, size);
                totalBytes += sizes[i];
            }
            VaultProgressReporter progress = new VaultProgressReporter(activity, progressHost,
                    recents.size(), totalBytes, gen,
                    VaultProgressReporter.PROGRESS_ENCRYPT_SNACKBAR);
            try {
                long total = totalBytes;
                long usable = StoragePaths.privateDir().getUsableSpace();
                if (total > 0 && usable > 0
                        && usable < total + 8L * 1024 * 1024) {
                    throw new IOException("ENOSPC");
                }
                long baseBytes = 0;
                // Cada item confirma-se logo: indice gravado,
                // original apagado e registo fora dos Recentes
                // (onItemLocked), sem esperar pelos restantes.
                JSONArray currentIndex;
                synchronized (session.monitor()) {
                    currentIndex = new JSONArray(
                            baseIndex.toString());
                }
                for (int idx = 0; idx < recents.size(); idx++) {
                    JSONObject recent = recents.get(idx);
                    progress.startItem(idx + 1, baseBytes,
                            sizes[idx]);
                    PickItem item = new PickItem();
                    item.image = false;
                    item.name = recent.optString("title",
                            "video.mp4");
                    item.durationSec = recent.optLong("duration", 0);
                    String uri = recent.optString("uri", "");
                    if (uri.startsWith("file:")) {
                        item.path = Uri.parse(uri).getPath();
                    } else if (!uri.isEmpty()) {
                        item.uri = Uri.parse(uri);
                    }
                    File[] pair = new File[2];
                    boolean committed = false;
                    try {
                        byte[] thumb = null;
                        String thumbPath = recent.optString(
                                "thumb", "");
                        File thumbFile = thumbPath.isEmpty()
                                ? null : new File(thumbPath);
                        if (thumbFile != null
                                && thumbFile.isFile()
                                && thumbFile.length() > 0
                                && thumbFile.length()
                                        < 4L * 1024 * 1024) {
                            thumb = java.nio.file.Files
                                    .readAllBytes(
                                            thumbFile.toPath());
                        }
                        if (thumb == null) thumb = deviceMedia.captureThumb(item);
                        JSONObject entry;
                        try (InputStream in = deviceMedia.openItem(item)) {
                            if (in == null) {
                                throw new IOException(
                                        "sem leitura do original");
                            }
                            entry = VaultEntryWriter.encryptToVault(in, item.name,
                                    false, item.durationSec, thumb,
                                    key, pair, progress::bytes);
                            VaultOriginMatcher.addOriginKeys(entry, item.path,
                                    item.uri == null ? null
                                            : item.uri.toString(),
                                    item.name,
                                    entry.optLong("size", 0));
                            VaultOriginMatcher.addOriginKeys(entry, null, null,
                                    item.name,
                                    recent.optLong(
                                            "size_bytes", 0));
                        }
                        synchronized (session.monitor()) {
                            JSONArray base = keepUnlocked
                                    && session.pinPresent()
                                    ? session.index() : currentIndex;
                            JSONArray updated = new JSONArray(
                                    base.toString());
                            updated.put(entry);
                            indexStore.saveIndexData(updated, key);
                            currentIndex = updated;
                            if (keepUnlocked && session.pinPresent()) {
                                session.setIndex(updated);
                                vaultList.invalidate();
                            }
                        }
                        committed = true;
                        deviceMedia.deleteOriginal(item);
                        long doneId = recent.optLong("id");
                        done.add(doneId);
                        originMatcher.removeMissingRecentsInVault(currentIndex);
                        activity.runOnUiThread(() -> {
                            callback.onItemLocked(doneId);
                            if (keepUnlocked && session.pinPresent()) {
                                vaultList.invalidate();
                                vaultList.renderList();
                            }
                        });
                    } catch (Throwable th) {
                        Log.w("MultiDownloader",
                                "trancar recente falhou", th);
                        if (!committed) {
                            if (pair[0] != null) pair[0].delete();
                            if (pair[1] != null) pair[1].delete();
                        }
                        if (lockFailure[0] == null) {
                            lockFailure[0] =
                                    VaultErrors.failureReason(activity, th);
                        }
                        if (!committed) failed++;
                    }
                    progress.finishItem();
                    baseBytes += sizes[idx];
                }
                progress.finish();
            } catch (Throwable th) {
                Log.w("MultiDownloader", "trancar falhou", th);
                if (lockFailure[0] == null) {
                    lockFailure[0] = VaultErrors.failureReason(activity, th);
                }
            } finally {
                Arrays.fill(key, (byte) 0);
            }
            final int errors = failed;
            activity.runOnUiThread(() -> {
                session.setMoving(false);
                callback.onLocked(done, errors);
                String result;
                if (!done.isEmpty() && errors == 0) {
                    result = activity.getString(
                            R.string.recents_locked_count,
                            done.size());
                } else if (!done.isEmpty()) {
                    result = activity.getString(
                            R.string.recents_locked_count,
                            done.size()) + " " + activity.getString(
                            R.string.recents_lock_failed, errors);
                } else {
                    result = lockFailure[0] != null
                            ? lockFailure[0]
                            : activity.getString(
                                    R.string.recents_lock_failed,
                                    errors);
                }
                snackbar.finish(result);
            });
          } catch (Throwable fatal) {
            Log.w("MultiDownloader", "trancar fatal", fatal);
            activity.runOnUiThread(() -> {
                session.setMoving(false);
                callback.onLocked(new HashSet<>(), recents.size());
                snackbar.finish(VaultErrors.failureReason(activity, fatal));
            });
          }
        }).start();
    }
}
