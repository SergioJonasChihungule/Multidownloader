package com.sergio.multidownload.ui.home;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.provider.MediaStore;
import android.view.View;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.sergio.multidownload.data.AppSettings;
import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.Lang;
import com.sergio.multidownload.data.DownloadHistory;
import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.download.fetch.LinkResolver;
import com.sergio.multidownload.download.fetch.VideoLinks;
import com.sergio.multidownload.ui.download.NotVideoDialog;

import java.util.List;
import java.util.concurrent.ExecutorService;

/** Ecra Inicio: link colado/partilhado, download direto,
 *  progresso e historico. Extraido de MainActivity sem
 *  mudar comportamento. */
public final class HomeController {

    public interface Host {
        boolean ensureStorageAccess(Runnable proceed);
        void showDownloadOptions(String url, String cookies,
                                 Runnable afterStart);
        void showPlaylist(String url);
        void openBrowser(String url);
        void toast(String text);
        void onOpenRecents();
        /** O link recebido tem de ficar a vista. */
        void onLinkReceived();
    }

    private final Activity activity;
    private final Handler handler;
    private final ExecutorService executor;
    private final Host host;
    private final DownloadHistory history = new DownloadHistory();
    private EditText linkInput;
    private View downloadButton;
    private ProgressBar progressBar;
    private TextView statusText;
    private TextView historyText;
    private volatile boolean busy;
    private boolean homeShowingProgress;

    public HomeController(Activity activity, Handler handler,
                          ExecutorService executor, Host host) {
        this.activity = activity;
        this.handler = handler;
        this.executor = executor;
        this.host = host;
    }

    public void bind(EditText linkInput, View downloadButton,
                     ProgressBar progressBar, TextView statusText,
                     TextView historyText,
                     SharedPreferences preferences) {
        this.linkInput = linkInput;
        this.downloadButton = downloadButton;
        this.progressBar = progressBar;
        this.statusText = statusText;
        this.historyText = historyText;
        history.bind(preferences);
    }

    public boolean isBusy() { return busy; }

    public String linkText() {
        return linkInput.getText().toString();
    }

    public void onProgress(int percent) {
        if (progressBar != null) progressBar.setProgress(percent);
    }

    public void startProgressLoop() {
        handler.post(homeProgress);
    }

    private final Runnable homeProgress = new Runnable() {
        @Override
        public void run() {
            updateHomeProgress();
            handler.postDelayed(this, 500);
        }
    };

    private void updateHomeProgress() {
        if (progressBar == null || statusText == null) return;
        org.json.JSONArray list = DownloadStore.read(activity);
        // A lista vem do mais recente para o mais antigo e a fila é
        // FIFO: o que está mesmo a descarregar é o ativo mais antigo
        // (ou o que já tem progresso), não o último a entrar na fila.
        org.json.JSONObject active = null;
        org.json.JSONObject oldestActive = null;
        for (int i = 0; i < list.length(); i++) {
            org.json.JSONObject item = list.optJSONObject(i);
            if (item == null) continue;
            String status = item.optString("status", "");
            if (!status.startsWith("Guardado") && !status.startsWith("Falhou")
                    && !status.startsWith("Cancelado")) {
                oldestActive = item;
                // Sem prioridade entre «A guardar» e «A descarregar»
                // (nem «A converter»): sao o mesmo grupo e manda so
                // a sequencia — o mais antigo do grupo e o mostrado.
                if (status.startsWith("A descarregar")
                        || status.startsWith("Pausado")
                        || status.startsWith("A guardar")
                        || status.startsWith("A converter")
                        || status.startsWith("A tentar")) {
                    active = item;
                }
            }
        }
        if (active == null) active = oldestActive;
        if (active == null) {
            if (progressBar.getVisibility() == View.VISIBLE && !busy) {
                progressBar.setVisibility(View.GONE);
            }
            if (homeShowingProgress && !busy) {
                homeShowingProgress = false;
                // O ultimo a TERMINAR manda no rotulo: cancelar
                // dizia Guardado e um Falhou antigo escondia os
                // Guardado seguintes.
                org.json.JSONObject last = null;
                long lastAt = -1;
                for (int i = 0; i < list.length(); i++) {
                    org.json.JSONObject it = list.optJSONObject(i);
                    if (it == null) continue;
                    String st = it.optString("status", "");
                    if (!st.startsWith("Guardado")
                            && !st.startsWith("Falhou")
                            && !st.startsWith("Cancelado")) continue;
                    long at = it.optLong("finished_at",
                            it.optLong("time", 0));
                    if (at >= lastAt) { lastAt = at; last = it; }
                }
                String s = last == null ? "" : last.optString("status", "");
                setStatus(Lang.show(s.startsWith("Falhou") ? "Falhou."
                        : s.startsWith("Cancelado") ? "Cancelado."
                        : "Guardado"));
            }
            return;
        }
        homeShowingProgress = true;
        int progress = active.optInt("progress", -1);
        String status = active.optString("status", "");
        boolean preparing = status.startsWith("A preparar")
                || status.startsWith("A guardar")
                || status.startsWith("A tentar");
        progressBar.setVisibility(View.VISIBLE);
        progressBar.setIndeterminate(preparing || progress < 0);
        if (!preparing && progress >= 0) progressBar.setProgress(progress);
        setStatus(Lang.show(!preparing && progress >= 0
                && !status.contains("%")
                ? status + " " + progress + "%" : status));
    }

