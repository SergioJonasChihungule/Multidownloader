package com.sergio.multidownload.data.models;

import com.sergio.multidownload.utils.vault.VaultCrypto;

public final class KeyMeta {
    public byte[] salt;
    public byte[] verifier; // null = copia so do salt (migracao)
    public int iterations = VaultCrypto.ITERATIONS;
    public int failStage;
    public int failCount;
    public long lockUntil;
    public boolean legacy; // v1 sem MAC: reescrever em v2
    public boolean stateTampered; // MAC v2 nao bate
    // So no marcador vault.migrate de uma alteracao de PIN:
    // segredo antigo (chave + PIN, para ficheiros v1)
    // encriptado com a chave nova. Nunca em claro; o
    // marcador apaga-se quando a re-encriptacao conclui.
    public byte[] wrappedOldSecret;
}
