package com.sergio.multidownload.services.vault;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.sergio.multidownload.data.models.KeyMeta;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.utils.vault.VaultCrypto;
import com.sergio.multidownload.utils.vault.VaultFileUtils;
import com.sergio.multidownload.utils.vault.VaultPinPolicy;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

// ---------------- copia da derivacao em .private
// vault.key guarda apenas o necessario para derivar outra
// vez com o PIN: salt, iteracoes e um verificador HMAC da
// chave derivada. Sem PIN/chave em claro, quem le o
// ficheiro continua a precisar do PIN (PBKDF2 300k), tal
// como ja precisava para o indice encriptado ao lado.
// O estado fail/lock leva MAC (v2) com chave derivada do
// verificador+salt: adulterar contadores/prazos sem
// recalcular o MAC e detetado e tratado como bloqueio
// maximo, sem perder salt/verificador (recuperacao fica).
// Sem segredo fora do ficheiro (Keystore destruiria a
// recuperacao apos limpar dados/desinstalar) um atacante
// com o ficheiro e o algoritmo pode recalcular o MAC:
// e integridade contra adulteracao ingenua/corrupcao,
// nao uma fronteira nova contra extracao offline.
public final class VaultKeyMetaStore {
    private final Context context;
    private final Object keyMetaLock = new Object();
    private boolean lockoutRestoredFromKeyMeta;

    public VaultKeyMetaStore(Context context) {
        this.context = context;
    }

    public SharedPreferences prefs() {
        return context.getSharedPreferences("multidownload_vault",
                Context.MODE_PRIVATE);
    }

    public boolean hasPin() {
        return prefs().contains("pin_salt")
                || readKeyMeta() != null;
    }

    public File keyMetaFile() {
        return new File(StoragePaths.privateDir(), "vault.key");
    }

    public File keyMetaBakFile() {
        return new File(StoragePaths.privateDir(), "vault.key.bak");
    }

    /** Marcador de migracao a meio (iteracoes ou alteracao
     *  de PIN): salt novo ja gravado antes de tocar em
     *  qualquer ficheiro, para uma interrupcao retomar com
     *  a chave nova. Na alteracao de PIN leva tambem o
     *  segredo antigo encriptado com a chave nova. */
    public File migrateFile() {
        return new File(StoragePaths.privateDir(), "vault.migrate");
    }

    public KeyMeta readMigrateMeta() {
        synchronized (keyMetaLock) {
            return readKeyMetaFile(migrateFile());
        }
    }

    public KeyMeta readKeyMeta() {
        synchronized (keyMetaLock) {
            KeyMeta meta = readKeyMetaFile(keyMetaFile());
            File bak = keyMetaBakFile();
            if (meta != null) {
                // Legado: .bak permanente removido assim que o
                // primario le bem (superficie duplicada fora) e
                // v1 sem MAC reescrito em v2 na hora, best-effort
                // (falhar a gravar nunca bloqueia a leitura).
                if (meta.legacy) {
                    try {
                        writeKeyMeta(meta);
                        meta.legacy = false;
                    } catch (Exception ignored) {
                        if (bak.isFile()) bak.delete();
                    }
                } else if (bak.isFile()) {
                    bak.delete();
                }
                return meta;
            }
            // Primario ilegivel: um .bak legado ainda pode
            // salvar a recuperacao uma ultima vez; reescreve
            // em v2 atomico e apaga o .bak.
            meta = readKeyMetaFile(bak);
            if (meta != null) {
                try {
                    writeKeyMeta(meta);
                } catch (Exception ignored) {
                    // Leitura vale na mesma; proxima escrita
                    // volta a tentar e so entao apaga o .bak.
                }
            }
            return meta;
        }
    }

