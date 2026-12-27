package com.sergio.multidownload.services.vault;

import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.utils.vault.VaultCrypto;
import com.sergio.multidownload.utils.vault.VaultNames;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.util.UUID;

/** Encripta um item para o Cofre e monta a entrada do indice. */
public final class VaultEntryWriter {
    private VaultEntryWriter() { }

    /**
     * Encripta video + capa em streaming e devolve a entrada do
     * indice SEM a gravar: quem chama grava o indice uma vez no
     * fim (atomico) e so depois apaga os originais.
     */
    public static JSONObject encryptToVault(InputStream in,
                                      String displayName,
                                      boolean image,
                                      long durationSec,
                                      byte[] thumbJpeg,
                                      byte[] key, File[] pair,
                                      VaultCrypto.ByteProgress progress)
            throws Exception {
        File dir = StoragePaths.ensurePrivate();
        String id = UUID.randomUUID().toString();
        File dest = new File(dir, id + ".vault");
        File thumb = new File(dir, id + ".thumb");
        pair[0] = dest;
        pair[1] = thumb;
        long plainSize;
        try {
            plainSize = VaultCrypto.encryptStreamKey(in, dest, key, progress);
            if (thumbJpeg != null && thumbJpeg.length > 0) {
                try (InputStream thumbIn =
                             new ByteArrayInputStream(thumbJpeg)) {
                    VaultCrypto.encryptStreamKey(thumbIn, thumb, key);
                }
            }
        } catch (Throwable t) {
            dest.delete();
            thumb.delete();
            if (t instanceof Exception) throw (Exception) t;
            throw new IllegalStateException(t);
        }
        JSONObject item = new JSONObject();
        item.put("id", id);
        item.put("name", displayName);
        item.put("type", image ? "image" : "video");
        item.put("mime", VaultNames.mimeOf(displayName));
        item.put("size", plainSize);
        item.put("duration", durationSec);
        item.put("added", System.currentTimeMillis());
        return item;
    }
}
