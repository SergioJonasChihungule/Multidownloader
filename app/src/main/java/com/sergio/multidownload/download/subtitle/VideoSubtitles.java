package com.sergio.multidownload.download.subtitle;

import com.sergio.multidownload.data.AppSettings;
import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.Lang;
import com.sergio.multidownload.download.engine.DownloadCancelledException;
import com.sergio.multidownload.download.engine.Ffmpeg;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.download.engine.YtDlpService;
import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.utils.LiveInfo;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.utils.UrlUtils;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Legendas de um video descarregado: vem do site em paralelo com
 *  ele e ficam dentro do proprio ficheiro. Nada aqui faz falhar o
 *  download: sem legendas, o video guarda-se na mesma. */
public final class VideoSubtitles {
    /** Faixas a tentar: a preferida e uma alternativa. */
    private static final int ATTEMPTS = 2;

    private final YtDlpService s;
    private final DownloadJob job;
    private Thread thread;
    private volatile boolean stopped;
    private volatile boolean unavailable;
    private volatile File file;
    private volatile String language;
    private File beside;
    private boolean included;

    public VideoSubtitles(YtDlpService s, DownloadJob job) {
        this.s = s;
        this.job = job;
    }

    private String processId() {
        return "vd-sub-" + job.downloadId + "-" + job.seq;
    }

    /** Comeca a procurar, uma vez so. */
    public synchronized void start() {
        if (thread != null || job.audioOnly || job.facebookLiveClip
                || !new AppSettings(s).subtitles()
                || LiveInfo.isLive(job.url)) {
            return;
        }
        launch();
    }

    private void launch() {
        thread = new Thread(() -> {
            try {
                fetch();
            } catch (Exception failed) {
                Quiet.note(failed);
            }
        });
        thread.setDaemon(true);
        thread.start();
    }

    // --------------------------------------------------- procurar

    private void fetch() throws Exception {
        File info = s.metadata.usableInfo(job);
        if (info == null) {
            // O download pode comecar antes de os metadados chegarem.
            job.metadataDone.await(30,
                    java.util.concurrent.TimeUnit.SECONDS);
            info = s.metadata.usableInfo(job);
        }
        if (info == null) info = extract();
        JSONObject json = new JSONObject(new String(
                Files.readAllBytes(info.toPath()),
                StandardCharsets.UTF_8));
        JSONObject video = SubtitlePicker.videoOf(json);
        if (video != json) {
            info = new File(job.dir, "legenda.info.json");
            Files.write(info.toPath(), video.toString()
                    .getBytes(StandardCharsets.UTF_8));
        }
        List<String> tracks = SubtitlePicker.rank(video,
                Lang.pick("pt", "en"));
        unavailable = tracks.isEmpty();
        for (int i = 0; i < Math.min(ATTEMPTS, tracks.size()); i++) {
            if (stopped()) return;
            File found = null;
            try {
                found = download(info, tracks.get(i));
            } catch (Exception refused) {
                Quiet.note(refused);
            }
            if (found != null) {
                language = SubtitlePicker.languageOf(tracks.get(i));
                file = found;
                return;
            }
        }
    }

    private boolean stopped() {
        return stopped
                || YtDlpService.cancelledTokens.contains(job.token);
    }

    private YoutubeDLRequest request(File info) {
        YoutubeDLRequest request = info == null
                ? new YoutubeDLRequest(job.url)
                : new YoutubeDLRequest(
                        Collections.<String>emptyList());
        if (info != null) {
            request.addOption("--load-info-json",
                    info.getAbsolutePath());
        } else {
            // Sem o desafio JS do cliente por omissao (10-16 s).
            request.addOption("--extractor-args",
                    "youtube:player_client=visionos");
        }
        request.addOption("--skip-download");
        request.addOption("--no-playlist");
        request.addOption("--no-warnings");
        request.addOption("--ignore-no-formats-error");
        request.addOption("--socket-timeout", "8");
        request.addOption("--retries", "1");
        File cookies = job.cookieFile;
        if (cookies != null && !UrlUtils.isYouTubeUrl(job.url)) {
            request.addOption("--cookies", cookies.getAbsolutePath());
        }
        request.addOption("-o", new File(job.dir, "legenda.%(ext)s")
                .getAbsolutePath());
        return request;
    }

    private File extract() throws Exception {
        YoutubeDLRequest request = request(null);
        request.addOption("--dump-single-json");
        File info = new File(job.dir, "legenda.info.json");
        Files.write(info.toPath(), YoutubeDL.getInstance()
                .execute(request, processId(), null).getOut()
                .getBytes(StandardCharsets.UTF_8));
        return info;
    }

    private File download(File info, String track) throws Exception {
        clear();
        YoutubeDLRequest request = request(info);
        request.addOption("--write-subs");
        request.addOption("--write-auto-subs");
        // O nome da faixa e lido como expressao regular.
        request.addOption("--sub-langs", track.replaceAll(
                "([^A-Za-z0-9_-])", "\\\\$1"));
        request.addOption("--sub-format", "vtt/srt/best");
        request.addOption("--convert-subs", "srt");
        YoutubeDL.getInstance().execute(request, processId(), null);
        File[] files = job.dir.listFiles((dir, name) ->
                name.startsWith("legenda.") && name.endsWith(".srt"));
        return files == null || files.length == 0
                || files[0].length() == 0 ? null : files[0];
    }