    private KeyMeta readKeyMetaFile(File file) {
        try {
            if (!file.isFile() || file.length() <= 0
                    || file.length() > 64 * 1024) {
                return null;
            }
            byte[] bytes = new byte[(int) file.length()];
            try (InputStream in = new FileInputStream(file)) {
                VaultFileUtils.readFully(in, bytes);
            }
            JSONObject json = new JSONObject(new String(bytes,
                    StandardCharsets.UTF_8));
            int version = json.optInt("v", 0);
            if (version < 1 || version > 3) return null;
            KeyMeta meta = new KeyMeta();
            meta.salt = VaultCrypto.unb64(json.optString("salt", ""));
            if (meta.salt.length < 8) return null;
            meta.iterations = json.optInt("iterations",
                    VaultCrypto.ITERATIONS);
            if (meta.iterations < 10_000
                    || meta.iterations > 2_000_000) {
                return null;
            }
            String verifier = json.optString("verifier", "");
            if (!verifier.isEmpty()) {
                meta.verifier = VaultCrypto.unb64(verifier);
                if (meta.verifier.length != 32) return null;
            }
            meta.failStage = Math.max(0, Math.min(
                    VaultPinPolicy.FAIL_LIMITS.length - 1,
                    json.optInt("fail_stage", 0)));
            meta.failCount = Math.max(0,
                    json.optInt("fail_count", 0));
            meta.lockUntil = Math.max(0,
                    json.optLong("lock_until", 0));
            String wrapped = json.optString(
                    "wrapped_old_secret", "");
            if (!wrapped.isEmpty()) {
                meta.wrappedOldSecret = VaultCrypto.unb64(wrapped);
                if (meta.wrappedOldSecret.length <= 12 + 16) {
                    return null;
                }
            }
            meta.legacy = version == 1;
            if (version >= 2) {
                byte[] storedMac = VaultCrypto.unb64(
                        json.optString("state_mac", ""));
                byte[] expected = keyMetaStateMac(meta);
                if (storedMac.length != expected.length
                        || !MessageDigest.isEqual(
                                storedMac, expected)) {
                    // Nao rejeitar salt/verificador (seria
                    // perder a recuperacao): estado adulterado
                    // vale bloqueio maximo a partir de agora.
                    meta.stateTampered = true;
                    meta.failStage =
                            VaultPinPolicy.FAIL_LIMITS.length - 1;
                    meta.failCount = 0;
                    meta.lockUntil = System.currentTimeMillis()
                            + VaultPinPolicy.LOCK_MS[meta.failStage];
                }
            }
            return meta;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Grava vault.key atomicamente (tmp+fsync+rename), sem
     *  .bak permanente; um .bak legado sai apos o primario
     *  ficar gravado. */
    public void writeKeyMeta(KeyMeta meta) throws Exception {
        writeKeyMetaTo(meta, keyMetaFile());
    }

    public void writeKeyMetaTo(KeyMeta meta, File dest)
            throws Exception {
        synchronized (keyMetaLock) {
            StoragePaths.ensurePrivate();
            JSONObject json = new JSONObject();
            json.put("v", meta.wrappedOldSecret == null ? 2 : 3);
            json.put("kdf", "PBKDF2WithHmacSHA256");
            json.put("iterations", meta.iterations);
            json.put("salt", VaultCrypto.b64(meta.salt));
            if (meta.verifier != null) {
                json.put("verifier", VaultCrypto.b64(meta.verifier));
            }
            if (meta.wrappedOldSecret != null) {
                json.put("wrapped_old_secret",
                        VaultCrypto.b64(meta.wrappedOldSecret));
            }
            json.put("fail_stage", meta.failStage);
            json.put("fail_count", meta.failCount);
            json.put("lock_until", meta.lockUntil);
            json.put("state_mac", VaultCrypto.b64(keyMetaStateMac(meta)));
            byte[] bytes = json.toString()
                    .getBytes(StandardCharsets.UTF_8);
            File tmp = new File(StoragePaths.privateDir(), dest.getName()
                    + ".tmp."
                    + Thread.currentThread().getId() + "."
                    + System.nanoTime());
            try {
                try (FileOutputStream fos =
                             new FileOutputStream(tmp)) {
                    fos.write(bytes);
                    fos.flush();
                    fos.getFD().sync();
                }
                VaultFileUtils.moveFileSync(tmp, dest);
                // fsync da pasta: o rename tambem sobrevive a
                // falha de energia. Best-effort no armazenamento
                // partilhado (pode nao suportar).
                try {
                    java.io.FileDescriptor dirFd =
                            android.system.Os.open(
                                    StoragePaths.privateDir().getAbsolutePath(),
                                    android.system.OsConstants
                                            .O_RDONLY, 0);
                    try {
                        android.system.Os.fsync(dirFd);
                    } finally {
                        android.system.Os.close(dirFd);
                    }
                } catch (Throwable ignored) {
                }
            } finally {
                tmp.delete();
            }
            if (dest.equals(keyMetaFile())) {
                keyMetaBakFile().delete();
            }
        }
    }

    /** MAC do estado fail/lock (v2). Chave derivada do
     *  verificador+salt, nunca guardada em claro a parte:
     *  sem PIN nao se obtem a chave do Cofre, e mexer nos
     *  contadores sem recalcular o MAC e detetado. */
    private static byte[] keyMetaStateMac(KeyMeta meta)
            throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        sha.update("MultiDownloader vault state mac key v2"
                .getBytes(StandardCharsets.UTF_8));
        if (meta.verifier != null) sha.update(meta.verifier);
        sha.update(meta.salt);
        byte[] macKey = sha.digest();
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(macKey, "HmacSHA256"));
            String canonical = (meta.wrappedOldSecret == null
                    ? "2" : "3") + "|PBKDF2WithHmacSHA256|"
                    + meta.iterations + "|" + VaultCrypto.b64(meta.salt)
                    + "|" + (meta.verifier == null ? ""
                            : VaultCrypto.b64(meta.verifier))
                    + "|" + meta.failStage + "|" + meta.failCount
                    + "|" + meta.lockUntil
                    + (meta.wrappedOldSecret == null ? ""
                            : "|" + VaultCrypto.b64(
                                    meta.wrappedOldSecret));
            return mac.doFinal(canonical
                    .getBytes(StandardCharsets.UTF_8));
        } finally {
            Arrays.fill(macKey, (byte) 0);
        }
    }

    public int prefsIterations() {
        int it = prefs().getInt("pin_iterations", 0);
        return it >= 10_000 && it <= 2_000_000
                ? it : VaultCrypto.LEGACY_ITERATIONS;
    }

    public byte[] prefsSalt() {
        try {
            byte[] salt = VaultCrypto.unb64(
                    prefs().getString("pin_salt", ""));
            return salt.length >= 8 ? salt : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Migracao do Cofre existente: salt das prefs -> copia
     *  em .private (verificador entra no primeiro PIN certo).
     *  Fora da UI e best-effort; nunca sobrescreve copia boa. */
    public void ensureKeyMetaCopyAsync() {
        if (!StoragePaths.hasAccess()) return;
        new Thread(() -> {
            try {
                synchronized (keyMetaLock) {
                    if (readKeyMeta() != null) return;
                    byte[] salt = prefsSalt();
                    if (salt == null) return;
                    KeyMeta meta = new KeyMeta();
                    meta.salt = salt;
                    meta.iterations = prefsIterations();
                    meta.failStage = prefs().getInt(
                            "pin_fail_stage", 0);
                    meta.failCount = prefs().getInt(
                            "pin_fail_count", 0);
                    meta.lockUntil = prefs().getLong(
                            "pin_lock_until", 0);
                    writeKeyMeta(meta);
                    Log.d("MultiDownloader",
                            "cofre salt copiado para .private");
                }
            } catch (Exception e) {
                Log.w("MultiDownloader",
                        "cofre copiar salt falhou", e);
            }
        }).start();
    }

    /** PIN provado: prefs e copia em .private ficam com o
     *  mesmo salt + verificador. Best-effort na copia: falhar
     *  a gravar nunca rejeita o PIN certo. */
    public void syncKeyMeta(byte[] salt, int iterations,
                             byte[] key) {
        prefs().edit().putString("pin_salt", VaultCrypto.b64(salt))
                .putInt("pin_iterations", iterations).commit();
        try {
            KeyMeta meta = new KeyMeta();
            meta.salt = salt;
            meta.iterations = iterations;
            meta.verifier = VaultCrypto.keyVerifier(key, salt);
            SharedPreferences prefs = prefs();
            KeyMeta old = readKeyMeta();
            if (prefs.contains("pin_fail_stage")
                    || prefs.contains("pin_fail_count")
                    || prefs.contains("pin_lock_until")) {
                meta.failStage = prefs.getInt(
                        "pin_fail_stage", 0);
                meta.failCount = prefs.getInt(
                        "pin_fail_count", 0);
                meta.lockUntil = prefs.getLong(
                        "pin_lock_until", 0);
            } else if (old != null) {
                meta.failStage = old.failStage;
                meta.failCount = old.failCount;
                meta.lockUntil = old.lockUntil;
            }
            writeKeyMeta(meta);
        } catch (Exception e) {
            Log.w("MultiDownloader",
                    "cofre gravar vault.key falhou", e);
        }
    }

    /** Limpar dados/desinstalar apaga as prefs do bloqueio,
     *  nao a copia em .private: repoe o escalao a partir dela
     *  uma vez por processo (so se as prefs estiverem vazias,
     *  para nunca regredir estado mais novo). */
    public void restoreLockoutFromKeyMeta() {
        if (lockoutRestoredFromKeyMeta
                || !StoragePaths.hasAccess()) {
            return;
        }
        lockoutRestoredFromKeyMeta = true;
        SharedPreferences prefs = prefs();
        if (prefs.contains("pin_fail_stage")
                || prefs.contains("pin_fail_count")
                || prefs.contains("pin_lock_until")) {
            return;
        }
        KeyMeta meta = readKeyMeta();
        if (meta == null || (meta.failStage == 0
                && meta.failCount == 0 && meta.lockUntil == 0)) {
            return;
        }
        prefs.edit()
                .putInt("pin_fail_stage", meta.failStage)
                .putInt("pin_fail_count", meta.failCount)
                .putLong("pin_lock_until", meta.lockUntil)
                .commit();
    }

    /** Espelha o bloqueio na copia em .private (best-effort:
     *  sem acesso ao armazenamento fica so nas prefs, como
     *  antes). Salt/verificador existentes sao preservados. */
    public void persistLockoutToKeyMeta(int stage, int count,
                                         long until) {
        try {
            if (!StoragePaths.hasAccess()) return;
            KeyMeta meta = readKeyMeta();
            if (meta == null) {
                byte[] salt = prefsSalt();
                if (salt == null) return;
                meta = new KeyMeta();
                meta.salt = salt;
                meta.iterations = prefsIterations();
            }
            meta.failStage = stage;
            meta.failCount = count;
            meta.lockUntil = until;
            writeKeyMeta(meta);
        } catch (Exception e) {
            Log.w("MultiDownloader",
                    "cofre gravar bloqueio falhou", e);
        }
    }
}
