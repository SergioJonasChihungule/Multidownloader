package com.sergio.multidownload.lyrics;

import com.sergio.multidownload.data.AppSettings;
import com.sergio.multidownload.download.subtitle.SubtitlePicker;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.engine.StoragePaths;

import android.content.Context;
import android.net.Uri;

import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import java.io.File;

/** Letra .lrc: legendas originais do YouTube e LRCLIB como segunda fonte. */
public final class LyricsManager {
    /** Nome das legendas que podem nao ser as originais. */
    public static final String OTHER = "lyrics-other";

    private final Context context;

    public LyricsManager(Context context) {
        this.context = context;
    }

    /** Definicoes: guardar a letra ao lado de cada musica. */
    private boolean enabled() {
        return new AppSettings(context).lyrics();
    }

    // Legendas para o .lrc, sem pedir faixas traduzidas: "pt.*,en.*"
    // apanhava as automáticas traduzidas do YouTube (pt-en, en-de-DE,
    // ...), que o YouTube recusa com HTTP 429 — foi o erro da captura
    // do Sérgio — e uma falha deitava fora até a faixa boa já baixada.
    // Agora: 1) legendas manuais pt/en; 2) automática ORIGINAL
    // (".*-orig", a letra na língua da música). Nunca traduzidas.
    // Cada tentativa é isolada e o que já tiver caído na pasta conta,
    // mesmo que o pedido termine em erro.
    public boolean fetchLyrics(String url, File dir, String sourceName,
                                File cookieFile, String processSuffix) {
        return fetchLyrics(url, dir, sourceName, cookieFile,
                processSuffix, null);
    }

    // Com o JSON ja extraido pelo download/dialogo, as legendas
    // saem dele sem nova extraccao; se os URLs tiverem caducado,
    // repete pelo URL como antes.
    public boolean fetchLyrics(String url, File dir, String sourceName,
                                File cookieFile, String processSuffix,
                                File infoFile) {
        if (!enabled()) return false;
        if (infoFile != null && infoFile.isFile()
                && infoFile.length() > 0) {
            if (fetchLyricsFrom(url, dir, sourceName, cookieFile,
                    processSuffix, infoFile)) {
                return true;
            }
        }
        return fetchLyricsFrom(url, dir, sourceName, cookieFile,
                processSuffix, null);
    }

    private boolean fetchLyricsFrom(String url, File dir,
                                    String sourceName, File cookieFile,
                                    String processSuffix, File infoFile) {
        String base = sourceName.replaceAll("\\.[^.]+$", "");
        // Letra original primeiro: automática na língua da música,
        // depois as legendas manuais nessa língua. As restantes ficam
        // à parte (OTHER): podem ser traduções e só servem se nem o
        // LRCLIB tiver a letra.
        String manual = originalManual(infoFile);
        String[][] attempts = {
                {"--write-auto-subs", ".*-orig", base},
                {"--write-subs", manual, base},
                {"--write-subs", "all,-live_chat", OTHER},
        };
        for (String[] attempt : attempts) {
            if (hasSubtitleFiles(dir, base)) return true;
            if (attempt[1] == null) continue;
            try {
                YoutubeDLRequest request = infoFile != null
                        ? new YoutubeDLRequest(
                                java.util.Collections.<String>emptyList())
                        : new YoutubeDLRequest(url);
                if (infoFile != null) {
                    request.addOption("--load-info-json",
                            infoFile.getAbsolutePath());
                }
                request.addOption("--skip-download");
                if (infoFile == null && url != null
                        && (url.contains("youtube.com")
                                || url.contains("youtu.be"))) {
                    // Sem JSON reutilizavel, extrair pelo cliente
                    // visionos: o por omissao pagava o desafio JS
                    // (10-16 s) so para ir buscar legendas, a
                    // competir com o download. Se nao houver
                    // legendas neste cliente, o LRCLIB cobre.
                    request.addOption("--extractor-args",
                            "youtube:player_client=visionos");
                }
                request.addOption("--socket-timeout", "5");
                request.addOption("--retries", "0");
                request.addOption("--extractor-retries", "0");
                request.addOption(attempt[0]);
                request.addOption("--sub-langs", attempt[1]);
                request.addOption("--sub-format", "vtt/srt/best");
                request.addOption("--no-playlist");
                request.addOption("--no-warnings");
                if (cookieFile != null) {
                    request.addOption("--cookies",
                            cookieFile.getAbsolutePath());
                }
                // "%" no título seria lido como campo do modelo de
                // saída e o ficheiro nascia com outro nome.
                request.addOption("-o", new File(dir,
                        attempt[2].replace("%", "%%")
                                + ".%(ext)s").getAbsolutePath());
                YoutubeDL.getInstance().execute(request, "vd-lrc-" + processSuffix, null);
            } catch (Exception ignored) {
                // Falha nesta tentativa (ex.: 429): tenta a seguinte;
                // o MP3 já está guardado e não é afetado.
                Quiet.note(ignored);
            }
        }
        return hasSubtitleFiles(dir, base)
                || hasSubtitleFiles(dir, OTHER);
    }

