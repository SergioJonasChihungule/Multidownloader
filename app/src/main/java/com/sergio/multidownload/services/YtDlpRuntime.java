package com.sergio.multidownload.services;

import com.sergio.multidownload.utils.Quiet;
import android.content.Context;
import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;

/** Inicializacao/actualizacao do yt-dlp+FFmpeg e rede medida. Extraido de YtDlpService sem mudar comportamento. */
public final class YtDlpRuntime {
    private YtDlpRuntime() {}

    public static final Object INIT_LOCK = new Object();

    public static final java.util.concurrent.atomic.AtomicBoolean
            PREWARMED = new java.util.concurrent.atomic.AtomicBoolean(false);

    // Processos yt-dlp de download a correr: a actualizacao diaria
    // nao pode trocar o binario por baixo deles.
    public static final java.util.concurrent.atomic.AtomicInteger
            EXECUTING = new java.util.concurrent.atomic.AtomicInteger(0);

    // Inicializacao unica e serializada do yt-dlp + FFmpeg. Antes
    // cada sitio chamava init() por sua conta, sem cadeado: o
    // pre-aquecimento da v2.74 podia inicializar ao mesmo tempo
    // que um download/metadados/pesquisa, e so aquecia o yt-dlp
    // (a conversao pagava o FFmpeg no primeiro download).
    // Flags separados: ensureYtDlpInit marcava «initialized» sem
    // inicializar o FFmpeg e o ensureInit seguinte ja nao o fazia
    // (a conversao pagava/falhava no primeiro download).
    public static volatile boolean ytDlpInitialized;

    public static volatile boolean ffmpegInitialized;

    public static void ensureInit(Context context) throws Exception {
        if (ytDlpInitialized && ffmpegInitialized) return;
        synchronized (INIT_LOCK) {
            if (!ytDlpInitialized) {
                initYtDlp(context);
            }
            if (!ffmpegInitialized) {
                FFmpeg.getInstance().init(context);
                ffmpegInitialized = true;
            }
        }
    }

    // Com INIT_LOCK e antes de ytDlpInitialized: nenhum processo
    // desta app esta a ler o yt-dlp quando ele muda para pasta.
    private static void initYtDlp(Context context) throws Exception {
        YoutubeDL.getInstance().init(context);
        YtDlpUnpacker.unpack(context);
        ytDlpInitialized = true;
    }

    // So yt-dlp (dialogo/metadados): nao pagar FFmpeg nem esperar
    // pela actualizacao diaria do pre-aquecimento.
    public static void ensureYtDlpInit(Context context) throws Exception {
        if (ytDlpInitialized) return;
        synchronized (INIT_LOCK) {
            if (ytDlpInitialized) return;
            initYtDlp(context);
        }
    }

    // Rede medida (dados moveis / Wi-Fi com limite): poupar dados
    // em tudo o que nao foi pedido explicitamente (prefetch,
    // preload, update diario, capas HQ). Downloads e tamanhos
    // exactos pedidos pelo Sergio nao sao afectados.
    public static boolean isMetered(Context context) {
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) context
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
            return cm != null && cm.isActiveNetworkMetered();
        } catch (Exception ignored) {
            return false;
        }
    }

    // Actualizar o yt-dlp no maximo uma vez por dia. Registar a
    // tentativa ANTES: se falhasse sem registar, todos os
    // downloads seguintes tentavam outra vez no «A preparar».
    // Chamar com INIT_LOCK adquirido. Devolve true se tentou.
    // Serializa actualizacao diaria e forcada (403): nunca
    // duas ao mesmo tempo a trocar o binario.
    private static final Object UPDATE_LOCK = new Object();

    public static boolean updateIfDue(Context context) {
        synchronized (UPDATE_LOCK) {
            android.content.SharedPreferences prefs =
                    context.getSharedPreferences("multidownload",
                            Context.MODE_PRIVATE);
            long lastUpdate = prefs.getLong("ytdlp_updated_at", 0);
            if (System.currentTimeMillis() - lastUpdate
                    <= 24L * 60 * 60 * 1000) return false;
            // Registar a tentativa ANTES (diaria): se falhasse
            // sem registar, todos os downloads seguintes
            // tentavam outra vez no «A preparar».
            prefs.edit().putLong("ytdlp_updated_at",
                    System.currentTimeMillis()).apply();
            try {
                ensureYtDlpInit(context);
                YtDlpWarm.pause();
                YoutubeDL.getInstance().updateYoutubeDL(
                        context,
                        YoutubeDL.UpdateChannel.STABLE.INSTANCE);
                YtDlpUnpacker.unpack(context);
            } catch (Exception ignored) {
                // Sem rede para atualizar: usa a versao embutida.
                Quiet.note(ignored);
            } finally {
                YtDlpWarm.resume();
            }
            return true;
        }
    }

    // 403 persistente pode ser yt-dlp velho (app nova sem a
    // primeira actualizacao, ex. so em dados moveis): forcar uma
    // actualizacao antes do ultimo retry, uma vez por processo e
    // sem processos a executar por baixo.
    public static final java.util.concurrent.atomic.AtomicBoolean
            FORCED_UPDATE = new java.util.concurrent.atomic.AtomicBoolean(false);

    public static void forceUpdateOnce(Context context) {
        if (!FORCED_UPDATE.compareAndSet(false, true)) return;
        // Nunca trocar o binario com outro download a executar
        // o yt-dlp: adiar (repoe a flag) para um proximo 403.
        // Quem chama esta entre execucoes, por isso EXECUTING
        // so conta os outros.
        if (EXECUTING.get() > 0) {
            FORCED_UPDATE.set(false);
            return;
        }
        synchronized (UPDATE_LOCK) {
            try {
                ensureYtDlpInit(context);
                YtDlpWarm.pause();
                YoutubeDL.getInstance().updateYoutubeDL(context,
                        YoutubeDL.UpdateChannel.STABLE.INSTANCE);
                YtDlpUnpacker.unpack(context);
                // So marcar depois de atualizar: antes, uma
                // falha de rede marcava como feita e suprimia
                // a diaria por 24 h sem ter atualizado nada.
                context.getSharedPreferences("multidownload",
                        Context.MODE_PRIVATE).edit()
                        .putLong("ytdlp_updated_at",
                                System.currentTimeMillis()).apply();
            } catch (Exception ignored) {
                FORCED_UPDATE.set(false);
            } finally {
                YtDlpWarm.resume();
            }
        }
    }

    public static boolean updateDue(Context context) {
        long lastUpdate = context.getSharedPreferences(
                "multidownload", Context.MODE_PRIVATE)
                .getLong("ytdlp_updated_at", 0);
        return System.currentTimeMillis() - lastUpdate
                > 24L * 60 * 60 * 1000;
    }
}
