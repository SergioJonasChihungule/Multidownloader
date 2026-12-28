package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.engine.StoragePaths;

import com.sergio.multidownload.download.engine.YtDlpService;

import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.utils.FormatUtils;
import android.net.Uri;
import java.io.File;

/** Guardar o ficheiro final na galeria/pasta. Extraido de YtDlpService sem mudar comportamento. */
public final class GallerySaver {
    private final YtDlpService s;

    public GallerySaver(YtDlpService s) {
        this.s = s;
    }

    public void deleteSavedFile(DownloadJob job) {
        // So o ficheiro que esta execucao copiou: o URI do registo
        // ja pode ser o da execucao nova apos um Repetir imediato
        // (apagava o ficheiro novo), ou estar vazio (ficava orfao).
        try {
            if (job.savedPath != null && !job.savedPath.isEmpty()) {
                File f = new File(job.savedPath);
                f.delete();
                StoragePaths.scanAsync(s, f, null);
                job.savedPath = null;
            }
            if (job.savedUri != null && !job.savedUri.isEmpty()
                    && job.savedUri.startsWith("content:")) {
                s.getContentResolver().delete(Uri.parse(job.savedUri),
                        null, null);
                job.savedUri = null;
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    public String copyToGallery(File source, boolean audioOnly, DownloadJob job, String url) throws Exception {
        long downloadId = job.downloadId;
        String displayName = StoragePaths.safeFileName(
                source.getName());
        // Sufixo -AAAAMMDDHHMMSS so quando o titulo e so
        // «Facebook» (sem titulo real, os ficheiros colidiam).
        String baseName = displayName.replaceAll("\\.[^.]+$", "");
        // Sem exigir host: na rota alternativa o url pode ser
        // fbcdn direto e o sufixo falhava; titulo so Facebook basta.
        boolean facebookStamp = baseName.equalsIgnoreCase("Facebook");
        if (facebookStamp) {
            String stamp = new java.text.SimpleDateFormat("yyyyMMddHHmmss",
                    java.util.Locale.ROOT).format(new java.util.Date());
            int dot = displayName.lastIndexOf('.');
            displayName = dot > 0 ? displayName.substring(0, dot) + "-"
                    + stamp + displayName.substring(dot)
                    : displayName + "-" + stamp;
        }
        if (job.isClip()) {
            int dot = displayName.lastIndexOf('.');
            String suffix = " (trecho " + FormatUtils.clipTimeLabel(job.clipStartMs)
                    + "-" + FormatUtils.clipTimeLabel(job.clipEndMs) + ")";
            displayName = dot > 0
                    ? displayName.substring(0, dot) + suffix
                            + displayName.substring(dot)
                    : displayName + suffix;
            displayName = StoragePaths.safeFileName(displayName);
        }
        String lowerName = displayName.toLowerCase(java.util.Locale.ROOT);
        String mime = lowerName.endsWith(".m4a") ? "audio/mp4"
                : lowerName.endsWith(".mp3") ? "audio/mpeg"
                : lowerName.endsWith(".webm") ? "video/webm"
                : audioOnly ? "audio/mp4" : "video/mp4";
        // Raiz do armazenamento: MultiDownloader/audio|vídeo, escrita
        // direta + MediaScanner (galeria). Nada em Music/Movies.
        File dir = audioOnly ? StoragePaths.audioDir()
                : StoragePaths.videoDir();
        // Temporario -> fechar/sincronizar -> renomear -> scan:
        // nunca scan/move com streams ainda abertos.
        StoragePaths.CopyResult copied =
                StoragePaths.moveToRootWithUri(s, source, dir,
                        displayName, mime);
        File dest = copied.file;
        Uri scanned = copied.uri;
        if (audioOnly) {
            // Segundo scan: garante que o MediaStore rele
            // capa/artista embutidos mesmo se o primeiro
            // scan esgotou o tempo ou leu cache antiga.
            StoragePaths.scanAsync(s, dest, mime);
        }
        job.savedUri = scanned != null ? scanned.toString()
                : Uri.fromFile(dest).toString();
        job.savedPath = dest.getAbsolutePath();
        if (YtDlpService.currentJobs.get(downloadId) == job.token) {
            DownloadStore.setUri(s, downloadId, job.savedUri);
            if (facebookStamp) {
                // Recentes mostra o mesmo nome com sufixo, senao
                // ficam varios cartoes so «Facebook» indistinguiveis.
                String stampedTitle = dest.getName()
                        .replaceAll("\\.[^.]+$", "");
                DownloadStore.updateMetadataTitle(s, downloadId,
                        stampedTitle, null);
                if (YtDlpService.titles != null) {
                    YtDlpService.titles.put(downloadId, stampedTitle);
                }
            }
        }
        return dest.getName();
    }
}
