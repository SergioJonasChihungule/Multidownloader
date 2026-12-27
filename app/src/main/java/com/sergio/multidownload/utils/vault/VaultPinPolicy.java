package com.sergio.multidownload.utils.vault;

/** Politica de bloqueio do PIN do Cofre (escaloes). */
public final class VaultPinPolicy {
    // Bloqueio por tentativas erradas, escalonado: 3 erradas
    // -> 10 min, depois 2 -> 30 min, depois 1 -> 5 h (e repete
    // 1 -> 5 h). O fim da espera e a hora do sistema
    // (System.currentTimeMillis) guardada nas prefs: sem thread
    // a contar, sobrevive a fechar a app/reiniciar; o tempo
    // restante recalcula-se ao abrir/resume. PIN certo repoe.
    public static final int[] FAIL_LIMITS = {3, 2, 1};
    public static final long[] LOCK_MS = {
            10L * 60 * 1000, 30L * 60 * 1000,
            5L * 60 * 60 * 1000};

    private VaultPinPolicy() { }
}