    private static String originalManual(File infoFile) {
        if (infoFile == null) return null;
        try {
            String track = SubtitlePicker.originalManual(
                    new org.json.JSONObject(new String(
                            java.nio.file.Files.readAllBytes(
                                    infoFile.toPath()),
                            java.nio.charset.StandardCharsets.UTF_8)));
            return track == null ? null
                    : SubtitlePicker.pattern(track);
        } catch (Exception unreadable) {
            Quiet.note(unreadable);
            return null;
        }
    }

    public boolean hasSubtitleFiles(File dir, String base) {
        File[] files = dir.listFiles();
        if (files == null) return false;
        for (File f : files) {
            String lower = f.getName().toLowerCase(java.util.Locale.ROOT);
            if (f.getName().startsWith(base + ".")
                    && f.length() > 0
                    && (lower.endsWith(".lrc") || lower.endsWith(".vtt")
                    || lower.endsWith(".srt"))) {
                return true;
            }
        }
        return false;
    }







    // Letras de um download anterior nao podem emparelhar com este.
    public void cleanStaleLyrics(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            String name = f.getName().toLowerCase(java.util.Locale.ROOT);
            if (name.startsWith("lyrics-temp.")
                    || name.startsWith(OTHER + ".")
                    || name.startsWith("lyrics-lrclib.")) {
                f.delete();
            }
        }
    }

    public String saveLyrics(File dir, String sourceName,
                               String savedName) {
        // So os .lrc desta musica (nome-base + ".<lang>.lrc"): antes
        // apanhava o primeiro .lrc da pasta temporaria, que podia ser
        // de outra musica deixado por um download anterior.
        String sourceBase = sourceName.replaceAll("\\.[^.]+$", "");
        String savedBase = savedName.replaceAll("\\.[^.]+$", "");
        java.util.List<File> matches = new java.util.ArrayList<>();
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                String name = f.getName();
                String lower = name.toLowerCase(java.util.Locale.ROOT);
                if ((name.startsWith(sourceBase + ".")
                        || name.startsWith("lyrics-temp.")
                        || name.startsWith(OTHER + ".")
                        || name.equals("lyrics-lrclib.lrc"))
                        && (lower.endsWith(".lrc")
                        || lower.endsWith(".vtt")
                        || lower.endsWith(".srt"))) {
                    matches.add(f);
                }
            }
        }
        if (matches.isEmpty()) return null;
        // Preferencia: letra ORIGINAL primeiro (automatica "-orig" ou
        // manual na lingua da musica, como o Sergio pediu), depois o
        // LRCLIB. As outras, talvez traduzidas, ficam para ultimo.
        File chosen = null;
        String[] preference = {"lyrics-temp.", "lyrics-lrclib", ".pt.",
                ".pt-br.", ".pt-pt.", ".en.", ".en-us.", ".en-gb."};
        for (String lang : preference) {
            for (File f : matches) {
                if (f.getName().toLowerCase(java.util.Locale.ROOT)
                        .contains(lang)) {
                    chosen = f;
                    break;
                }
            }
            if (chosen != null) break;
        }
        if (chosen == null) chosen = matches.get(0);
        Uri uri = null;
        try {
            String lrc = LrcConverter.toLrc(chosen);
            if (lrc.trim().isEmpty()) {
                // Sem linhas convertidas nao se guarda um .lrc vazio
                // a anunciar letra que nao existe.
                for (File f : matches) f.delete();
                return null;
            }
            byte[] bytes = lrc.getBytes(
                    java.nio.charset.StandardCharsets.UTF_8);
            // Raiz: MultiDownloader/audio, ao lado do audio.
            java.io.File folder = com.sergio.multidownload.download.engine
                    .StoragePaths.audioDir();
            com.sergio.multidownload.download.engine.StoragePaths.ensure(folder);
            java.io.File dest = new java.io.File(folder,
                    com.sergio.multidownload.download.engine.StoragePaths
                            .safeFileName(savedBase + ".lrc"));
            java.nio.file.Files.write(dest.toPath(), bytes);
            return com.sergio.multidownload.download.engine
                    .StoragePaths.AUDIO_LABEL;
        } catch (Exception ignored) {
            if (uri != null) {
                try {
                    context.getContentResolver().delete(uri, null, null);
                } catch (Exception ignored2) {
                    Quiet.note(ignored2);
                }
            }
        } finally {
            // Limpa todos os .lrc desta musica da pasta temporaria,
            // para nao contaminarem o proximo download.
            for (File f : matches) f.delete();
        }
        return null;
    }


    public String toLrc(File subs) throws Exception {
        return LrcConverter.toLrc(subs);
    }

    public java.util.List<String> flushCue(StringBuilder out,
            String stamp, java.util.List<String> cue,
            java.util.List<String> previousCue) {
        return LrcConverter.flushCue(out, stamp, cue, previousCue);
    }

    public void fetchLrclib(File dir, String title, String artist,
                            String track, long duration) {
        if (!enabled()) return;
        LrclibClient.fetchLrclib(dir, title, artist, track, duration);
    }

    public String searchLrclib(String query, long duration)
            throws Exception {
        return LrclibClient.searchLrclib(query, duration);
    }

    public String cleanSongTitle(String title) {
        return LrclibClient.cleanSongTitle(title);
    }
}
