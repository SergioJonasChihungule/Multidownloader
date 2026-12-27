package com.sergio.multidownload.ui.vault;

import android.app.Activity;

import com.sergio.multidownload.R;
import com.sergio.multidownload.data.models.VerifiedPin;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.services.vault.VaultPinLockout;
import com.sergio.multidownload.services.vault.VaultPinVerifier;
import com.sergio.multidownload.utils.vault.VaultCrypto;

import org.json.JSONArray;

import java.io.IOException;
import java.util.Arrays;

/**
 * Alterar o PIN do Cofre (menu de opcoes do Cofre aberto):
 * dialogo PIN atual / PIN novo / confirmar PIN novo. O PIN
 * atual prova-se pela verificacao unica (com o bloqueio
 * escalonado: errado conta, certo repoe) e o Cofre inteiro
 * re-encripta com a chave nova; interrupcao retoma com o
 * PIN novo (ver VaultPinVerifier.changePin).
 */
public final class VaultChangePinController {
    private final Activity activity;
    private final VaultSession session;
    private final VaultPinDialog pinDialogs;
    private final VaultPinLockout lockout;
    private final VaultPinVerifier verifier;

    public VaultChangePinController(Activity activity,
                                    VaultSession session,
                                    VaultPinDialog pinDialogs,
                                    VaultPinLockout lockout,
                                    VaultPinVerifier verifier) {
        this.activity = activity;
        this.session = session;
        this.pinDialogs = pinDialogs;
        this.lockout = lockout;
        this.verifier = verifier;
    }

    public void show() {
        if (!session.pinPresent() || session.selectionBusy()
                || session.unlocking()) {
            return;
        }
        if (session.moving()) {
            session.toast(activity.getString(R.string.vault_locking));
            return;
        }
        if (!StoragePaths.hasAccess()) {
            session.ensureStorageAccess();
            return;
        }
        pinDialogs.showChangePin(lockout.pinLockRemainingMs(),
                this::submit, null, null);
    }

    private void submit(VaultPinDialog.State pd, String current,
                        String newPin, String confirmNew) {
        if (session.moving()) return;
        long wait = lockout.pinLockRemainingMs();
        if (wait > 0) {
            pinDialogs.setError(pd, lockout.pinWaitMessage(wait));
            return;
        }
        if (current.length() < 4) {
            pinDialogs.setError(pd, activity.getString(
                    R.string.vault_pin_incomplete));
            return;
        }
        if (newPin.length() < 6) {
            pinDialogs.setError(pd, activity.getString(
                    R.string.vault_pin_short));
            return;
        }
        if (!newPin.equals(confirmNew)) {
            pinDialogs.setError(pd, activity.getString(
                    R.string.vault_pin_mismatch));
            return;
        }
        if (newPin.equals(current)) {
            pinDialogs.setError(pd, activity.getString(
                    R.string.vault_pin_same));
            return;
        }
        pinDialogs.setError(pd, null);
        // moving: lista/picker/entrada ficam parados enquanto
        // re-encripta (e se sair da app, a entrada espera).
        session.setMoving(true);
        pinDialogs.setBusy(pd, true, R.string.vault_changing_pin,
                R.string.vault_change_pin);
        change(pd, current.toCharArray(), newPin.toCharArray());
    }

    private void change(VaultPinDialog.State pd, char[] current,
                        char[] newPin) {
        final int gen = session.generation();
        new Thread(() -> {
            byte[] verifiedKey = null;
            JSONArray verifiedIndex = null;
            byte[] changedKey = null;
            JSONArray changedIndex = null;
            try {
                StoragePaths.ensurePrivate();
                VerifiedPin verified =
                        verifier.verifyExistingPin(current);
                verifiedKey = verified.key;
                verifiedIndex = verified.index;
                // PIN atual certo: repoe contadores/escalao.
                lockout.resetPinFailures();
                VerifiedPin changed = verifier.changePin(current,
                        verifiedKey, verifiedIndex, newPin);
                changedKey = changed.key;
                changedIndex = changed.index;
                Arrays.fill(current, '\0'); // PIN antigo ja nao serve
                final byte[] keyForSession = changedKey;
                final JSONArray indexForSession = changedIndex;
                changedKey = null; // posse passa para a UI
                activity.runOnUiThread(() -> {
                    session.setMoving(false);
                    if (gen == session.generation()
                            && session.pinPresent()
                            && !pd.externallyDismissed) {
                        session.setSession(newPin, keyForSession,
                                indexForSession);
                        pinDialogs.close(pd);
                        session.showUnlocked();
                        session.toast(activity.getString(
                                R.string.vault_pin_changed));
                    } else {
                        // Saiu/trancou a meio: o Cofre ja esta
                        // com o PIN novo e a sessao fica trancada.
                        Arrays.fill(newPin, '\0');
                        Arrays.fill(keyForSession, (byte) 0);
                    }
                });
            } catch (Exception e) {
                final boolean wrongPin = VaultCrypto.isWrongPin(e);
                final long lockMs = wrongPin
                        ? lockout.registerWrongPin() : 0;
                final boolean pending = verifier.pinChangePending();
                final boolean noSpace = e instanceof IOException
                        && "sem espaco".equals(e.getMessage());
                final byte[] keyForSession = verifiedKey;
                final JSONArray indexForSession = verifiedIndex;
                verifiedKey = null; // posse passa para a UI
                activity.runOnUiThread(() -> {
                    session.setMoving(false);
                    boolean currentSession = gen == session.generation()
                            && session.pinPresent()
                            && !pd.externallyDismissed;
                    if (pending) {
                        // Re-encriptacao a meio: nao usar a
                        // sessao antiga sobre ficheiros ja com
                        // a chave nova. Tranca; abrir com o PIN
                        // novo conclui a alteracao.
                        if (keyForSession != null) {
                            Arrays.fill(keyForSession, (byte) 0);
                        }
                        Arrays.fill(current, '\0');
                        Arrays.fill(newPin, '\0');
                        if (currentSession) {
                            pinDialogs.close(pd);
                            session.lock();
                            session.showLocked();
                            session.toast(activity.getString(
                                    R.string
                                            .vault_change_pin_interrupted));
                        }
                        return;
                    }
                    if (!currentSession) {
                        if (keyForSession != null) {
                            Arrays.fill(keyForSession, (byte) 0);
                        }
                        Arrays.fill(current, '\0');
                        Arrays.fill(newPin, '\0');
                        return;
                    }
                    if (keyForSession != null) {
                        // A verificacao pode ter migrado
                        // iteracoes: a sessao fica com a chave
                        // provada, nao com a antiga.
                        session.setSession(current, keyForSession,
                                indexForSession);
                    } else {
                        Arrays.fill(current, '\0');
                    }
                    Arrays.fill(newPin, '\0');
                    String error = lockMs > 0
                            ? lockout.pinWaitMessage(lockMs)
                            : wrongPin ? activity.getString(
                                    R.string.vault_wrong_pin_left,
                                    lockout.pinAttemptsLeft())
                            : noSpace ? activity.getString(
                                    R.string.vault_no_space_change)
                            : activity.getString(
                                    R.string.vault_change_pin_failed);
                    pinDialogs.failed(pd, R.string.vault_change_pin,
                            error, lockMs);
                });
            } finally {
                if (verifiedKey != null) {
                    Arrays.fill(verifiedKey, (byte) 0);
                }
                if (changedKey != null) {
                    Arrays.fill(changedKey, (byte) 0);
                }
            }
        }).start();
    }
}
