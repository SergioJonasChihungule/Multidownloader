package com.sergio.multidownload.ui.vault;

import android.app.Activity;
import android.util.Log;

import com.sergio.multidownload.R;
import com.sergio.multidownload.data.models.VerifiedPin;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.services.vault.VaultIndexStore;
import com.sergio.multidownload.services.vault.VaultOriginMatcher;
import com.sergio.multidownload.services.vault.VaultPinLockout;
import com.sergio.multidownload.services.vault.VaultPinVerifier;
import com.sergio.multidownload.utils.vault.VaultCrypto;

import org.json.JSONArray;

import java.util.Arrays;

/**
 * Entrada no Cofre pelo dialogo PIN: abrir com o PIN
 * existente ou criar (minimo 6 digitos), verificacao fora
 * da UI e sessao aberta so com PIN provado.
 */
public final class VaultPinEntryController {
    private final Activity activity;
    private final VaultSession session;
    private final VaultPinDialog pinDialogs;
    private final VaultPinLockout lockout;
    private final VaultPinVerifier verifier;
    private final VaultIndexStore indexStore;
    private final VaultOriginMatcher originMatcher;

    public VaultPinEntryController(Activity activity,
                                   VaultSession session,
                                   VaultPinDialog pinDialogs,
                                   VaultPinLockout lockout,
                                   VaultPinVerifier verifier,
                                   VaultIndexStore indexStore,
                                   VaultOriginMatcher originMatcher) {
        this.activity = activity;
        this.session = session;
        this.pinDialogs = pinDialogs;
        this.lockout = lockout;
        this.verifier = verifier;
        this.indexStore = indexStore;
        this.originMatcher = originMatcher;
    }

    /** Abre o dialogo PIN ao entrar/voltar ao Cofre trancado.
     *  Sem acesso ao armazenamento nao abre por cima do pedido
     *  de autorizacao: ao voltar das Definicoes, o onResume
     *  chama outra vez e ai ja abre. */
    public void maybeOpen() {
        if (session.pinPresent() || !session.isVisible()) return;
        if (pinDialogs.isShowing()) return;
        if (!StoragePaths.hasAccess()) return;
        showEntry();
    }

    /** Abrir/criar o Cofre pelo dialogo PIN personalizado.
     *  Erro (curto, nao coincide, errado, espera) fica no
     *  dialogo; sucesso fecha e mostra a lista. */
    public void showEntry() {
        if (session.unlocking()) return;
        if (session.moving()) {
            // Trancar dos Recentes a decorrer (verificar PIN/
            // encriptar): abrir agora carregava o indice antigo
            // e um Mover/Eliminar a seguir gravava por cima das
            // entradas novas do Trancar (originais ja apagados,
            // encriptados orfaos fora da lista).
            session.toast(activity.getString(
                    R.string.vault_locking));
            return;
        }
        if (!StoragePaths.hasAccess()) {
            // Sem autorizacao o indice em .private nao se ve:
            // abrir «vazio» aceitava qualquer PIN e um video
            // adicionado depois ficava com a chave errada. O
            // Cofre novo tambem nasce ja em .private.
            session.ensureStorageAccess();
            return;
        }
        boolean create = !indexStore.vaultExists();
        long waitMs = create ? 0 : lockout.pinLockRemainingMs();
        int idleLabel = create ? R.string.vault_create
                : R.string.vault_unlock;
        pinDialogs.show(create ? R.string.vault_create_pin
                        : R.string.vault_enter_pin,
                create ? activity.getString(
                        R.string.vault_no_recovery) : null,
                create, idleLabel, waitMs,
                (pd, entered, confirmEntered) -> {
                    if (session.unlocking()) return;
                    if (!create) {
                        long wait = lockout.pinLockRemainingMs();
                        if (wait > 0) {
                            pinDialogs.setError(pd,
                                    lockout.pinWaitMessage(wait));
                            session.showLocked();
                            return;
                        }
                    }
                    if (entered.length() < (create ? 6 : 4)) {
                        pinDialogs.setError(pd, activity.getString(
                                create ? R.string.vault_pin_short
                                        : R.string
                                                .vault_pin_incomplete));
                        return;
                    }
                    if (create
                            && !entered.equals(confirmEntered)) {
                        pinDialogs.setError(pd, activity.getString(
                                R.string.vault_pin_mismatch));
                        return;
                    }
                    pinDialogs.setError(pd, null);
                    session.setUnlocking(true);
                    pinDialogs.setBusy(pd, true,
                            R.string.vault_opening, idleLabel);
                    verifyPinEntry(pd, create, idleLabel,
                            entered.toCharArray());
                },
                null,
                () -> session.setUnlocking(false));
    }

