package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.data.AppSettings;
import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.utils.DownloadErrors;
import com.sergio.multidownload.utils.ProgressUtils;
import com.sergio.multidownload.utils.Quiet;
import com.yausername.youtubedl_android.YoutubeDL;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.HandlerThread;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.atomic.AtomicInteger;

/** Queda da ligacao: os downloads em curso ficam «Aguardando pela
 *  ligação...» com os parciais intactos e continuam sozinhos, de
 *  onde pararam, quando a Internet volta. O lugar na fila mantem-se:
 *  sem rede, os pendentes nao comecam. */
public final class NetworkWatcher {
    /** Passar do Wi-Fi para os dados moveis deixa um instante sem
     *  rede: nao pausar por isso. */
    private static final long LOSS_GRACE_MS = 2000;
    private static final long FIRST_RETRY_MS = 5000;
    private static final long MAX_RETRY_MS = 60000;
    private static final int PROBE_TIMEOUT_MS = 5000;
    /** Respostas vazias (204). Dois donos diferentes: um deles em
     *  baixo ou bloqueado nao e falta de Internet. */
    private static final String[] PROBES = {
            "https://www.gstatic.com/generate_204",
            "https://cp.cloudflare.com/generate_204"
    };

    private final YtDlpService s;
    private final AtomicInteger changes = new AtomicInteger();
    private final Object probeLock = new Object();
    private long probedAt;
    private boolean probeResult;
    private ConnectivityManager manager;
    private ConnectivityManager.NetworkCallback callback;
    private HandlerThread thread;
    private Handler handler;
    private long retryMs = FIRST_RETRY_MS;
    // So em start(): o servico cria este objecto antes de o Android
    // lhe dar o contexto, e ler preferencias ai fechava a app.
    private AppSettings settings;
    // As preferencias so guardam uma referencia fraca.
    private final SharedPreferences.OnSharedPreferenceChangeListener
            wifiOnlyChanged = (prefs, key) -> {
                if (!AppSettings.WIFI_ONLY.equals(key)) return;
                handler.post(this::holdRunning);
                checkNow();
            };
    private final Runnable check = this::resumeIfOnline;
    private final Runnable holdAll = this::holdRunning;

    public NetworkWatcher(YtDlpService s) {
        this.s = s;
    }

    public void start() {
        settings = new AppSettings(s);
        thread = new HandlerThread("rede-downloads");
        thread.start();
        handler = new Handler(thread.getLooper());
        settings.prefs().registerOnSharedPreferenceChangeListener(
                wifiOnlyChanged);
        manager = (ConnectivityManager)
                s.getSystemService(Context.CONNECTIVITY_SERVICE);
        callback = new ConnectivityManager.NetworkCallback() {
            private boolean validated;

            @Override
            public void onAvailable(Network network) {
                changes.incrementAndGet();
                validated = false;
                handler.removeCallbacks(holdAll);
                // Do Wi-Fi para os dados moveis: com «So por Wi-Fi»
                // os que estao a correr param.
                if (settings.wifiOnly()) {
                    handler.postDelayed(holdAll, LOSS_GRACE_MS);
                }
                checkNow();
            }

            @Override
            public void onCapabilitiesChanged(Network network,
                    NetworkCapabilities caps) {
                boolean now = caps.hasCapability(
                        NetworkCapabilities.NET_CAPABILITY_VALIDATED);
                if (now && !validated) checkNow();
                validated = now;
            }

            @Override
            public void onLost(Network network) {
                changes.incrementAndGet();
                handler.removeCallbacks(holdAll);
                handler.postDelayed(holdAll, LOSS_GRACE_MS);
            }
        };
        try {
            manager.registerDefaultNetworkCallback(callback, handler);
        } catch (RuntimeException e) {
            callback = null;
            Quiet.note(e);
        }
    }

    public void stop() {
        settings.prefs().unregisterOnSharedPreferenceChangeListener(
                wifiOnlyChanged);
        if (callback != null) {
            manager.unregisterNetworkCallback(callback);
            callback = null;
        }
        if (thread != null) thread.quitSafely();
    }

    /** Muda a cada ligacao perdida ou ganha. */
    public int changes() {
        return changes.get();
    }

