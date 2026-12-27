package com.sergio.multidownload.services.vault;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.util.Log;

import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.utils.vault.VaultNames;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Reconhece registos dos Recentes que ja estao no Cofre. */
public final class VaultOriginMatcher {
    private final Context context;

    public VaultOriginMatcher(Context context) {
        this.context = context;
    }

    /** Chaves de origem (hashes) gravadas na entrada
     *  encriptada: caminho/URI/nome+tamanho do original, para
     *  reconhecer o registo dos Recentes depois de o original
     *  ser apagado por estar no Cofre. */
    public static Set<String> originKeys(String path, String uri,
                                          String name, long size) {
        Set<String> keys = new HashSet<>();
        if (path != null && !path.isEmpty()) {
            keys.add(VaultNames.sha256Hex("path:"
                    + new File(path).getAbsolutePath()));
        }
        if (uri != null && !uri.isEmpty()) {
            keys.add(VaultNames.sha256Hex("uri:" + uri));
        }
        if (name != null && !name.isEmpty() && size > 0) {
            keys.add(VaultNames.sha256Hex("name-size:"
                    + VaultNames.baseName(name).toLowerCase(Locale.ROOT)
                    + "|" + size));
        }
        return keys;
    }

    public static void addOriginKeys(JSONObject entry, String path,
                                      String uri, String name,
                                      long size) throws Exception {
        Set<String> keys = new HashSet<>();
        JSONArray stored = entry.optJSONArray("origin_keys");
        if (stored != null) {
            for (int i = 0; i < stored.length(); i++) {
                keys.add(stored.optString(i));
            }
        }
        keys.addAll(originKeys(path, uri, name, size));
        JSONArray out = new JSONArray();
        for (String key : keys) out.put(key);
        entry.put("origin_keys", out);
    }

    private static String recentPath(JSONObject recent) {
        String uri = recent.optString("uri", "");
        if (!uri.startsWith("file:")) return null;
        return Uri.parse(uri).getPath();
    }

    /** Este registo dos Recentes corresponde a esta entrada
     *  do Cofre? Chaves de origem exatas; entradas antigas
     *  (sem chaves) por nome+tamanho exatos e duracao. */
    public static boolean matchesVaultEntry(JSONObject recent,
                                             JSONObject entry) {
        String recentName = recent.optString("title", "");
        String lower = recentName.toLowerCase(Locale.ROOT);
        boolean recentAudio = recent.optBoolean("audio")
                || lower.endsWith(".mp3") || lower.endsWith(".m4a")
                || lower.endsWith(".aac") || lower.endsWith(".ogg")
                || lower.endsWith(".opus") || lower.endsWith(".wav")
                || lower.endsWith(".flac");
        if (recentAudio) return false; // Cofre: videos/imagens
        boolean entryImage = "image".equals(
                entry.optString("type"));
        boolean recentImage = VaultNames.isImageName(recentName);
        if (entryImage != recentImage) {
            // Titulo sem extensao: so pode ser video.
            if (recentName.contains(".") || entryImage) {
                return false;
            }
        }
        Set<String> recentKeys = originKeys(recentPath(recent),
                recent.optString("uri", ""), recentName,
                recent.optLong("size_bytes", 0));
        JSONArray stored = entry.optJSONArray("origin_keys");
        if (stored != null) {
            for (int i = 0; i < stored.length(); i++) {
                if (recentKeys.contains(stored.optString(i))) {
                    return true;
                }
            }
        }
        long entrySize = entry.optLong("size", 0);
        long recentSize = recent.optLong("size_bytes", 0);
        if (entrySize <= 0 || recentSize != entrySize) {
            return false;
        }
        if (!VaultNames.baseName(entry.optString("name", ""))
                .equalsIgnoreCase(VaultNames.baseName(recentName))) {
            return false;
        }
        long entryDuration = entry.optLong("duration", 0);
        long recentDuration = recent.optLong("duration", 0);
        return entryImage || entryDuration <= 0
                || recentDuration <= 0
                || Math.abs(entryDuration - recentDuration) <= 1;
    }

    public boolean recentFileMissing(JSONObject recent) {
        String rawUri = recent.optString("uri", "");
        if (rawUri.startsWith("file:")) {
            String path = Uri.parse(rawUri).getPath();
            return path == null || !new File(path).isFile();
        }
        if (rawUri.isEmpty()) return false;
        try (Cursor cursor = context.getContentResolver()
                .query(Uri.parse(rawUri),
                        new String[]{android.provider
                                .OpenableColumns.SIZE},
                        null, null, null)) {
            return cursor == null || !cursor.moveToFirst();
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * Remove dos Recentes os registos Guardado cujo ficheiro
     * ja nao esta no armazenamento por estar no Cofre (indice
     * dado). Corre em thread de fundo (sonda content://).
     * Registos de ficheiros eliminados fora do Cofre ficam,
     * riscados, como antes.
     */
    public int removeMissingRecentsInVault(JSONArray vaultIndex) {
        if (vaultIndex == null || vaultIndex.length() == 0) {
            return 0;
        }
        int removed = 0;
        JSONArray all = DownloadStore.read(context);
        for (int i = 0; i < all.length(); i++) {
            JSONObject recent = all.optJSONObject(i);
            if (recent == null || !recent.optString("status", "")
                    .startsWith("Guardado")) {
                continue;
            }
            if (!recentFileMissing(recent)) continue;
            boolean inVault = false;
            for (int j = 0; j < vaultIndex.length(); j++) {
                JSONObject entry = vaultIndex.optJSONObject(j);
                if (entry != null
                        && matchesVaultEntry(recent, entry)) {
                    inVault = true;
                    break;
                }
            }
            if (!inVault) continue;
            DownloadStore.remove(context,
                    recent.optLong("id"));
            String thumb = recent.optString("thumb", "");
            if (!thumb.isEmpty()) new File(thumb).delete();
            removed++;
        }
        if (removed > 0) {
            Log.d("MultiDownloader", "recentes no cofre "
                    + "removidos: " + removed);
        }
        return removed;
    }
}