    private void verifyPinEntry(VaultPinDialog.State pd, boolean create,
                                int idleLabel,
                                char[] candidate) {
        final int gen = session.generation();
        new Thread(() -> {
            long start = System.currentTimeMillis();
            byte[] key = null;
            try {
                // Sem migracao: o Cofre vive so em .private.
                if (StoragePaths.hasAccess()) {
                    StoragePaths.ensurePrivate();
                }
                JSONArray loaded;
                boolean recovered = false;
                if (create) {
                    VerifiedPin created =
                            verifier.createNewVault(candidate);
                    key = created.key;
                    loaded = created.index;
                } else {
                    VerifiedPin verified =
                            verifier.verifyExistingPin(candidate);
                    key = verified.key;
                    loaded = verified.index;
                    recovered = verified.recovered;
                    Log.d("MultiDownloader", "cofre abrir: "
                            + (System.currentTimeMillis() - start)
                            + "ms");
                }
                if (!create) {
                    // Registos dos Recentes cujo ficheiro foi
                    // eliminado por estar no Cofre (ex.: movido
                    // pelo Adicionar antes desta correcao) saem
                    // ja, em vez de ficarem riscados.
                    originMatcher.removeMissingRecentsInVault(loaded);
                }
                // PIN certo (ou criado): repoe contadores/escalao.
                lockout.resetPinFailures();
                if (gen != session.generation() || pd.externallyDismissed) {
                    Arrays.fill(candidate, '\0');
                    Arrays.fill(key, (byte) 0);
                    return;
                }
                session.setSession(candidate, key, loaded);
                final boolean wasRecovered = recovered;
                activity.runOnUiThread(() -> {
                    session.setUnlocking(false);
                    pinDialogs.close(pd);
                    session.showUnlocked();
                    if (wasRecovered) {
                        session.toast(activity.getString(
                                R.string.vault_index_recovered));
                    }
                });
            } catch (Exception e) {
                Arrays.fill(candidate, '\0');
                if (key != null) Arrays.fill(key, (byte) 0);
                // So PIN mesmo errado conta (hash/AEAD); erros de
                // acesso/ficheiro nao. Conta mesmo se o utilizador
                // saiu entretanto (gen mudou), para nao fugir a
                // espera saindo do ecra a meio da derivacao.
                final boolean wrongPin = !create && VaultCrypto.isWrongPin(e);
                final boolean changePending = !create
                        && VaultCrypto.isPinChangePending(e);
                final long lockMs = wrongPin
                        ? lockout.registerWrongPin() : 0;
                if (gen != session.generation() || pd.externallyDismissed) {
                    return;
                }
                final boolean noAccess = !create
                        && !StoragePaths.hasAccess();
                activity.runOnUiThread(() -> {
                    session.setUnlocking(false);
                    session.showLocked();
                    String error = lockMs > 0
                            ? lockout.pinWaitMessage(lockMs)
                            : wrongPin ? activity.getString(
                                    R.string
                                            .vault_wrong_pin_left,
                                    lockout.pinAttemptsLeft())
                            : activity.getString(changePending
                                    ? R.string
                                            .vault_pin_change_pending
                                    : noAccess
                                    ? R.string.vault_no_access
                                    : R.string
                                            .vault_pin_verify_failed);
                    pinDialogs.failed(pd, idleLabel, error, lockMs);
                });
            }
        }).start();
    }
}