    public void handleIntent(Intent intent) {
        if (intent == null) return;
        if (intent.getBooleanExtra("open_recents", false)) {
            host.onOpenRecents();
            return;
        }
        String shared = null;
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            shared = intent.getStringExtra(Intent.EXTRA_TEXT);
        } else if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            shared = intent.getDataString();
        }
        String url = LinkResolver.extractUrl(shared);
        if (url != null) {
            host.onLinkReceived();
            linkInput.setText(url);
            setStatus(activity.getString(R.string.home_link_received));
        }
    }

    /** Link sugerido da area de transferencia e aceite. */
    public void pasteLink(String url) {
        host.onLinkReceived();
        linkInput.setText(url);
        linkInput.setSelection(linkInput.length());
        setStatus(activity.getString(R.string.home_link_pasted,
                LinkResolver.platformName(url)));
    }

    private void openVideos() {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "video/*");
            activity.startActivity(intent);
        } catch (Exception e) {
            host.toast(activity.getString(R.string.home_open_gallery));
        }
    }

    public void startDownload() {
        if (busy) return;
        String url = LinkResolver.extractUrl(linkInput.getText().toString());
        if (url == null) {
            setStatus(activity.getString(R.string.home_paste_first));
            return;
        }
        if (VideoLinks.check(url) == VideoLinks.Kind.NOT_VIDEO) {
            setStatus("");
            NotVideoDialog.show(activity, url, () -> { });
            return;
        }
        if (!host.ensureStorageAccess(() -> { })) return;
        if (VideoLinks.check(url) == VideoLinks.Kind.PLAYLIST) {
            setStatus("");
            host.showPlaylist(url);
            return;
        }
        busy = true;
        downloadButton.setEnabled(false);
        progressBar.setVisibility(View.VISIBLE);
        progressBar.setIndeterminate(true);
        setStatus(activity.getString(R.string.home_checking,
                LinkResolver.platformName(url)));

        if (LinkResolver.isDirectMedia(url)
                && AppSettings.isBlockedNow(activity)) {
            // Estes descarregam-se logo aqui, fora da fila.
            busy = false;
            downloadButton.setEnabled(true);
            progressBar.setVisibility(View.GONE);
            setStatus(activity.getString(R.string.home_wifi_only));
            return;
        }
        if (!LinkResolver.isDirectMedia(url)) {
            // Páginas (YouTube, Facebook, Instagram, TikTok...): o yt-dlp
            // embutido resolve e descarrega em segundo plano.
            if (Build.VERSION.SDK_INT >= 33) {
                activity.requestPermissions(new String[]{
                        "android.permission.POST_NOTIFICATIONS"}, 7);
            }
            String cookies = android.webkit.CookieManager
                    .getInstance().getCookie(url);
            // So «A descarregar» depois de confirmar no dialogo.
            host.showDownloadOptions(url, cookies,
                    () -> setStatus(Lang.show("A descarregar...")));
            busy = false;
            downloadButton.setEnabled(true);
            progressBar.setVisibility(View.GONE);
            setStatus("");
            return;
        }
        executor.execute(() -> {
            try {
                LinkResolver resolver = new LinkResolver(activity, new LinkResolver.StatusListener() {
                    @Override
                    public void onStatus(String text) {
                        activity.runOnUiThread(() -> setStatus(text));
                    }

                    @Override
                    public void onProgress(int percent) {
                        activity.runOnUiThread(() -> progressBar.setProgress(percent));
                    }
                });
                LinkResolver.ResolvedVideo video = resolver.resolve(url);
                activity.runOnUiThread(() -> {
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress(0);
                    setStatus(activity.getString(
                            R.string.home_downloading, video.title));
                });
                String savedName = resolver.downloadToGallery(video);
                history.add(savedName);
                activity.runOnUiThread(() -> {
                    setStatus(activity.getString(
                            R.string.home_saved_in, savedName));
                    host.toast(activity.getString(
                            R.string.home_saved));
                    refreshHistory();
                });
            } catch (Exception e) {
                activity.runOnUiThread(() -> {
                    setStatus(activity.getString(
                            R.string.home_direct_failed));
                    host.openBrowser(url);
                });
            } finally {
                activity.runOnUiThread(() -> {
                    busy = false;
                    downloadButton.setEnabled(true);
                    progressBar.setVisibility(View.GONE);
                });
            }
        });
    }

    public void refreshHistory() {
        List<String> history = this.history.list();
        if (history.isEmpty()) {
            historyText.setText(activity.getString(R.string.home_no_downloads));
            return;
        }
        StringBuilder builder = new StringBuilder();
        for (String item : history) builder.append("• ").append(item).append('\n');
        historyText.setText(builder.toString().trim());
    }

    public void setStatus(String text) {
        // status_text nasce gone no layout: sem isto, o estado do
        // download/mensagens nunca aparecia no Inicio.
        statusText.setText(text);
        statusText.setVisibility(text == null || text.isEmpty()
                ? View.GONE : View.VISIBLE);
    }
}
