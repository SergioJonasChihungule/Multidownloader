package com.sergio.multidownload.ui.music;

import com.sergio.multidownload.download.engine.DownloadStarter;

import com.sergio.multidownload.utils.FormatUtils;

import android.app.Activity;
import android.os.Handler;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.download.engine.YtDlpService;
import com.sergio.multidownload.music.Track;
import com.sergio.multidownload.ui.CircularProgressView;
import com.sergio.multidownload.ui.ThumbLoader;

/** Cartao de um resultado de musica (capa, play/pause da
 *  linha, Baixar com progresso/cancelar). Extraido de
 *  MusicController sem mudar comportamento. */
public final class MusicRowBinder {

    public interface Host {
        void toggleMusic(Track track);
        boolean isCurrent(Track track);
        /** A tocar ou a preparar. */
        boolean isPlaying();
        boolean ensureStorageAccess(Runnable proceed);
        void toast(String text);
        Handler uiHandler();
        int skeletonInsertIndex();
        void showSkeleton(int count, boolean replace);
        boolean isLoading();
        boolean markSeen(String id);
    }

    private final Activity activity;
    private final Host host;
    private LinearLayout results;
    private final java.util.Map<Track, View> cards =
            new java.util.LinkedHashMap<>();

    public MusicRowBinder(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    public void bind(LinearLayout results) {
        this.results = results;
    }

    public void clearCards() { cards.clear(); }

    public boolean cardsEmpty() { return cards.isEmpty(); }

    /** Resultados pela ordem do ecra: a fila a tocar. */
    public java.util.List<Track> tracks() {
        return new java.util.ArrayList<>(cards.keySet());
    }

    public void refreshRows() {
        for (java.util.Map.Entry<Track, View> row : cards.entrySet()) {
            refreshRow(row.getKey(), row.getValue());
        }
    }

    // Destaque de quem esta a tocar: so no texto e no icone. O
    // fundo do cartao fica sempre bg_card.
    private void refreshRow(Track track, View card) {
        boolean current = host.isCurrent(track);
        ((TextView) card.findViewById(R.id.search_title)).setTextColor(
                activity.getColor(current ? R.color.music_playing
                        : R.color.text_primary));
        ((TextView) card.findViewById(R.id.search_detail)).setTextColor(
                activity.getColor(current ? R.color.music_playing
                        : R.color.text_secondary));
        boolean showPause = current && host.isPlaying();
        android.widget.ImageButton play =
                card.findViewById(R.id.search_play);
        play.setImageResource(showPause
                ? R.drawable.ic_pause : R.drawable.ic_play);
        play.setContentDescription(activity.getString(showPause
                ? R.string.menu_pause : R.string.menu_play));
    }

    // Acrescenta um resultado à lista assim que ele chega.
    public void append(org.json.JSONObject entry) {
        String id = entry.optString("id", "");
        String title = entry.optString("title", "");
        if (id.isEmpty() || title.isEmpty()) return;
        if (!host.markSeen(id)) return;
        View card = activity.getLayoutInflater()
                .inflate(R.layout.item_search, results, false);
        ((TextView) card.findViewById(R.id.search_title)).setText(title);
        String channel = entry.optString("channel",
                entry.optString("uploader", ""));
        long duration = entry.optLong("duration", 0);
        String detail = channel;
        if (duration > 0) {
            detail = (detail.isEmpty() ? "" : detail + " · ")
                    + FormatUtils.formatDuration(duration);
        }
        if (duration > 0) {
            // MP3 192 kbps (24 KB/s) + capa embutida/tag, como o
            // tamanho final calculado no servico (mp3FinalSize).
            detail += " \u00b7 " + FormatUtils.formatSize(
                    duration * 24000L + 124096L);
        }
        ((TextView) card.findViewById(R.id.search_detail)).setText(detail);
        android.widget.ImageView thumb =
                card.findViewById(R.id.search_thumb);
        thumb.setImageResource(android.R.drawable.ic_media_play);
        thumb.setClipToOutline(true);
        thumb.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(),
                        14 * activity.getResources().getDisplayMetrics().density);
            }
        });
        ThumbLoader.load(thumb, "https://i.ytimg.com/vi/" + id
                    + "/hqdefault.jpg");
        String url = "https://www.youtube.com/watch?v=" + id;
        Track track = Track.online(id, title,
                FormatUtils.cleanUploader(channel), duration);
        cards.put(track, card);
        // O item todo já não toca: só o botão play/pause da linha
        // de detalhes (canal · duração · tamanho).
        card.setOnClickListener(null);
        card.setClickable(false);
        card.findViewById(R.id.search_play)
                .setOnClickListener(v -> host.toggleMusic(track));
        View downloadButton = card.findViewById(R.id.search_download);
        downloadButton.setOnClickListener(v -> {
            if (!host.ensureStorageAccess(() -> { })) return;
            DownloadStarter.startKnownAudio(activity, url, title, duration,
                    "https://i.ytimg.com/vi/" + id
                            + "/maxresdefault.jpg");
            host.toast(activity.getString(
                    R.string.download_starting));
            CircularProgressView circle =
                    new CircularProgressView(activity);
            int sizePx = (int) (44 * activity.getResources()
                    .getDisplayMetrics().density);
            circle.setLayoutParams(new LinearLayout.LayoutParams(
                    sizePx, sizePx));
            android.view.ViewGroup parent =
                    (android.view.ViewGroup) downloadButton.getParent();
            int index = parent.indexOfChild(downloadButton);
            parent.removeView(downloadButton);
            parent.addView(circle, index);
            circle.setPercent(-1);
            // Tocar no circulo cancela o download deste item.
            circle.setClickable(true);
            circle.setContentDescription(activity.getString(
                    R.string.music_cancel_download));
            circle.setOnClickListener(cv -> {
                org.json.JSONArray list =
                        com.sergio.multidownload.data.DownloadStore
                                .read(activity);
                for (int i = 0; i < list.length(); i++) {
                    org.json.JSONObject item = list.optJSONObject(i);
                    if (item != null && url.equals(
                            item.optString("url"))) {
                        String status = item.optString("status", "");
                        if (status.startsWith("Guardado")
                                || status.startsWith("Falhou")
                                || status.startsWith("Cancelado")) {
                            continue;
                        }
                        android.content.Intent cancel =
                                new android.content.Intent(
                                        activity, YtDlpService.class);
                        cancel.setAction("cancel");
                        cancel.putExtra("cancel_id",
                                item.optLong("id"));
                        activity.startService(cancel);
                        break;
                    }
                }
            });
            host.uiHandler().post(new Runnable() {
                @Override
                public void run() {
                    org.json.JSONArray list =
                            com.sergio.multidownload.data.DownloadStore
                                    .read(activity);
                    for (int i = 0; i < list.length(); i++) {
                        org.json.JSONObject item = list.optJSONObject(i);
                        if (item != null && url.equals(
                                item.optString("url"))) {
                            String status = item.optString("status", "");
                            if (status.startsWith("Guardado")) {
                                circle.setVisibility(View.GONE);
                                return;
                            }
                            if (status.startsWith("Cancelado")
                                    || status.startsWith("Falhou")) {
                                // Volta o Baixar para poder repetir.
                                android.view.ViewGroup holder =
                                        (android.view.ViewGroup)
                                                circle.getParent();
                                if (holder != null) {
                                    int at = holder.indexOfChild(circle);
                                    holder.removeView(circle);
                                    holder.addView(downloadButton, at);
                                }
                                return;
                            }
                            int progress = item.optInt("progress", 0);
                            circle.setPercent(progress > 0
                                    ? progress : -1);
                            break;
                        }
                    }
                    host.uiHandler().postDelayed(this, 500);
                }
            });
        });
        // Entra no lugar do primeiro placeholder que espera.
        int index = host.skeletonInsertIndex();
        if (index < results.getChildCount()) {
            results.removeViewAt(index);
        }
        results.addView(card, index);
        // Placeholder no fim enquanto continuam a chegar
        // resultados um a um.
        if (host.isLoading()
                && host.skeletonInsertIndex() == results.getChildCount()) {
            host.showSkeleton(1, false);
        }
        refreshRow(track, card);
    }
}
