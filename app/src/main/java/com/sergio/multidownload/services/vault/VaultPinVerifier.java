package com.sergio.multidownload.services.vault;

import com.sergio.multidownload.services.vault.VaultKeyMetaStore;

import com.sergio.multidownload.services.vault.VaultIndexStore;

import android.util.Log;

import com.sergio.multidownload.data.models.KeyMeta;
import com.sergio.multidownload.data.models.SaltCandidate;
import com.sergio.multidownload.data.models.VerifiedPin;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.utils.vault.VaultCrypto;
import com.sergio.multidownload.utils.vault.VaultFileUtils;

import org.json.JSONArray;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Verificacao/criacao do PIN do Cofre e migracao de
 * iteracoes PBKDF2. Sem UI: devolve chave + indice
 * provados (VerifiedPin) ou lanca PIN errado.
 */
public final class VaultPinVerifier {
    private final VaultKeyMetaStore keyMeta;
    private final VaultIndexStore indexStore;

    public VaultPinVerifier(VaultKeyMetaStore keyMeta,
                            VaultIndexStore indexStore) {
        this.keyMeta = keyMeta;
        this.indexStore = indexStore;
    }

    /** Prova do PIN sem indice: hash antigo ou um orfao que
     *  desencripta com a chave derivada (1o bloco chega). */
    private boolean pinProven(char[] candidate, byte[] key) {
        try {
            String storedHash = keyMeta.prefs().getString("pin_hash", null);
            if (storedHash != null && key != null) {
                byte[] stored = VaultCrypto.unb64(storedHash);
                byte[] sha = MessageDigest.getInstance("SHA-256")
                        .digest(key);
                if (MessageDigest.isEqual(stored, key)
                        || MessageDigest.isEqual(stored, sha)) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        int tried = 0;
        for (File f : indexStore.orphanFiles()) {
            if (tried++ >= 24) break;
            try {
                if (VaultCrypto.canDecryptHead(f, candidate, key)) return true;
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    private List<SaltCandidate> saltCandidates() {
        List<SaltCandidate> out = new ArrayList<>();
        KeyMeta migrate = keyMeta.readMigrateMeta();
        if (migrate != null) {
            SaltCandidate c = new SaltCandidate();
            c.salt = migrate.salt;
            c.verifier = migrate.verifier;
            c.iterations = migrate.iterations;
            out.add(c);
        }
        KeyMeta meta = keyMeta.readKeyMeta();
        if (meta != null) {
            boolean duplicate = false;
            for (SaltCandidate c : out) {
                if (Arrays.equals(c.salt, meta.salt)
                        && c.iterations == meta.iterations) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                SaltCandidate c = new SaltCandidate();
                c.salt = meta.salt;
                c.verifier = meta.verifier;
                c.iterations = meta.iterations;
                out.add(c);
            }
        }
        byte[] fromPrefs = keyMeta.prefsSalt();
        if (fromPrefs != null) {
            boolean duplicate = false;
            int prefsIt = keyMeta.prefsIterations();
            for (SaltCandidate c : out) {
                if (Arrays.equals(c.salt, fromPrefs)
                        && c.iterations == prefsIt) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                SaltCandidate c = new SaltCandidate();
                c.salt = fromPrefs;
                c.iterations = prefsIt;
                out.add(c);
            }
        }
        return out;
    }

    /** UNICA verificacao do PIN existente (abrir o Cofre,
     *  Trancar e Partilhar): mesma derivacao e mesmo indice.
     *  O salt vem da copia em .private e/ou das prefs — apos
     *  limpar dados/desinstalar as prefs somem mas a copia
     *  fica junto aos encriptados, e o PIN existente volta a
     *  derivar a mesma chave em vez de se criar outra. O
     *  indice manda: hash/verificador desatualizado nunca
     *  rejeita um PIN que abre o indice, e gravar a migracao
     *  nunca faz falhar um PIN certo. Indice ilegivel
     *  (partido/ausente) com PIN provado (verificador, hash
     *  antigo ou orfao) recria indice vazio, preservando o
     *  partido e os encriptados orfaos. */
    public VerifiedPin verifyExistingPin(char[] candidate)
            throws Exception {
        KeyMeta changeMarker = keyMeta.readMigrateMeta();
        if (changeMarker != null
                && changeMarker.wrappedOldSecret != null) {
            // Alteracao de PIN interrompida: so o PIN novo
            // conclui (o marcador guarda o segredo antigo
            // encriptado com a chave nova). O PIN antigo nao
            // abre um Cofre a meio da re-encriptacao.
            return resumePinChange(candidate, changeMarker);
        }
        List<SaltCandidate> candidates = saltCandidates();
        if (candidates.isEmpty()) {
            // Sem salt em lado nenhum: so um indice v1 (salt
            // proprio dentro do ficheiro) ainda pode abrir
            // pelo PIN; a chave nova nasce desse PIN provado.
            candidates.add(new SaltCandidate());
        }
        boolean sawAeadFailure = false;
        boolean sawIndexFile = false;
        SaltCandidate proven = null;
        try {
            for (SaltCandidate c : candidates) {
                if (c.salt != null) {
                    c.key = VaultCrypto.derive(candidate, c.salt, 32,
                            c.iterations);
                    if (c.verifier != null) {
                        c.verifierMatches = MessageDigest.isEqual(
                                c.verifier,
                                VaultCrypto.keyVerifier(c.key, c.salt));
                        c.verifierMismatch =
                                !c.verifierMatches;
                    }
                }
                for (File enc : indexStore.indexCandidates()) {
                    if (!enc.isFile() || enc.length() <= 0) {
                        continue;
                    }
                    sawIndexFile = true;
                    try {
                        boolean[] oldFormat = new boolean[1];
                        byte[] data = VaultCrypto.decryptBytes(enc, candidate,
                                c.key, oldFormat);
                        JSONArray loaded = new JSONArray(
                                new String(data,
                                        StandardCharsets.UTF_8));
                        // PIN certo. Sem salt (indice v1 e prefs
                        // limpas): gera novo e regrava o indice
                        // com a chave nova; ficheiros v1 leem-se
                        // pelo PIN.
                        if (c.key == null) {
                            c.salt = VaultCrypto.random(16);
                            c.iterations = VaultCrypto.ITERATIONS;
                            c.key = VaultCrypto.derive(candidate, c.salt, 32);
                            oldFormat[0] = true;
                        }
                        if (c.iterations != VaultCrypto.ITERATIONS) {
                            VerifiedPin migrated =
                                    migrateIterations(candidate, c,
                                            loaded);
                            if (migrated != null) {
                                keyMeta.prefs().edit()
                                        .remove("pin_hash")
                                        .commit();
                                return migrated;
                            }
                            // Sem espaco para migrar agora:
                            // abre com a chave antiga e tenta
                            // outra vez no proximo PIN certo.
                        } else {
                            KeyMeta marker = keyMeta.readMigrateMeta();
                            if (marker != null && Arrays.equals(
                                    marker.salt, c.salt)) {
                                // Migracao concluiu e so faltou
                                // apagar o marcador.
                                keyMeta.migrateFile().delete();
                            }
                        }
                        boolean primary = enc.equals(new File(
                                StoragePaths.privateDir(), "index.enc"));
                        if (!primary || oldFormat[0]
                                || keyMeta.prefs().contains("pin_hash")) {
                            // Migracao/reparacao best-effort:
                            // falhar aqui NAO pode rejeitar o
                            // PIN certo.
                            try {
                                indexStore.saveIndexData(loaded, c.key);
                            } catch (Exception saveFailed) {
                                Log.w("MultiDownloader",
                                        "cofre migrar indice "
                                                + "falhou",
                                        saveFailed);
                            }
                        }
                        // Recupera prefs + copia em .private
                        // com o salt que provou abrir.
                        keyMeta.syncKeyMeta(c.salt, c.iterations, c.key);
                        keyMeta.prefs().edit().remove("pin_hash")
                                .commit();
                        VerifiedPin verified = new VerifiedPin();
                        verified.key = c.key;
                        verified.index = loaded;
                        c.key = null;
                        return verified;
                    } catch (javax.crypto.AEADBadTagException
                            aead) {
                        sawAeadFailure = true;
                    } catch (Exception e) {
                        Log.w("MultiDownloader",
                                "cofre indice ilegivel: "
                                        + enc.getName() + " "
                                        + e.getClass()
                                                .getSimpleName()
                                        + "/" + e.getMessage());
                    }
                }
                if (proven == null && (c.verifierMatches
                        || pinProven(candidate, c.key))) {
                    proven = c;
                }
            }
            // Nenhum indice abriu. Verificador que nao bate ou
            // AEAD em indice legivel = PIN errado a serio
            // (nunca recriar por cima), salvo PIN provado por
            // outro candidato/hash/orfao.
            boolean verifierMismatch = false;
            for (SaltCandidate c : candidates) {
                if (c.verifierMismatch) {
                    verifierMismatch = true;
                    break;
                }
            }
            if (proven == null && (verifierMismatch
                    || sawAeadFailure)) {
                throw new IllegalStateException("pin");
            }
            if (proven == null && !sawIndexFile
                    && !indexStore.orphanFiles().isEmpty()) {
                // Sem indice mas com encriptados: PIN errado
                // nao recria indice por cima dos orfaos.
                throw new IllegalStateException("pin");
            }
            SaltCandidate chosen = proven != null ? proven
                    : candidates.get(0);
            if (chosen.key == null) {
                // Sem salt e sem indice legivel: comeca com
                // este PIN (orfaos v2/v3 antigos preservados).
                chosen.salt = VaultCrypto.random(16);
                chosen.iterations = VaultCrypto.ITERATIONS;
                chosen.key = VaultCrypto.derive(candidate, chosen.salt, 32);
            }
            // Preserva o indice partido antes de recriar: nunca
            // destruir a unica copia nem os orfaos em silencio.
            File primary = new File(StoragePaths.privateDir(), "index.enc");
            if (primary.isFile() && primary.length() > 0) {
                try {
                    VaultFileUtils.copyFileSync(primary, new File(StoragePaths.privateDir(),
                            "index.corrupt.bak"));
                } catch (Exception ignored) {
                }
            }
            JSONArray empty = new JSONArray();
            if (chosen.iterations != VaultCrypto.ITERATIONS) {
                VerifiedPin migrated = migrateIterations(
                        candidate, chosen, empty);
                if (migrated != null) {
                    keyMeta.prefs().edit().remove("pin_hash").commit();
                    migrated.recovered = sawIndexFile
                            || !indexStore.orphanFiles().isEmpty();
                    return migrated;
                }
            }
            indexStore.saveIndexData(empty, chosen.key);
            keyMeta.syncKeyMeta(chosen.salt, chosen.iterations,
                    chosen.key);
            keyMeta.prefs().edit().remove("pin_hash").commit();
            Log.w("MultiDownloader",
                    "cofre indice recriado vazio (orfaos="
                            + indexStore.orphanFiles().size() + ", provado="
                            + (proven != null)
                            + ", haviaIndice=" + sawIndexFile
                            + ")");
            VerifiedPin verified = new VerifiedPin();
            verified.key = chosen.key;
            verified.index = empty;
            verified.recovered = sawIndexFile
                    || !indexStore.orphanFiles().isEmpty();
            chosen.key = null;
            return verified;
        } finally {
            for (SaltCandidate c : candidates) {
                if (c.key != null) {
                    Arrays.fill(c.key, (byte) 0);
                    c.key = null;
                }
            }
        }
    }


    /** Ha uma alteracao de PIN a meio (marcador com segredo
     *  antigo encriptado)? */
    public boolean pinChangePending() {
        KeyMeta marker = keyMeta.readMigrateMeta();
        return marker != null && marker.wrappedOldSecret != null;
    }

    /**
     * Alterar o PIN: a chave deriva directamente do PIN,
     * por isso ficheiros/capas/indice sao re-encriptados
     * com a chave nova (salt novo, PBKDF2 300k). O marcador
     * vault.migrate grava-se ANTES de tocar em ficheiros e
     * leva o segredo antigo (chave + PIN, este para os
     * ficheiros v1) encriptado com a chave nova: interromper
     * a meio nao perde nada, o proximo PIN novo conclui a
     * re-encriptacao (resumePinChange) e so entao o marcador
     * sai. Sem espaco para o maior ficheiro nem comeca.
     */
    public VerifiedPin changePin(char[] oldPin, byte[] oldKey,
                                 JSONArray index, char[] newPin)
            throws Exception {
        if (oldKey == null) throw new IllegalStateException("chave");
        if (Arrays.equals(oldPin, newPin)) {
            throw new IllegalStateException("pin-same");
        }
        if (keyMeta.readMigrateMeta() != null) {
            throw new IllegalStateException(pinChangePending()
                    ? "pin-change-pending" : "migracao");
        }
        StoragePaths.ensurePrivate();
        long largest = 0;
        for (File f : indexStore.orphanFiles()) {
            largest = Math.max(largest, f.length());
        }
        if (StoragePaths.privateDir().getUsableSpace()
                < largest + 16L * 1024 * 1024) {
            throw new IOException("sem espaco");
        }
        byte[] newSalt = VaultCrypto.random(16);
        byte[] newKey = VaultCrypto.derive(newPin, newSalt, 32,
                VaultCrypto.ITERATIONS);
        try {
            byte[] oldPinBytes = new String(oldPin)
                    .getBytes(StandardCharsets.UTF_8);
            byte[] secret = new byte[oldKey.length
                    + oldPinBytes.length];
            System.arraycopy(oldKey, 0, secret, 0, oldKey.length);
            System.arraycopy(oldPinBytes, 0, secret,
                    oldKey.length, oldPinBytes.length);
            Arrays.fill(oldPinBytes, (byte) 0);
            KeyMeta marker = new KeyMeta();
            marker.salt = newSalt;
            marker.iterations = VaultCrypto.ITERATIONS;
            marker.verifier = VaultCrypto.keyVerifier(newKey, newSalt);
            try {
                marker.wrappedOldSecret =
                        VaultCrypto.wrapSecret(secret, newKey);
            } finally {
                Arrays.fill(secret, (byte) 0);
            }
            KeyMeta prev = keyMeta.readKeyMeta();
            if (prev != null) {
                marker.failStage = prev.failStage;
                marker.failCount = prev.failCount;
                marker.lockUntil = prev.lockUntil;
            }
            keyMeta.writeKeyMetaTo(marker, keyMeta.migrateFile());
            return finishPinChange(oldPin, oldKey, index,
                    newSalt, newKey, VaultCrypto.ITERATIONS);
        } catch (Exception e) {
            Arrays.fill(newKey, (byte) 0);
            throw e;
        }
    }

    /** Retoma uma alteracao de PIN interrompida com o PIN
     *  novo. PIN antigo provado nao conta como errado nem
     *  abre: pede o novo. Outro PIN conta como errado. */
    private VerifiedPin resumePinChange(char[] candidate,
                                        KeyMeta marker)
            throws Exception {
        byte[] newKey = VaultCrypto.derive(candidate, marker.salt,
                32, marker.iterations);
        char[] oldPin = null;
        byte[] oldKey = null;
        try {
            boolean matches = marker.verifier != null
                    && MessageDigest.isEqual(marker.verifier,
                            VaultCrypto.keyVerifier(newKey,
                                    marker.salt));
            if (!matches) {
                Arrays.fill(newKey, (byte) 0);
                newKey = null;
                if (isOldPin(candidate)) {
                    throw new IllegalStateException(
                            "pin-change-pending");
                }
                throw new IllegalStateException("pin");
            }
            byte[] secret = VaultCrypto.unwrapSecret(
                    marker.wrappedOldSecret, newKey);
            try {
                if (secret.length <= 32) {
                    throw new IllegalStateException("formato");
                }
                oldKey = Arrays.copyOfRange(secret, 0, 32);
                oldPin = new String(secret, 32,
                        secret.length - 32,
                        StandardCharsets.UTF_8).toCharArray();
            } finally {
                Arrays.fill(secret, (byte) 0);
            }
            JSONArray index = loadIndexForChange(candidate, newKey,
                    oldPin, oldKey);
            return finishPinChange(oldPin, oldKey, index,
                    marker.salt, newKey, marker.iterations);
        } catch (Exception e) {
            if (newKey != null) Arrays.fill(newKey, (byte) 0);
            throw e;
        } finally {
            if (oldPin != null) Arrays.fill(oldPin, '\0');
            if (oldKey != null) Arrays.fill(oldKey, (byte) 0);
        }
    }

    /** O candidato e o PIN antigo (verificador/indice de
     *  antes da alteracao)? So para distinguir de um PIN
     *  simplesmente errado durante a retoma. */
    private boolean isOldPin(char[] candidate) {
        List<SaltCandidate> olds = new ArrayList<>();
        KeyMeta meta = keyMeta.readKeyMeta();
        if (meta != null) {
            SaltCandidate c = new SaltCandidate();
            c.salt = meta.salt;
            c.verifier = meta.verifier;
            c.iterations = meta.iterations;
            olds.add(c);
        }
        byte[] fromPrefs = keyMeta.prefsSalt();
        if (fromPrefs != null) {
            SaltCandidate c = new SaltCandidate();
            c.salt = fromPrefs;
            c.iterations = keyMeta.prefsIterations();
            olds.add(c);
        }
        for (SaltCandidate c : olds) {
            byte[] key = null;
            try {
                key = VaultCrypto.derive(candidate, c.salt, 32,
                        c.iterations);
                if (c.verifier != null && MessageDigest.isEqual(
                        c.verifier,
                        VaultCrypto.keyVerifier(key, c.salt))) {
                    return true;
                }
                for (File enc : indexStore.indexCandidates()) {
                    if (!enc.isFile() || enc.length() <= 0) continue;
                    try {
                        byte[] data = VaultCrypto.decryptBytes(enc,
                                candidate, key, null);
                        new JSONArray(new String(data,
                                StandardCharsets.UTF_8));
                        return true;
                    } catch (Exception ignored) {
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (key != null) Arrays.fill(key, (byte) 0);
            }
        }
        return false;
    }

    /** Indice durante a alteracao: ja com a chave nova (se a
     *  interrupcao foi depois de gravar) ou ainda com a
     *  antiga. Ilegivel dos dois lados nao recria vazio por
     *  cima: falha e o marcador fica para retomar. */
    private JSONArray loadIndexForChange(char[] newPin, byte[] newKey,
                                         char[] oldPin, byte[] oldKey)
            throws Exception {
        for (File enc : indexStore.indexCandidates()) {
            if (!enc.isFile() || enc.length() <= 0) continue;
            try {
                byte[] data = VaultCrypto.decryptBytes(enc, newPin,
                        newKey, null);
                return new JSONArray(new String(data,
                        StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
            try {
                byte[] data = VaultCrypto.decryptBytes(enc, oldPin,
                        oldKey, null);
                return new JSONArray(new String(data,
                        StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
        }
        throw new IOException("indice da alteracao de PIN");
    }

    /** Re-encripta o que falta, grava indice/backup com a
     *  chave nova, sincroniza vault.key/prefs e apaga o
     *  marcador. Copias antigas do indice (backup/corrompido/
     *  legados) nao ficam abríveis com o PIN antigo. */
    private VerifiedPin finishPinChange(char[] oldPin, byte[] oldKey,
                                        JSONArray index,
                                        byte[] newSalt, byte[] newKey,
                                        int iterations)
            throws Exception {
        List<File> files = indexStore.orphanFiles();
        for (File f : files) {
            if (VaultCrypto.alreadyMigrated(f, newKey)) continue;
            reencryptFile(f, oldPin, oldKey, newKey);
        }
        indexStore.saveIndexData(index, newKey);
        try {
            VaultFileUtils.copyFileSync(new File(
                    StoragePaths.privateDir(), "index.enc"),
                    new File(StoragePaths.privateDir(), "index.bak"));
        } catch (Exception ignored) {
        }
        new File(StoragePaths.privateDir(), "index.corrupt.bak")
                .delete();
        List<File> candidates = indexStore.indexCandidates();
        for (int i = 2; i < candidates.size(); i++) {
            candidates.get(i).delete();
        }
        keyMeta.syncKeyMeta(newSalt, iterations, newKey);
        keyMeta.migrateFile().delete();
        Log.d("MultiDownloader", "cofre PIN alterado ("
                + files.size() + " ficheiros re-encriptados)");
        VerifiedPin verified = new VerifiedPin();
        verified.key = newKey;
        verified.index = index;
        return verified;
    }

    /**
     * Migracao para 300k no primeiro PIN certo: a chave
     * antiga encripta directamente ficheiros/capas/indice,
     * por isso tudo e re-encriptado com a chave nova (salt
     * novo). Retomavel: o marcador vault.migrate (salt novo)
     * grava-se antes de tocar em ficheiros; cada ficheiro
     * re-encripta para temporario + rename atomico e os ja
     * migrados reconhecem-se pelo 1o bloco AEAD com a chave
     * nova; o indice migra no fim. Interromper a meio nao
     * perde nada: o proximo PIN certo retoma do marcador.
     * Sem espaco para o maior ficheiro nem comecar: devolve
     * null e o Cofre abre com a chave antiga (tenta depois).
     * Ja com marcador, falhar lanca: dados seguros e a
     * retoma fica para a proxima tentativa.
     */
    private VerifiedPin migrateIterations(char[] candidate,
                                      SaltCandidate old,
                                      JSONArray index)
            throws Exception {
        KeyMeta marker = keyMeta.readMigrateMeta();
        boolean resuming = marker != null;
        byte[] newSalt = resuming ? marker.salt : VaultCrypto.random(16);
        byte[] newKey = VaultCrypto.derive(candidate, newSalt, 32,
                VaultCrypto.ITERATIONS);
        // Migracao interrompida para outro alvo (ex.: 600k
        // antes desta versao): alguns ficheiros ja estao com
        // a chave do marcador; derivar essa tambem para os
        // re-encriptar a partir dela, sem os perder.
        byte[] markerKey = resuming
                && marker.iterations != VaultCrypto.ITERATIONS
                ? VaultCrypto.derive(candidate, marker.salt, 32,
                        marker.iterations)
                : null;
        try {
            List<File> files = indexStore.orphanFiles();
            if (!resuming) {
                long largest = 0;
                for (File f : files) {
                    largest = Math.max(largest, f.length());
                }
                if (StoragePaths.privateDir().getUsableSpace()
                        < largest + 16L * 1024 * 1024) {
                    Log.w("MultiDownloader",
                            "cofre migracao iteracoes adiada: "
                                    + "sem espaco");
                    Arrays.fill(newKey, (byte) 0);
                    return null;
                }
                KeyMeta meta = new KeyMeta();
                meta.salt = newSalt;
                meta.iterations = VaultCrypto.ITERATIONS;
                meta.verifier = VaultCrypto.keyVerifier(newKey, newSalt);
                KeyMeta prev = keyMeta.readKeyMeta();
                if (prev != null) {
                    meta.failStage = prev.failStage;
                    meta.failCount = prev.failCount;
                    meta.lockUntil = prev.lockUntil;
                }
                keyMeta.writeKeyMetaTo(meta, keyMeta.migrateFile());
            }
            for (File f : files) {
                if (VaultCrypto.alreadyMigrated(f, newKey)) continue;
                byte[] sourceKey = old.key;
                if (markerKey != null
                        && VaultCrypto.alreadyMigrated(f, markerKey)) {
                    sourceKey = markerKey;
                }
                reencryptFile(f, candidate, sourceKey, newKey);
            }
            indexStore.saveIndexData(index, newKey);
            // Backup do indice com a chave nova por cima do
            // antigo: um index.bak a 120k anulava o reforco.
            try {
                VaultFileUtils.copyFileSync(new File(StoragePaths.privateDir(), "index.enc"),
                        new File(StoragePaths.privateDir(), "index.bak"));
            } catch (Exception ignored) {
            }
            new File(StoragePaths.privateDir(), "index.corrupt.bak").delete();
            keyMeta.syncKeyMeta(newSalt, VaultCrypto.ITERATIONS, newKey);
            keyMeta.migrateFile().delete();
            Log.d("MultiDownloader",
                    "cofre migrado para PBKDF2 300k ("
                            + files.size() + " ficheiros)");
            VerifiedPin verified = new VerifiedPin();
            verified.key = newKey;
            verified.index = index;
            if (old.key != null) {
                Arrays.fill(old.key, (byte) 0);
                old.key = null;
            }
            return verified;
        } catch (Exception e) {
            Arrays.fill(newKey, (byte) 0);
            throw e;
        } finally {
            if (markerKey != null) {
                Arrays.fill(markerKey, (byte) 0);
            }
        }
    }

    /** Re-encripta um ficheiro em streaming (sem texto limpo
     *  em disco): desencripta com a chave antiga para um
     *  pipe, encripta v3 com a nova para temporario e so
     *  depois rename por cima do original. */
    private void reencryptFile(File enc, char[] pin,
                               byte[] oldKey, byte[] newKey)
            throws Exception {
        File tmp = new File(StoragePaths.privateDir(), enc.getName()
                + ".migrate.tmp");
        java.io.PipedInputStream pipeIn =
                new java.io.PipedInputStream(64 * 1024);
        java.io.PipedOutputStream pipeOut =
                new java.io.PipedOutputStream(pipeIn);
        Exception[] decryptError = new Exception[1];
        Thread decryptor = new Thread(() -> {
            try (InputStream in = new FileInputStream(enc)) {
                VaultCrypto.decryptStream(in, pipeOut, pin, oldKey, null,
                        null, -1);
            } catch (Exception e) {
                decryptError[0] = e;
            } finally {
                try {
                    pipeOut.close();
                } catch (Exception ignored) {
                }
            }
        });
        decryptor.start();
        try {
            VaultCrypto.encryptStreamKey(pipeIn, tmp, newKey);
        } catch (Exception e) {
            try {
                pipeIn.close();
            } catch (Exception ignored) {
            }
            decryptor.join();
            tmp.delete();
            throw decryptError[0] != null
                    ? decryptError[0] : e;
        }
        decryptor.join();
        if (decryptError[0] != null) {
            tmp.delete();
            throw decryptError[0];
        }
        if (!tmp.isFile() || tmp.length() <= 0) {
            tmp.delete();
            throw new IOException("migracao " + enc.getName());
        }
        VaultFileUtils.moveFileSync(tmp, enc);
        tmp.delete();
    }

    /** Cria a chave do Cofre: copia da derivacao em .private
     *  primeiro, depois o indice vazio. Se o indice falhar
     *  sem deixar rasto, desfaz copia e prefs; se o processo
     *  morrer a meio, a copia fica e o mesmo PIN recupera
     *  (verifyExistingPin recria o indice). Nunca indice
     *  encriptado sem o salt que o abre. Usado ao abrir o
     *  Cofre e no Trancar quando ainda nao ha chave. */
    public VerifiedPin createNewVault(char[] candidate)
            throws Exception {
        StoragePaths.ensurePrivate();
        if (indexStore.vaultExists()) {
            // Ja ha Cofre (ex.: repeticao interna apos uma
            // criacao a meio, ou copia recuperada): o PIN
            // tem de ser o existente, nao nasce outro por
            // cima dos encriptados.
            return verifyExistingPin(candidate);
        }
        byte[] salt = VaultCrypto.random(16);
        byte[] key = VaultCrypto.derive(candidate, salt, 32);
        JSONArray empty = new JSONArray();
        try {
            KeyMeta meta = new KeyMeta();
            meta.salt = salt;
            meta.verifier = VaultCrypto.keyVerifier(key, salt);
            keyMeta.writeKeyMeta(meta);
            keyMeta.prefs().edit()
                    .putString("pin_salt", VaultCrypto.b64(salt))
                    .putInt("pin_iterations", VaultCrypto.ITERATIONS)
                    .remove("pin_hash")
                    .commit();
            indexStore.saveIndexData(empty, key);
        } catch (Exception e) {
            File primary = new File(StoragePaths.privateDir(), "index.enc");
            if (!primary.isFile() || primary.length() <= 0) {
                // Sem indice nem encriptados: desfaz tudo para
                // a proxima tentativa poder criar do zero.
                keyMeta.keyMetaFile().delete();
                keyMeta.keyMetaBakFile().delete();
                keyMeta.prefs().edit().remove("pin_salt").commit();
            }
            Arrays.fill(key, (byte) 0);
            throw e;
        }
        VerifiedPin verified = new VerifiedPin();
        verified.key = key;
        verified.index = empty;
        return verified;
    }
}
