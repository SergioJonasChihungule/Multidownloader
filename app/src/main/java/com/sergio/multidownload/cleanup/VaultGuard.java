package com.sergio.multidownload.cleanup;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

/** O que a limpeza nunca mostra nem apaga: os encriptados, a chave
 *  e o indice do Cofre, estejam onde estiverem, e tudo o que vive
 *  na pasta .private (downloads em pausa e capas incluidos). */
public final class VaultGuard {
    private VaultGuard() { }

    static boolean isVaultFolder(File folder) {
        String name = folder.getName();
        File parent = folder.getParentFile();
        if (name.equalsIgnoreCase(".private") && parent != null
                && (parent.getName().equalsIgnoreCase("MultiDownloader")
                || parent.getName().equalsIgnoreCase("MultiDownload"))) {
            return true;
        }
        // Copia da pasta do Cofre feita pelo utilizador.
        return new File(folder, "vault.key").exists()
                || new File(folder, "vault.key.bak").exists()
                || new File(folder, "index.enc").exists();
    }

    static boolean isVaultFile(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".vault") || lower.endsWith(".thumb")
                || lower.startsWith("vault.key")
                || lower.equals("vault.migrate")
                || lower.startsWith("index.enc")
                || lower.startsWith("index.bak");
    }

    /** Ultima barreira, mesmo antes de apagar: olha para o caminho
     *  real e para todas as pastas acima dele. Na duvida, protege. */
    public static boolean protects(File file) {
        try {
            File real = file.getCanonicalFile();
            return isVaultFile(file.getName())
                    || isVaultFile(real.getName())
                    || protectsFolder(real.getParentFile());
        } catch (IOException unknown) {
            return true;
        }
    }

    /** Esta pasta ou alguma acima dela e do Cofre. */
    static boolean protectsFolder(File folder) {
        try {
            for (File up = folder.getCanonicalFile(); up != null;
                    up = up.getParentFile()) {
                if (isVaultFolder(up)) return true;
            }
            return false;
        } catch (IOException unknown) {
            return true;
        }
    }
}
