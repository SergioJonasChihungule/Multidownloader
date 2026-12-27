package com.sergio.multidownload.data.models;

import com.sergio.multidownload.utils.vault.VaultCrypto;

/** Salt candidato a derivacao: copia em .private e/ou
 *  prefs. Podem divergir (prefs limpas, copia antiga,
 *  migracao a meio): tenta-se cada um e o indice/
 *  verificador decide qual e o do Cofre. */
public final class SaltCandidate {
    public byte[] salt;
    public byte[] verifier;
    public int iterations = VaultCrypto.ITERATIONS;
    public byte[] key;
    public boolean verifierMatches;
    public boolean verifierMismatch;
}
