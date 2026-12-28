package com.sergio.multidownload.data;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.utils.FileUtils;
import android.content.Context;
import android.os.Environment;
import java.io.File;

/** Limpeza de orfaos dos dados da app (nunca Cofre/pausados). Extraido de YtDlpService sem mudar comportamento. */
public final class OrphanCleaner {
    private OrphanCleaner() {}

    // ---------- Limpeza de orfaos (dados da app) ----------
    // Os Dados cresciam sem travão: pastas dl-* de downloads
    // falhados/cancelados/interrompidos ficavam em
    // files/downloads para sempre (parciais de centenas de MB),
    // capas de registos apagados idem. Limpeza uma vez por
    // processo, em fundo, ao abrir: so apaga o que nao tem
    // job vivo, registo activo nem snapshot de pausado.
    // NUNCA toca no Cofre (MultiDownloader/.private) nem em pausados.
    public static final java.util.concurrent.atomic.AtomicBoolean
            CLEANED = new java.util.concurrent.atomic.AtomicBoolean(false);

    public static void cleanupOrphansAsync(Context context,
            java.util.function.Supplier<java.util.Set<Long>> keepIdsSupplier) {
        // Sem autorizacao a limpeza nao ve .private: nao marcar
        // como feita, senao ao autorizar (mesmo processo) os
        // orfaos ficavam ate ao proximo arranque da app.
        if (!StoragePaths.hasAccess()) return;
        if (!CLEANED.compareAndSet(false, true)) return;
        Context app = context.getApplicationContext();
        new Thread(() -> {
            try {
                cleanupOrphans(app, keepIdsSupplier);
            } catch (Throwable ignored) {
                Quiet.note(ignored);
            }
        }).start();
    }

