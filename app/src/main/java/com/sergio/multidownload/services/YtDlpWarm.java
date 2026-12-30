package com.sergio.multidownload.services;

import com.sergio.multidownload.utils.Quiet;
import android.content.Context;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLException;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Um yt-dlp ja arrancado, a espera do proximo link. Arrancar o
 *  Python e carregar o yt-dlp e quase todo o tempo de uma extraccao
 *  que nao e rede; aqui isso faz-se antes de haver link. Cada
 *  processo serve um so pedido. */
public final class YtDlpWarm {
    private YtDlpWarm() {}

    /** Codigo de saida do ytdlp_warm.py quando nem chegou ao
     *  yt-dlp: o pedido faz-se pela via normal. */
    static final int UNUSABLE = 97;
    private static final long IDLE_MS = 10 * 60 * 1000;

    private static final Object LOCK = new Object();
    private static Process idle;
    // Actualizacao a trocar o yt-dlp: nao arrancar nada.
    private static boolean paused;

    /** Deixa um pronto, se ainda nao houver. Nao bloqueia. */
    public static void prepare(Context context) {
        Context app = context.getApplicationContext();
        synchronized (LOCK) {
            if (paused || idle != null && idle.isAlive()) return;
        }
        Thread starter = new Thread(() -> {
            try {
                YtDlpRuntime.ensureYtDlpInit(app);
                String script = script(app);
                Process process;
                synchronized (LOCK) {
                    if (paused || idle != null && idle.isAlive()) return;
                    process = start(app, script);
                    idle = process;
                }
                Thread.sleep(IDLE_MS);
                synchronized (LOCK) {
                    if (idle != process) return;
                    idle = null;
                }
                process.destroy();
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
        }, "ytdlp-warm");
        starter.setDaemon(true);
        starter.start();
    }

    /** Antes de trocar o yt-dlp; chamar resume no fim. */
    static void pause() {
        Process process;
        synchronized (LOCK) {
            paused = true;
            process = idle;
            idle = null;
        }
        if (process != null) process.destroy();
    }

    static void resume() {
        synchronized (LOCK) {
            paused = false;
        }
    }

    /** O mesmo que YoutubeDL.execute, no processo ja pronto; null se
     *  nao houver nenhum que sirva. */
    public static String run(Context context, YoutubeDLRequest request,
            long timeoutMs) throws YoutubeDLException {
        Process process;
        synchronized (LOCK) {
            process = idle;
            idle = null;
        }
        if (process == null || !process.isAlive()) return null;
        // As opcoes que a biblioteca junta a todos os pedidos.
        String bin = context.getApplicationInfo().nativeLibraryDir;
        List<String> args = new ArrayList<>(Arrays.asList(
                "--no-cache-dir",
                "--js-runtimes", "quickjs:" + bin + "/libqjs.so",
                "--ffmpeg-location", bin + "/libffmpeg.so"));
        args.addAll(request.buildCommand());
        return exchange(process, args, timeoutMs);
    }

    static String exchange(Process process, List<String> args,
            long timeoutMs) throws YoutubeDLException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try {
            Thread outReader = drain(process.getInputStream(), out);
            Thread errReader = drain(process.getErrorStream(), err);
            try (OutputStream in = process.getOutputStream()) {
                in.write((new org.json.JSONArray(args) + "\n")
                        .getBytes(StandardCharsets.UTF_8));
            } catch (IOException gone) {
                // Morto pelo sistema enquanto esperava.
                return null;
            }
            if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                throw new YoutubeDLException("yt-dlp sem resposta");
            }
            outReader.join(2000);
            errReader.join(2000);
            int code = process.exitValue();
            if (code == 0) return text(out);
            // Acima de 128: terminado pelo sistema, nao pelo yt-dlp.
            if (code == UNUSABLE || code > 128) return null;
            throw new YoutubeDLException(text(err));
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new YoutubeDLException(stopped);
        } finally {
            process.destroy();
        }
    }

    private static String text(ByteArrayOutputStream bytes) {
        synchronized (bytes) {
            return new String(bytes.toByteArray(),
                    StandardCharsets.UTF_8);
        }
    }

    private static Thread drain(InputStream in,
            ByteArrayOutputStream to) {
        Thread reader = new Thread(() -> {
            byte[] buffer = new byte[16384];
            try {
                int read;
                while ((read = in.read(buffer)) != -1) {
                    synchronized (to) {
                        to.write(buffer, 0, read);
                    }
                }
            } catch (IOException ignored) {
                // Processo terminado.
            }
        });
        reader.setDaemon(true);
        reader.start();
        return reader;
    }

    private static String script(Context context) throws IOException {
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        try (InputStream in =
                context.getAssets().open("ytdlp_warm.py")) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                text.write(buffer, 0, read);
            }
        }
        return new String(text.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Mesmo Python, pastas e ambiente que a biblioteca usa. */
    private static Process start(Context context, String script)
            throws IOException {
        String bin = context.getApplicationInfo().nativeLibraryDir;
        File base = new File(context.getNoBackupFilesDir(),
                YoutubeDL.baseName);
        String packages = base + "/packages/";
        String python = packages + "python/usr";
        String ytDlp = base + "/" + YoutubeDL.ytdlpDirName + "/"
                + YoutubeDL.ytdlpBin;
        ProcessBuilder builder = new ProcessBuilder(
                bin + "/libpython.so", "-c", script, ytDlp);
        Map<String, String> env = builder.environment();
        env.put("LD_LIBRARY_PATH", python + "/lib:"
                + packages + "ffmpeg/usr/lib:"
                + packages + "aria2c/usr/lib");
        env.put("SSL_CERT_FILE", python + "/etc/tls/cert.pem");
        env.put("PATH", System.getenv("PATH") + ":" + bin);
        env.put("PYTHONHOME", python);
        env.put("HOME", python);
        env.put("TMPDIR", context.getCacheDir().getAbsolutePath());
        return builder.start();
    }
}
