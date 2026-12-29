package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.clip.ClipParallelDownloader;

import com.sergio.multidownload.download.direct.NativeDownloader;

import com.sergio.multidownload.download.fetch.MetadataFetcher;

import com.sergio.multidownload.data.OrphanCleaner;
import com.sergio.multidownload.lyrics.LyricsManager;
import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.services.CookieHelper;
import com.sergio.multidownload.services.YtDlpRuntime;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Descarrega com o yt-dlp embutido (atualizado a cada utilização), com
 * notificação de progresso. É o motor que as apps de download sérias usam:
 * resolve a assinatura e os tokens que os servidores exigem.
 *
 * O servico guarda o estado partilhado e a API publica; a logica vive em
 * ficheiros separados por responsabilidade: DownloadEngine (download),
 * ServiceCommands (comandos), DownloadQueue (fila/pausa), PausedJobs
 * (pausa persistente), MetadataFetcher, NativeDownloader, YtDlpExecutor,
 * RequestBuilder, DownloadNotifications, SizeFetcher/SizeProbe (tamanhos),
 * ClipPreviewFetcher, ClipParallelDownloader/ClipCutter/SidxParser
 * (trecho rapido paralelo), DownloadStarter, StaleStateCleaner, JobPaths,
 * AudioCoverHelper, GallerySaver, e nos pacotes services (YtDlpRuntime,
 * CookieHelper), data (OrphanCleaner), utils e models (DownloadJob).
 */
public class YtDlpService extends Service {
    public static void cleanupOrphansAsync(Context context) {
        OrphanCleaner.cleanupOrphansAsync(context,
                () -> currentJobs.keySet());
    }

    // Colaboradores (um por responsabilidade; todos partilham o
    // estado deste servico).
    public final DownloadQueue queue = new DownloadQueue(this);
    public final ConnectionGate gate = new ConnectionGate(this);
    public final NetworkWatcher network = new NetworkWatcher(this);
    public final PausedJobs pausedJobs = new PausedJobs(this);
    public final JobPaths jobPaths = new JobPaths(this);
    public final MetadataFetcher metadata = new MetadataFetcher(this);
    public final RequestBuilder requestBuilder = new RequestBuilder(this);
    public final NativeDownloader nativeDownloader = new NativeDownloader(this);
    public final ClipParallelDownloader clipDownloader =
            new ClipParallelDownloader(this);
    public final YtDlpExecutor ytExecutor = new YtDlpExecutor(this);
    public final AudioCoverHelper coverHelper = new AudioCoverHelper(this);
    public final GallerySaver gallerySaver = new GallerySaver(this);
    public final DownloadNotifications notifications =
            new DownloadNotifications(this);
    public final DownloadEngine engine = new DownloadEngine(this);
    public final ServiceCommands commands = new ServiceCommands(this);

    // Actualizacao diaria em fundo, nunca no caminho de um
    // download: dentro do INIT_LOCK, um update lento (rede fraca)
    // prendia TODOS os downloads/metadados/dialogos atras dele
    // durante minutos. So corre sem processos yt-dlp activos e
    // sem jobs registados; se nao der agora, fica devido.
    private static final java.util.concurrent.atomic.AtomicBoolean
            UPDATING = new java.util.concurrent.atomic.AtomicBoolean(false);

