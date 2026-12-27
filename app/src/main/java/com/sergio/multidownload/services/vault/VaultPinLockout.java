package com.sergio.multidownload.services.vault;

import com.sergio.multidownload.services.vault.VaultKeyMetaStore;

import android.content.Context;
import android.content.SharedPreferences;

import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.vault.VaultPinPolicy;

/**
 * Bloqueio por tentativas erradas do PIN, escalonado e
 * persistido (prefs + copia em .private via VaultKeyMetaStore).
 * O monitor e o do VaultController, como antes: os metodos
 * synchronized originais sincronizavam nele.
 */
public final class VaultPinLockout {
    private final Context context;
    private final VaultKeyMetaStore keyMeta;
    private final Object lock;

    public VaultPinLockout(Context context,
                           VaultKeyMetaStore keyMeta,
                           Object lock) {
        this.context = context;
        this.keyMeta = keyMeta;
        this.lock = lock;
    }

    public int pinStage() {
        keyMeta.restoreLockoutFromKeyMeta();
        return Math.max(0, Math.min(VaultPinPolicy.FAIL_LIMITS.length - 1,
                keyMeta.prefs().getInt("pin_fail_stage", 0)));
    }

    /** Ms de espera restantes pela hora do sistema; 0 = livre.
     *  Espera expirada limpa o fim guardado (escalao fica ate
     *  ao PIN certo). Sem thread: so compara horas. */
    public long pinLockRemainingMs() {
        synchronized (lock) {
            keyMeta.restoreLockoutFromKeyMeta();
            long until = keyMeta.prefs().getLong("pin_lock_until", 0);
            if (until == 0) return 0;
            long remaining = until - System.currentTimeMillis();
            if (remaining <= 0) {
                keyMeta.prefs().edit().remove("pin_lock_until").commit();
                return 0;
            }
            return remaining;
        }
    }

    /** Regista PIN errado; devolve ms de espera se bloqueou. */
    public long registerWrongPin() {
        synchronized (lock) {
            long remaining = pinLockRemainingMs();
            if (remaining > 0) return remaining; // nao prolonga
            int stage = pinStage();
            int count = keyMeta.prefs().getInt("pin_fail_count", 0) + 1;
            if (count >= VaultPinPolicy.FAIL_LIMITS[stage]) {
                long lockMs = VaultPinPolicy.LOCK_MS[stage];
                int nextStage = Math.min(stage + 1,
                        VaultPinPolicy.FAIL_LIMITS.length - 1);
                long until = System.currentTimeMillis() + lockMs;
                keyMeta.prefs().edit()
                        .putInt("pin_fail_stage", nextStage)
                        .putInt("pin_fail_count", 0)
                        .putLong("pin_lock_until", until)
                        .commit();
                keyMeta.persistLockoutToKeyMeta(nextStage, 0, until);
                return lockMs;
            }
            keyMeta.prefs().edit().putInt("pin_fail_count", count).commit();
            keyMeta.persistLockoutToKeyMeta(stage, count, 0);
            return 0;
        }
    }

    public int pinAttemptsLeft() {
        synchronized (lock) {
            keyMeta.restoreLockoutFromKeyMeta();
            return Math.max(0, VaultPinPolicy.FAIL_LIMITS[pinStage()]
                    - keyMeta.prefs().getInt("pin_fail_count", 0));
        }
    }

    /** PIN certo: contadores e escalao repostos. */
    public void resetPinFailures() {
        synchronized (lock) {
            keyMeta.restoreLockoutFromKeyMeta();
            SharedPreferences prefs = keyMeta.prefs();
            if (prefs.contains("pin_fail_stage")
                    || prefs.contains("pin_fail_count")
                    || prefs.contains("pin_lock_until")) {
                prefs.edit().remove("pin_fail_stage")
                        .remove("pin_fail_count")
                        .remove("pin_lock_until").commit();
            }
            keyMeta.persistLockoutToKeyMeta(0, 0, 0);
        }
    }

    public String pinWaitMessage(long waitMs) {
        long minutes = Math.max(1,
                (waitMs + 59_999) / 60_000); // arredonda p/ cima
        String span;
        if (minutes < 60) {
            span = context.getString(
                    R.string.vault_wait_minutes, minutes);
        } else if (minutes % 60 == 0) {
            span = context.getString(
                    R.string.vault_wait_hours, minutes / 60);
        } else {
            span = context.getString(
                    R.string.vault_wait_hours_minutes,
                    minutes / 60, minutes % 60);
        }
        return context.getString(R.string.vault_pin_wait, span);
    }
}
