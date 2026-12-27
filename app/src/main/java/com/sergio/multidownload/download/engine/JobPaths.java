package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.download.engine.YtDlpService;

import com.sergio.multidownload.utils.FileUtils;
import android.os.Environment;
import java.io.File;

/** Pastas de trabalho dos jobs. Extraido de YtDlpService sem mudar comportamento. */
public final class JobPaths {
    private final YtDlpService s;

    public JobPaths(YtDlpService s) {
        this.s = s;
    }

    // ---------- Pausa persistente (sobrevive ao reinicio) ----------
    // Pasta de trabalho em MultiDownloader/.private/downloads,
    // fora dos dados internos: os parciais de um pausado ficam
    // la depois de um reinicio. Raizes antigas so sao aceites
    // para retomar/limpar pausas ja existentes (sem migracao).
    public File downloadsRoot() {
        File root = StoragePaths.downloadsDir();
        try {
            StoragePaths.ensurePrivateSubdir(root);
        } catch (Exception ignored) {
            // Sem autorizacao o download falha ja no inicio com
            // mensagem clara; nao cair para dados internos.
            if (!root.exists()) root.mkdirs();
        }
        return root;
    }

    public java.util.List<File> jobDirRoots() {
        java.util.List<File> roots = new java.util.ArrayList<>();
        roots.add(StoragePaths.downloadsDir());
        roots.add(new File(s.getFilesDir(), "downloads"));
        roots.add(s.getFilesDir());
        File extMovies = s.getExternalFilesDir(
                Environment.DIRECTORY_MOVIES);
        if (extMovies != null) roots.add(extMovies);
        File ext = s.getExternalFilesDir(null);
        if (ext != null) roots.add(ext);
        return roots;
    }

    /** Pasta do snapshot so se estiver dentro das raizes da
     *  app (nunca apagar/retomar um caminho arbitrario vindo
     *  do registo). Null se nao for valida. */
    public File validatedJobDir(String path) {
        if (path == null || path.isEmpty()) return null;
        try {
            String canonical = new File(path).getCanonicalPath();
            for (File root : jobDirRoots()) {
                String rootPath = root.getCanonicalPath();
                if (canonical.equals(rootPath)
                        || canonical.startsWith(rootPath
                                + File.separator)) {
                    return new File(canonical);
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Pasta antiga dl-<id>-<seq> (pausas de versoes sem
     *  snapshot): a mais recente com parciais nas raizes. */
    public File findLegacyJobDir(long downloadId) {
        File best = null;
        for (File root : jobDirRoots()) {
            File[] dirs = root.listFiles();
            if (dirs == null) continue;
            for (File dir : dirs) {
                if (!dir.isDirectory()) continue;
                if (!dir.getName().startsWith("dl-" + downloadId + "-"))
                    continue;
                if (best == null
                        || dir.lastModified() > best.lastModified()) {
                    best = dir;
                }
            }
        }
        return best;
    }

    public void deleteJobDir(File dir) {
        File valid = dir == null ? null
                : validatedJobDir(dir.getAbsolutePath());
        if (valid == null || !valid.isDirectory()) return;
        // Nunca apagar uma raiz inteira, so a pasta do job.
        if (!valid.getName().startsWith("dl-")) return;
        FileUtils.deleteTree(valid);
    }
}