    public static void maybeUpdateInBackground(Context context) {
        Context app = context.getApplicationContext();
        // App nova (pacote renomeado): o yt-dlp embutido pode ja
        // estar velho e dar 403 no YouTube. A PRIMEIRA actualizacao
        // corre mesmo em dados moveis; as diarias seguintes so em
        // rede nao medida (poupanca de dados do Sergio).
        boolean neverUpdated = app.getSharedPreferences(
                "multidownload", MODE_PRIVATE)
                .getLong("ytdlp_updated_at", 0) == 0;
        if ((YtDlpRuntime.isMetered(app) && !neverUpdated)
                || !YtDlpRuntime.updateDue(app)) return;
        if (!UPDATING.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                boolean onlyDormant = true;
                for (DownloadJob j : jobsById.values()) {
                    if (!j.dormantPaused) { onlyDormant = false; break; }
                }
                if (YtDlpRuntime.EXECUTING.get() == 0 && onlyDormant) {
                    YtDlpRuntime.ensureYtDlpInit(app);
                    YtDlpRuntime.updateIfDue(app);
                }
            } catch (Exception ignored) {
                Quiet.note(ignored);
            } finally {
                UPDATING.set(false);
            }
        }).start();
    }

    // Pre-aquecer uma vez por processo, em fundo, ao abrir a app:
    // inicializacao e a actualizacao diaria do yt-dlp saem do
    // «A preparar» do primeiro download. Se ja houver um download
    // a correr (ex.: partilhado antes de abrir a app), a
    // actualizacao espera pelo caminho normal do download.
    public static void prewarm(Context context) {
        if (!YtDlpRuntime.PREWARMED.compareAndSet(false, true)) return;
        Context app = context.getApplicationContext();
        cleanupOrphansAsync(app);
        new Thread(() -> {
            try {
                YtDlpRuntime.ensureInit(app);
            } catch (Exception ignored) {
                return;
            }
            // Update diario so em rede nao medida e em fundo,
            // sem cadeado: em dados moveis nao gastar MB sem ele
            // pedir; fica devido para o proximo Wi-Fi.
            maybeUpdateInBackground(app);
        }).start();
    }

    public final ExecutorService executor = Executors.newCachedThreadPool();

    // Fila por sequencia (ver pipeline abaixo). Os pendentes
    // buscam os metadados enquanto esperam.
    public final java.util.ArrayDeque<DownloadJob> pendingQueue =
            new java.util.ArrayDeque<>();

    public int preparingCount = 0;

    // Execucao actual de cada id (objecto DownloadJob), para os botoes
    // Pausar/Retomar chegarem ao job certo.
    public static final java.util.concurrent.ConcurrentHashMap<Long, DownloadJob>
            jobsById = new java.util.concurrent.ConcurrentHashMap<>();

    public NotificationManager notificationManager;

    // Downloads em fila/em curso: o serviço só fecha quando chega a zero,
    // para partilhar vários vídeos seguidos não matar os seguintes.
    public final java.util.concurrent.atomic.AtomicInteger activeJobs =
            new java.util.concurrent.atomic.AtomicInteger(0);

    // Sequencia unica por execucao (ver DownloadJob.seq) e a execucao actual
    // de cada id, para o Cancelar matar os processos certos.
    public static final java.util.concurrent.atomic.AtomicLong SEQ =
            new java.util.concurrent.atomic.AtomicLong(0);

    public static final java.util.concurrent.ConcurrentHashMap<Long, Long>
            currentSeq = new java.util.concurrent.ConcurrentHashMap<>();

    // Downloads cancelados pelo utilizador: sem isto, matar o processo
    // fazia o catch tentar outra vez sem cookies (cancelar reiniciava
    // o download) ou marcar «Falhou» por cima de «Cancelado».
    public static final java.util.Set<Long> cancelledIds =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    // Titulo de cada download, para a notificacao dele se distinguir
    // das outras em paralelo.
    public static final java.util.concurrent.ConcurrentHashMap<Long, String>
            titles = new java.util.concurrent.ConcurrentHashMap<>();

    // Token por execucao: Repetir reutiliza o id, e um cancelamento
    // da execucao antiga nao pode matar nem marcar a nova.
    public static final java.util.concurrent.ConcurrentHashMap<Long, Object>
            currentJobs = new java.util.concurrent.ConcurrentHashMap<>();

    public static final java.util.Set<Object> cancelledTokens =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Re-ler a sessao agora (o Sergio pode ter feito login no
     *  Mais depois de o job entrar na fila) e reescrever o
     *  ficheiro de cookies do job. */
    public void refreshJobCookies(DownloadJob job) {
        String fresh = CookieHelper.sessionCookies(job.url);
        if (fresh == null || fresh.isEmpty()) return;
        if (fresh.equals(job.cookies) && job.cookieFile != null
                && job.cookieFile.isFile()) return;
        File old = job.cookieFile;
        job.cookies = fresh;
        job.cookieFile = writeCookies(job.url, fresh,
                job.downloadId + "-" + job.seq);
        if (old != null && !old.equals(job.cookieFile)) old.delete();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        StaleStateCleaner.reconcileGhosts(this);
        notificationManager = (NotificationManager)
                getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    DownloadNotifications.CHANNEL_ID, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW);
            notificationManager.createNotificationChannel(channel);
        }
        network.start();
    }

    @Override
    public void onDestroy() {
        network.stop();
        super.onDestroy();
    }

    public LyricsManager lyrics() {
        return new LyricsManager(this);
    }

    public File writeCookies(String url, String cookies, String suffix) {
        return CookieHelper.writeCookiesFile(this, url, cookies, suffix);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return commands.handle(intent, flags, startId);
    }

    /** Android 15+: 6 h de dataSync por dia com a app em
     *  segundo plano. Sem stopSelf() em poucos segundos o
     *  sistema fecha a app com excepcao fatal; aqui os
     *  downloads ficam Pausados, com os parciais guardados. */
    @Override
    public void onTimeout(int startId, int fgsType) {
        android.util.Log.w("MultiDownloader",
                "limite diario do servico atingido: a pausar");
        try {
            queue.suspendAllForTimeout();
        } finally {
            notifications.stopForegroundAndClearSummary();
            stopSelf();
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
