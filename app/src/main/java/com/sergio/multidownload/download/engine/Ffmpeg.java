package com.sergio.multidownload.download.engine;

import android.content.Context;

import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.utils.Quiet;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** O ffmpeg embutido sobre ficheiros locais (libffmpeg.so na pasta
 *  nativa + libs extraidas, o mesmo ambiente que a biblioteca
 *  yt-dlp monta). */
public final class Ffmpeg {
    private Ffmpeg() { }

    /** Espera pelo fim; lanca se falhar, se passar do prazo ou se o
     *  download for cancelado. */
    public static void run(Context context, DownloadJob job,
            long timeoutMs, String... args) throws Exception {
        List<String> command = new ArrayList<>(Arrays.asList(
                "-y", "-nostdin", "-v", "error"));
        command.addAll(Arrays.asList(args));
        execute(context, job, timeoutMs, "libffmpeg.so", command);
    }

    /** Duracao da imagem que os leitores mostram, em ms. O ffmpeg
     *  corta um trecho escondendo o que vem antes do inicio, e o
     *  MediaMetadataRetriever conta tambem essa parte. */
    public static long videoDuration(Context context,
            DownloadJob job, File video) throws Exception {
        String seconds = execute(context, job, 15_000,
                "libffprobe.so", Arrays.asList("-v", "error",
                        "-select_streams", "v:0",
                        "-show_entries", "stream=duration",
                        "-of", "default=nk=1:nw=1",
                        video.getAbsolutePath()));
        return Math.round(Double.parseDouble(seconds.trim()) * 1000);
    }

    private static String execute(Context context, DownloadJob job,
            long timeoutMs, String binary, List<String> args)
            throws Exception {
        File program = new File(context.getApplicationInfo()
                .nativeLibraryDir, binary);
        if (!program.isFile()) {
            throw new IOException(binary + " nao encontrado");
        }
        File packages = new File(new File(
                context.getNoBackupFilesDir(), "youtubedl-android"),
                "packages");
        String ld = new File(packages, "python/usr/lib")
                .getAbsolutePath() + ":"
                + new File(packages, "ffmpeg/usr/lib")
                        .getAbsolutePath() + ":"
                + new File(packages, "aria2c/usr/lib")
                        .getAbsolutePath();
        List<String> command = new ArrayList<>();
        command.add(program.getAbsolutePath());
        command.addAll(args);
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.environment().put("LD_LIBRARY_PATH", ld);
        pb.redirectErrorStream(true);
        Process proc = pb.start();
        StringBuilder log = new StringBuilder();
        Thread reader = new Thread(() -> {
            try (java.io.BufferedReader br =
                         new java.io.BufferedReader(
                                 new java.io.InputStreamReader(
                                         proc.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    synchronized (log) {
                        if (log.length() < 4000) {
                            log.append(line).append('\n');
                        }
                    }
                }
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
        });
        reader.setDaemon(true);
        reader.start();
        long deadline = System.currentTimeMillis() + timeoutMs;
        try {
            while (!proc.waitFor(100,
                    java.util.concurrent.TimeUnit.MILLISECONDS)) {
                if (YtDlpService.cancelledTokens.contains(job.token)) {
                    throw new DownloadCancelledException();
                }
                if (System.currentTimeMillis() > deadline) {
                    throw new IOException("ffmpeg demorou demais");
                }
            }
        } finally {
            proc.destroy();
        }
        reader.join(1000);
        synchronized (log) {
            if (proc.exitValue() != 0) {
                throw new IOException("ffmpeg falhou ("
                        + proc.exitValue() + ") "
                        + log.toString().trim());
            }
            return log.toString();
        }
    }
}