    private boolean hasNetwork() {
        if (manager == null) return true;
        try {
            Network active = manager.getActiveNetwork();
            NetworkCapabilities caps = active == null ? null
                    : manager.getNetworkCapabilities(active);
            return caps != null && caps.hasCapability(
                    NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && !settings.blocks(caps);
        } catch (RuntimeException e) {
            Quiet.note(e);
            return true;
        }
    }

    /** Wi-Fi ligado a um router sem Internet, ou pacote de dados
     *  esgotado, contam como sem ligacao: so uma resposta por
     *  HTTPS prova que ha Internet. */
    private boolean online() {
        if (!hasNetwork()) return false;
        long asked = System.currentTimeMillis();
        synchronized (probeLock) {
            // Varias ligacoes do mesmo download falham juntas: uma
            // pergunta chega para todas.
            if (probedAt >= asked) return probeResult;
            boolean answered = false;
            for (String url : PROBES) {
                if (answers(url)) {
                    answered = true;
                    break;
                }
            }
            probeResult = answered;
            probedAt = System.currentTimeMillis();
            return answered;
        }
    }

    private static boolean answers(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(PROBE_TIMEOUT_MS);
            conn.setReadTimeout(PROBE_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            return conn.getResponseCode() == 204;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Uma tentativa falhou. True se foi por causa da rede: quem
     *  chama repete a mesma tentativa sobre os mesmos parciais
     *  (waitIfPaused espera pela ligacao) em vez de desistir ou
     *  de passar a outra via, que descarregava tudo de novo.
     *  before = changes() de antes da tentativa. */
    public boolean recover(DownloadJob job, Throwable error,
            int before) {
        if (YtDlpService.cancelledTokens.contains(job.token)) {
            return false;
        }
        if (job.paused) return true;
        if (!hasNetwork()) {
            hold(job);
            return true;
        }
        if (DownloadErrors.isServerReply(error)) return false;
        // Mudou de rede a meio: as ligacoes antigas morreram.
        if (changes.get() != before) return true;
        if (online()) return false;
        hold(job);
        return true;
    }

    /** Antes de comecar: sem rede, espera ja. */
    public void waitForNetwork(DownloadJob job)
            throws DownloadCancelledException {
        if (!hasNetwork()) hold(job);
        s.queue.waitIfPaused(job);
    }

    /** Metadados: um pendente espera calado, sem mudar de estado;
     *  um download em curso fica a aguardar a vista. */
    public void waitForMetadata(DownloadJob job)
            throws DownloadCancelledException {
        if (job.slotHeld) {
            s.queue.waitIfPaused(job);
            return;
        }
        long wait = FIRST_RETRY_MS;
        while (!job.slotHeld && !online()) {
            long until = System.currentTimeMillis() + wait;
            int before = changes.get();
            while (System.currentTimeMillis() < until
                    && changes.get() == before && !job.slotHeld) {
                if (YtDlpService.cancelledTokens.contains(job.token)) {
                    throw new DownloadCancelledException();
                }
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new DownloadCancelledException();
                }
            }
            wait = Math.min(MAX_RETRY_MS, wait * 2);
        }
    }

    /** True se a extraccao falhou por falta de rede. */
    public boolean metadataLost(DownloadJob job, Throwable error,
            int before) {
        if (job.slotHeld) return recover(job, error, before);
        if (YtDlpService.cancelledTokens.contains(job.token)) {
            return false;
        }
        if (!hasNetwork()) return true;
        if (DownloadErrors.isServerReply(error)) return false;
        return changes.get() != before || !online();
    }

    private void holdRunning() {
        if (hasNetwork()) return;
        for (DownloadJob job : YtDlpService.jobsById.values()) {
            // Sem lugar = ja a converter/guardar (nao precisa de
            // rede) ou ainda pendente.
            if (job.slotHeld) hold(job);
        }
    }

    private void hold(DownloadJob job) {
        synchronized (this) {
            if (job.paused || job.notificationTerminal
                    || YtDlpService.cancelledTokens.contains(job.token)
                    || YtDlpService.jobsById.get(job.downloadId) != job) {
                return;
            }
            job.waitingNetwork = true;
            job.waitingWifi = AppSettings.isBlockedNow(s);
            job.paused = true;
        }
        ProgressUtils.resetSpeed(job);
        killProcess(job);
        s.pausedJobs.persistPaused(job);
        show(job);
        s.notifications.refreshSummaryNotification();
        // Pode ter voltado enquanto se pausava.
        scheduleCheck(FIRST_RETRY_MS);
    }

    /** O yt-dlp suspenso acordava com as ligacoes mortas: acaba e
     *  volta a arrancar com --continue sobre os mesmos parciais
     *  (YtDlpExecutor.execute). */
    private void killProcess(DownloadJob job) {
        String pid = job.executePid;
        if (pid == null) return;
        job.pauseKilled = true;
        java.util.List<Integer> pids = s.queue.stopProcessTree(pid);
        try {
            YoutubeDL.getInstance().destroyProcessById(pid);
        } catch (Exception e) {
            Quiet.note(e);
        }
        if (pids == null) return;
        for (int p : pids) {
            android.os.Process.sendSignal(p, 9); // SIGKILL
        }
    }

    private void show(DownloadJob job) {
        String text = ProgressUtils.pausedText(job);
        DownloadStore.update(s, job.downloadId, text,
                job.lastPercent, null, null);
        s.notifications.notifyPaused(job, text);
    }

    /** Fim da espera deste download. False se ja nao esperava. */
    public boolean claim(DownloadJob job) {
        synchronized (this) {
            if (!job.waitingNetwork) return false;
            job.waitingNetwork = false;
            return true;
        }
    }

    private static boolean anyWaiting() {
        for (DownloadJob job : YtDlpService.jobsById.values()) {
            if (job.waitingNetwork) return true;
        }
        return false;
    }

    public void checkNow() {
        retryMs = FIRST_RETRY_MS;
        scheduleCheck(0);
    }

    private void scheduleCheck(long delayMs) {
        if (handler == null) return;
        handler.removeCallbacks(check);
        handler.postDelayed(check, delayMs);
    }

    private void resumeIfOnline() {
        if (!anyWaiting()) return;
        if (!online()) {
            scheduleCheck(retryMs);
            retryMs = Math.min(MAX_RETRY_MS, retryMs * 2);
            return;
        }
        retryMs = FIRST_RETRY_MS;
        java.util.List<DownloadJob> waiting =
                new java.util.ArrayList<>(YtDlpService.jobsById.values());
        waiting.sort(java.util.Comparator.comparingLong(j -> j.seq));
        for (DownloadJob job : waiting) {
            if (!claim(job)) continue;
            if (YtDlpService.cancelledTokens.contains(job.token)) {
                continue;
            }
            if (job.dormantPaused) {
                // Se nao houver lugar, fica «Pausado» na fila.
                show(job);
                s.queue.resumeJob(job);
            } else {
                s.queue.doResume(job);
            }
        }
    }
}