    public static void cleanupOrphans(Context context,
            java.util.function.Supplier<java.util.Set<Long>> keepIdsSupplier) {
        long now = System.currentTimeMillis();
        long hour = 60L * 60 * 1000;
        // Registos a proteger: activos/pausados e as suas pastas
        // e capas. Terminados (Guardado/Falhou/Cancelado) so
        // protegem a capa (Recentes mostram-na); a pasta de
        // trabalho deles e orfa (Repetir cria pasta nova).
        java.util.Set<Long> keepIds = new java.util.HashSet<>(
                keepIdsSupplier.get());
        java.util.Set<Long> recordIds = new java.util.HashSet<>();
        java.util.Set<String> keepDirs = new java.util.HashSet<>();
        try {
            org.json.JSONArray list = DownloadStore.read(context);
            for (int i = 0; i < list.length(); i++) {
                org.json.JSONObject item = list.optJSONObject(i);
                if (item == null) continue;
                long id = item.optLong("id", -1);
                if (id >= 0) recordIds.add(id);
                String status = item.optString("status", "");
                boolean finished = status.startsWith("Guardado")
                        || status.startsWith("Falhou")
                        || status.startsWith("Cancelado");
                if (!finished || item.optBoolean("paused_snapshot")) {
                    keepIds.add(id);
                    String dir = item.optString("paused_dir", "");
                    if (!dir.isEmpty()) {
                        try {
                            keepDirs.add(new File(dir)
                                    .getCanonicalPath());
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            return; // sem registo legivel nao se apaga nada
        }
        long freed = 0;
        // Pastas de trabalho dl-<id>-<seq> nas raizes da app.
        java.util.List<File> roots = new java.util.ArrayList<>();
        roots.add(StoragePaths.downloadsDir());
        // Raizes antigas so para limpeza de orfaos (sem migracao):
        // o trabalho novo vive em MultiDownloader/.private.
        roots.add(new File(context.getFilesDir(), "downloads"));
        roots.add(context.getFilesDir());
        File extMovies = context.getExternalFilesDir(
                Environment.DIRECTORY_MOVIES);
        if (extMovies != null) roots.add(extMovies);
        File ext = context.getExternalFilesDir(null);
        if (ext != null) roots.add(ext);
        for (File root : roots) {
            File[] dirs = root == null ? null : root.listFiles();
            if (dirs == null) continue;
            for (File dir : dirs) {
                if (!dir.isDirectory()
                        || !dir.getName().startsWith("dl-")) continue;
                long id = -1;
                try {
                    String rest = dir.getName().substring(3);
                    int dash = rest.indexOf('-');
                    id = Long.parseLong(dash > 0
                            ? rest.substring(0, dash) : rest);
                } catch (Exception ignored) {
                }
                if (keepIds.contains(id)) continue;
                try {
                    if (keepDirs.contains(dir.getCanonicalPath()))
                        continue;
                } catch (Exception ignored) {
                }
                // Margem de 1h: nao apanhar um download que
                // acabou de terminar/falhar nem corridas com
                // um arranque em curso.
                if (now - dir.lastModified() < hour) continue;
                freed += FileUtils.deleteTree(dir);
            }
        }
        // Capas orfas: sem registo correspondente, >1 dia.
        // Novas em .private/thumbs; antigas internas so limpeza.
        for (File thumbs : new File[] {StoragePaths.thumbsDir(),
                new File(context.getFilesDir(), "thumbs")}) {
            File[] covers = thumbs.listFiles();
            if (covers == null) continue;
            for (File cover : covers) {
                String name = cover.getName();
                long id = -1;
                try {
                    id = Long.parseLong(name.replace(".jpg", ""));
                } catch (Exception ignored) {
                }
                if (recordIds.contains(id)) continue;
                if (now - cover.lastModified() < 24 * hour) continue;
                freed += FileUtils.deleteTree(cover);
            }
        }
        // Temporarios em .private/temp: cookies/info velhos e
        // temporario do Cofre abandonado (player morto).
        // Recente nao se toca: pode estar a tocar. A cache
        // interna antiga tambem e limpa (sem migracao).
        for (File cache : new File[] {StoragePaths.tempDir(),
                context.getCacheDir()}) {
            File[] cached = cache == null ? null : cache.listFiles();
            if (cached != null) {
                for (File f : cached) {
                    String name = f.getName();
                    boolean secret = name.startsWith("cookies-")
                            || name.equals("vd-cookies.txt")
                            || name.startsWith("vd-info-cache");
                    // Cookies/info ja nao vivem na pasta partilhada
                    // (sessao dentro da app): copias antigas em
                    // .private/temp apagam-se ja, sem margem.
                    boolean sharedSecret = secret
                            && cache.equals(StoragePaths.tempDir());
                    // .part orfao (processo morto a meio da copia/
                    // download direto): centenas de MB esquecidos.
                    boolean stalePart = name.endsWith(".part")
                            && now - f.lastModified() > hour;
                    if (sharedSecret || stalePart
                            || (secret
                            && now - f.lastModified() > hour)) {
                        freed += FileUtils.deleteTree(f);
                    }
                }
            }
        }
        // .part orfaos nas pastas finais (copia interrompida) e
        // temporarios do indice/capas do Cofre: >1h, nunca o
        // ficheiro final nem encriptados.
        for (File dir : new File[] {StoragePaths.audioDir(),
                StoragePaths.videoDir(), StoragePaths.statusDir(),
                StoragePaths.privateDir()}) {
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File f : files) {
                String name = f.getName();
                boolean stale = (name.endsWith(".part")
                        || name.equals("index.tmp")
                        || name.startsWith("index.tmp.")
                        || name.startsWith("vault.key.tmp.")
                        || name.endsWith(".thumb.tmp"))
                        && now - f.lastModified() > hour;
                if (stale && f.isFile()) freed += FileUtils.deleteTree(f);
            }
        }
        for (File vaultTemp : new File[] {
                StoragePaths.vaultTempDir(),
                new File(context.getCacheDir(), "vault_temp")}) {
            File[] temps = vaultTemp.listFiles();
            if (temps != null) {
                for (File f : temps) {
                    if (now - f.lastModified() > hour) {
                        freed += FileUtils.deleteTree(f);
                    }
                }
            }
        }
        if (freed > 0) {
            android.util.Log.i("MultiDownloader",
                    "limpeza orfaos: libertados "
                            + (freed / 1000000) + " MB");
        }
    }
}