    private void clear() {
        File[] files = job.dir.listFiles((dir, name) ->
                name.startsWith("legenda.")
                        && !name.endsWith(".json"));
        if (files == null) return;
        for (File old : files) old.delete();
    }

    // ----------------------------------------------------- juntar

    /** Junta as legendas ao video acabado de descarregar, que fica
     *  no mesmo sitio e com o mesmo nome. */
    public void addTo(File video, long deadline)
            throws DownloadCancelledException {
        await(deadline);
        if (file == null || stopped()) return;
        try {
            List<SubtitleText.Cue> cues = SubtitleText.parse(
                    new String(Files.readAllBytes(file.toPath()),
                            StandardCharsets.UTF_8));
            if (job.isClip()) {
                cues = SubtitleText.cut(cues, clipStart(video),
                        job.clipEndMs);
            }
            if (cues.isEmpty()) return;
            File srt = new File(job.dir, "legenda-final.srt");
            Files.write(srt.toPath(), SubtitleText.toSrt(cues)
                    .getBytes(StandardCharsets.UTF_8));
            beside = srt;
            embed(video, srt);
            beside = null;
            included = true;
        } catch (DownloadCancelledException cancelled) {
            throw cancelled;
        } catch (Exception failed) {
            android.util.Log.w("MultiDownloader",
                    "legendas fora do video: " + failed);
        }
    }

    private void await(long deadline) {
        Thread running;
        synchronized (this) {
            // Falhou a meio do download (sem rede, 429): mais uma
            // vez agora.
            if (thread != null && !thread.isAlive() && file == null
                    && !unavailable && !stopped()) {
                launch();
            }
            running = thread;
        }
        if (running == null) return;
        try {
            running.join(Math.max(1,
                    deadline - System.currentTimeMillis()));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        if (!running.isAlive()) return;
        stopped = true;
        try {
            YoutubeDL.getInstance().destroyProcessById(processId());
        } catch (Exception gone) {
            Quiet.note(gone);
        }
    }

    private void embed(File video, File srt) throws Exception {
        String name = video.getName().toLowerCase(Locale.ROOT);
        String ext = name.substring(name.lastIndexOf('.') + 1);
        String codec = ext.equals("mkv") ? "srt"
                : ext.equals("webm") ? "webvtt" : "mov_text";
        // O video e copiado, por isso precisa de lugar para dois.
        if (job.dir.getUsableSpace() < video.length() * 11 / 10) {
            throw new IOException("sem espaco para juntar");
        }
        File out = new File(job.dir, "legendado." + ext);
        try {
            Ffmpeg.run(s, job, 300_000 + video.length() / 10_000,
                    "-i", video.getAbsolutePath(),
                    "-i", srt.getAbsolutePath(),
                    "-map", "0:v", "-map", "0:a?", "-map", "1:0",
                    "-c", "copy", "-c:s", codec,
                    "-metadata:s:s:0", "language="
                            + SubtitlePicker.iso3(language),
                    "-disposition:s:0", "default",
                    out.getAbsolutePath());
            if (out.length() < video.length() * 9 / 10) {
                throw new IOException("video com legendas incompleto");
            }
            Files.move(out.toPath(), video.toPath(),
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            out.delete();
        }
    }

    /** Instante do original em que o trecho comeca de facto: o corte
     *  rapido comeca na imagem completa anterior ao inicio pedido,
     *  por isso conta-se a partir do fim. */
    private long clipStart(File video)
            throws DownloadCancelledException {
        try {
            return Math.max(0, Math.min(job.clipStartMs, job.clipEndMs
                    - Ffmpeg.videoDuration(s, job, video)));
        } catch (DownloadCancelledException cancelled) {
            throw cancelled;
        } catch (Exception unknown) {
            Quiet.note(unknown);
            return job.clipStartMs;
        }
    }

    /** Se nao deu para juntar, fica um .srt com o nome do video, que
     *  o leitor abre sozinho. */
    public void saveBeside(String videoPath) {
        if (beside == null || videoPath == null) return;
        String base = videoPath.replaceAll("\\.[^./]+$", "");
        try {
            File dest = new File(base + ".srt");
            Files.copy(beside.toPath(), dest.toPath(),
                    StandardCopyOption.REPLACE_EXISTING);
            StoragePaths.scanAsync(s, dest, "application/x-subrip");
            included = true;
        } catch (IOException failed) {
            Quiet.note(failed);
        }
    }

    /** « Legendas em português.» ou vazio, para o aviso final. */
    public String summary() {
        if (!included) return "";
        String name = Locale.forLanguageTag(language)
                .getDisplayLanguage(Lang.locale());
        return " " + (name.isEmpty()
                ? s.getString(R.string.notification_subtitles)
                : s.getString(R.string.notification_subtitles_in, name));
    }
}
