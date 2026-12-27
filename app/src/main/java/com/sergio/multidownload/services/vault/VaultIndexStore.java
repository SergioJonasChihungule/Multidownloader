package com.sergio.multidownload.services.vault;

import android.content.Context;

import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.utils.vault.VaultCrypto;
import com.sergio.multidownload.utils.vault.VaultFileUtils;

import org.json.JSONArray;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Indice encriptado do Cofre: candidatos de leitura
 * (primario/backup/legados), orfaos e gravacao atomica.
 * O monitor e o do VaultController, como antes
 * (saveIndexData era synchronized nele e quem muta o
 * indice sincroniza no mesmo monitor).
 */
public final class VaultIndexStore {
    private final Context context;
    private final Object lock;
    private final BooleanSupplier hasPin;

    public VaultIndexStore(Context context, Object lock,
                           BooleanSupplier hasPin) {
        this.context = context;
        this.lock = lock;
        this.hasPin = hasPin;
    }

    /** Candidatos a indice: primario, backup e locais antigos
     *  (dados internos / pasta antiga). Leitura de recuperacao
     *  apenas; a escrita nova e sempre em .private. */
    public List<File> indexCandidates() {
        List<File> out = new ArrayList<>();
        out.add(new File(StoragePaths.privateDir(), "index.enc"));
        out.add(new File(StoragePaths.privateDir(), "index.bak"));
        out.add(new File(new File(context.getFilesDir(), "vault"),
                "index.enc"));
        File legacy = new File(new File(
                android.os.Environment
                        .getExternalStorageDirectory(),
                "MultiDownload"), ".private");
        out.add(new File(legacy, "index.enc"));
        out.add(new File(legacy, "index.bak"));
        return out;
    }

    public boolean vaultExists() {
        if (hasPin.getAsBoolean()) return true;
        for (File f : indexCandidates()) {
            if (f.isFile() && f.length() > 0) return true;
        }
        return !orphanFiles().isEmpty();
    }

    /** Encriptados em .private (sem contar indice/temporarios). */
    public List<File> orphanFiles() {
        List<File> out = new ArrayList<>();
        File[] files = StoragePaths.privateDir().listFiles();
        if (files != null) {
            for (File f : files) {
                String n = f.getName();
                if (f.isFile() && (n.endsWith(".vault")
                        || n.endsWith(".thumb"))) {
                    out.add(f);
                }
            }
        }
        return out;
    }

    public void saveIndexData(JSONArray data,
                                            byte[] key)
            throws Exception {
        synchronized (lock) {
            StoragePaths.ensurePrivate();
            File tmp = new File(StoragePaths.privateDir(), "index.tmp."
                    + Thread.currentThread().getId() + "."
                    + System.nanoTime());
            File dest = new File(StoragePaths.privateDir(), "index.enc");
            File bak = new File(StoragePaths.privateDir(), "index.bak");
            byte[] bytes = data.toString()
                    .getBytes(StandardCharsets.UTF_8);
            try (InputStream in = new ByteArrayInputStream(bytes)) {
                VaultCrypto.encryptStreamKey(in, tmp, key);
            }
            if (!tmp.isFile() || tmp.length() <= 0) {
                throw new IllegalStateException("indice");
            }
            // Backup do indice anterior antes de substituir: se a
            // substituicao partir a meio (FUSE/armazenamento
            // partilhado), o PIN certo ainda abre pelo backup em
            // vez de parecer «PIN errado».
            if (dest.isFile() && dest.length() >= 37) {
                try {
                    VaultFileUtils.copyFileSync(dest, bak);
                } catch (Exception ignored) {
                }
            }
            boolean moved = false;
            try {
                java.nio.file.Files.move(tmp.toPath(), dest.toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption
                                .REPLACE_EXISTING);
                moved = true;
            } catch (Exception atomicFailed) {
                try {
                    java.nio.file.Files.move(tmp.toPath(),
                            dest.toPath(),
                            java.nio.file.StandardCopyOption
                                    .REPLACE_EXISTING);
                    moved = true;
                } catch (Exception moveFailed) {
                    // Ultimo recurso: copiar por cima SEM apagar o
                    // destino primeiro (apagar+rename falhado era
                    // indice perdido = «PIN errado» no Trancar).
                    VaultFileUtils.copyFileSync(tmp, dest);
                    moved = dest.length() == tmp.length();
                    tmp.delete();
                }
            }
            tmp.delete();
            if (!moved || !dest.isFile() || dest.length() <= 0) {
                throw new IllegalStateException("indice");
            }
        }
    }
}
