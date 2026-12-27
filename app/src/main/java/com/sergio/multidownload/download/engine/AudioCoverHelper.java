package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.engine.StoragePaths;

import com.sergio.multidownload.download.engine.YtDlpService;

import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.utils.FileUtils;
import com.sergio.multidownload.utils.FormatUtils;
import java.io.File;

/** Capa guardada/embutida no audio. Extraido de YtDlpService sem mudar comportamento. */
public final class AudioCoverHelper {
    private final YtDlpService s;

    public AudioCoverHelper(YtDlpService s) {
        this.s = s;
    }

    public void saveThumbnail(File dir, File video, long downloadId) {
        try {
            String base = video.getName().replaceAll("\\.[^.]+$", "");
            File parent = video.getParentFile();
            java.util.List<File> found = new java.util.ArrayList<>();
            FileUtils.collectFiles(parent != null ? parent : dir, found);
            File best = null;
            for (File file : found) {
                String name = file.getName().toLowerCase(java.util.Locale.ROOT);
                if (file.getName().startsWith(base)
                        && (name.endsWith(".jpg") || name.endsWith(".jpeg")
                        || name.endsWith(".png") || name.endsWith(".webp"))
                        && (best == null || file.length() > best.length())) {
                    best = file;
                }
            }
            if (best == null) return;
            File thumbs = StoragePaths.ensurePrivateSubdir(StoragePaths.thumbsDir());
            File dest = new File(thumbs, downloadId + ".jpg");
            java.nio.file.Files.copy(best.toPath(), dest.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            best.delete();
            if (dest.isFile() && dest.length() > 0) {
                DownloadStore.setThumb(s, downloadId, dest.getAbsolutePath());
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    /**
     * Embute capa HQ + titulo/artista no audio final e
     * verifica (AudioTagger re-le o ficheiro). A capa e a
     * mesma dos Recentes (.private/thumbs, maxres quando
     * existe); se a thread da capa ainda corre, espera ate
     * 4 s por ela -- em geral ja terminou durante o download
     * e a espera pela letra, por isso nao atrasa o guardar.
     * Sem capa disponivel guarda na mesma, sem bloquear.
     */
    public void embedAudioCover(DownloadJob job, File audio,
                                 String knownTitle) {
        try {
            String name = audio.getName()
                    .toLowerCase(java.util.Locale.ROOT);
            boolean mp3 = name.endsWith(".mp3");
            if (!mp3 && !name.endsWith(".m4a")) return;
            // Sem atalho: mesmo com capa+titulo do yt-dlp pode
            // faltar o artista.
            File cover = new File(StoragePaths.thumbsDir(),
                    job.downloadId + ".jpg");
            Thread thumbThread = job.thumbThread;
            if ((!cover.isFile() || cover.length() <= 0)
                    && thumbThread != null
                    && thumbThread.isAlive()) {
                try { thumbThread.join(4000); }
                catch (Exception ignored) { }
            }
            if ((!cover.isFile() || cover.length() <= 0)
                    && job.thumbUrl != null
                    && !job.thumbUrl.isEmpty()) {
                // Ultima tentativa curta (uma so URL, 3 s):
                // sem isto o audio guardava sem capa so porque
                // a thread paralela falhou/foi cancelada.
                s.metadata.downloadThumbFast(job.thumbUrl, job.downloadId);
            }
            if (!cover.isFile() || cover.length() <= 0) {
                // Reaproveitar a capa ja embutida pelo yt-dlp
                // (inteira, dimensoes originais) e juntar o
                // artista.
                File existing = new File(job.dir,
                        "cover-existing.jpg");
                if (AudioTagger.extractCoverTo(audio, mp3,
                        existing)) {
                    cover = existing;
                }
            }
            if (!cover.isFile() || cover.length() <= 0) {
                android.util.Log.w("MultiDownloader",
                        "capa nao embutida: sem capa disponivel");
                return;
            }
            cover = jpegCover(job, cover);
            String title = "";
            String artist = "";
            String uploader = "";
            if (job.infoFile != null && job.infoFile.isFile()) {
                try {
                    org.json.JSONObject info = new org.json.JSONObject(
                            new String(java.nio.file.Files.readAllBytes(
                                    job.infoFile.toPath()),
                                    java.nio.charset.StandardCharsets.UTF_8));
                    title = FormatUtils.cleanMeta(info.optString("title", ""));
                    artist = FormatUtils.cleanMeta(info.optString("artist", ""));
                    if (artist.isEmpty()) {
                        artist = FormatUtils.cleanMeta(
                                info.optString("creator", ""));
                    }
                    uploader = FormatUtils.cleanMeta(
                            info.optString("uploader", ""));
                    if (uploader.isEmpty()) {
                        uploader = FormatUtils.cleanMeta(
                                info.optString("channel", ""));
                    }
                } catch (Exception ignored) {
                    Quiet.note(ignored);
                }
            }
            String fileTitle = audio.getName()
                    .replaceAll("\\.[^.]+$", "");
            if (title.isEmpty() && knownTitle != null) {
                title = FormatUtils.cleanMeta(knownTitle);
            }
            if (title.isEmpty()) title = fileTitle;
            if (artist.isEmpty()) {
                // Info sem artista: «Westlife - Fool Again»
                // -> Westlife. Tentar titulo, conhecido e
                // nome do ficheiro, por esta ordem.
                artist = FormatUtils.artistFromTitle(title);
                if (artist.isEmpty() && knownTitle != null) {
                    artist = FormatUtils.artistFromTitle(knownTitle);
                }
                if (artist.isEmpty()) {
                    artist = FormatUtils.artistFromTitle(fileTitle);
                }
            }
            if (artist.isEmpty()) artist = FormatUtils.cleanUploader(uploader);
            boolean ok = AudioTagger.embed(audio, cover, title,
                    artist);
            android.util.Log.i("MultiDownloader",
                    "capa embutida=" + ok + " artista=" + artist
                            + " ficheiro="
                            + audio.getName() + " bytes="
                            + audio.length());
        } catch (Throwable th) {
            android.util.Log.w("MultiDownloader",
                    "embutir capa falhou", th);
        }
    }

    /**
     * Capa pronta a embutir: inteira, nas dimensoes
     * originais, sem recorte nem reducao, em alta
     * qualidade. Se a origem ja for JPEG, entram os bytes
     * originais sem recomprimir; PNG/WebP convertem para
     * JPEG q95 mantendo as dimensoes. Em erro, devolve a
     * capa original (fallback).
     */
    public File jpegCover(DownloadJob job, File cover) {
        android.graphics.Bitmap bitmap = null;
        try {
            if (FileUtils.isJpegFile(cover)) return cover;
            bitmap = android.graphics.BitmapFactory.decodeFile(
                    cover.getAbsolutePath());
            if (bitmap == null) return cover;
            File out = new File(job.dir, "cover-embed.jpg");
            try (java.io.OutputStream os =
                         new java.io.FileOutputStream(out)) {
                if (!bitmap.compress(
                        android.graphics.Bitmap.CompressFormat.JPEG,
                        95, os)) {
                    return cover;
                }
            }
            return out.isFile() && out.length() > 0 ? out : cover;
        } catch (Throwable th) {
            return cover;
        } finally {
            if (bitmap != null) bitmap.recycle();
        }
    }
}
