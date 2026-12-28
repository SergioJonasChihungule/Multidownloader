package com.sergio.multidownload.ui.music;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.services.YtDlpRuntime;

import com.sergio.multidownload.utils.FormatUtils;

import android.app.Activity;
import android.os.Handler;
import android.view.View;
import android.widget.ImageButton;
import android.widget.SeekBar;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.services.StreamExtractor;

/** Reproducao em streaming da musica (MediaPlayer, barra do
 *  player, destaque da linha, cache/prefetch de streams).
 *  Extraido de MusicController sem mudar comportamento. */
public final class MusicPlayer {

    public interface Host {
        void toast(String text);
        Handler uiHandler();
        View card(String url);
    }

    private final Activity activity;
    private final Host host;
    private View bar;
    private TextView titleView;
    private TextView timeView;
    private ImageButton toggle;
    private SeekBar seek;
    private android.media.MediaPlayer player;
    private int playGen = 0;
    private String playingUrl = "";
    private boolean playerReady = false;
    // Linha atualmente destacada (para so redesenhar essa e a nova).
    private String highlightedUrl = "";
    // Prefetch escreve fora da thread principal e a reproducao le:
    // ConcurrentHashMap evita corrupcao/leitura rasgada.
    private final java.util.Map<String, String> streamCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String, Long> streamCacheAt =
            new java.util.concurrent.ConcurrentHashMap<>();

    final Runnable playerTicker = new Runnable() {
        @Override
        public void run() {
            if (player != null && playerReady) {
                try {
                    int pos = player.getCurrentPosition();
                    int dur = player.getDuration();
                    if (dur > 0) {
                        seek.setProgress(
                                (int) (pos * 1000L / dur));
                        timeView.setText(FormatUtils.formatDuration(pos / 1000)
                                + " / " + FormatUtils.formatDuration(dur / 1000));
                    }
                } catch (Exception ignored) {
                    Quiet.note(ignored);
                }
            }
            host.uiHandler().postDelayed(this, 500);
        }
    };

    public MusicPlayer(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    public void bind(View bar, TextView title, TextView time,
                     ImageButton toggle, SeekBar seek) {
        this.bar = bar;
        this.titleView = title;
        this.timeView = time;
        this.toggle = toggle;
        this.seek = seek;
        toggle.setOnClickListener(v -> {
            if (player == null || !playerReady) return;
            try {
                if (player.isPlaying()) {
                    player.pause();
                    toggle.setImageResource(R.drawable.ic_play);
                    toggle.setContentDescription(
                            activity.getString(R.string.menu_play));
                } else {
                    player.start();
                    toggle.setImageResource(R.drawable.ic_pause);
                    toggle.setContentDescription(
                            activity.getString(R.string.menu_pause));
                }
                // O botao play/pause da linha acompanha a barra.
                refreshMusicRows();
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
        });
        seek.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(
                            SeekBar seekBar, int progress,
                            boolean fromUser) {
                        if (fromUser && player != null && playerReady) {
                            try {
                                int dur = player.getDuration();
                                if (dur > 0) {
                                    player.seekTo((int) (progress
                                            * (long) dur / 1000));
                                }
                            } catch (Exception ignored) {
                                Quiet.note(ignored);
                            }
                        }
                    }

                    @Override
                    public void onStartTrackingTouch(
                            SeekBar seekBar) { }

                    @Override
                    public void onStopTrackingTouch(
                            SeekBar seekBar) { }
                });
        host.uiHandler().post(playerTicker);
    }

    public void hideBar() {
        if (bar != null) bar.setVisibility(View.GONE);
    }

    public void stopMusic() {
        playGen++;
        playerReady = false;
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
            player.release();
            player = null;
        }
        playingUrl = "";
        refreshMusicRows();
    }

    public void prefetchStreams(org.json.JSONArray entries) {
        // Dados moveis: sem prefetch (10 extraccoes); a musica
        // tocada extrai na hora, como antes do prefetch.
        if (YtDlpRuntime.isMetered(activity)) return;
        java.util.List<String> urls = new java.util.ArrayList<>();
        for (int i = 0; i < Math.min(entries.length(), 10); i++) {
            org.json.JSONObject entry = entries.optJSONObject(i);
            if (entry == null) continue;
            String id = entry.optString("id", "");
            if (id.isEmpty()) continue;
            String url = "https://www.youtube.com/watch?v=" + id;
            if (!streamCache.containsKey(url)) urls.add(url);
        }
        if (urls.isEmpty()) return;
        new Thread(() -> {
            for (String url : urls) {
                try {
                    String stream = StreamExtractor.extractStream(activity, url,
                            "vd-prefetch", false);
                    if (stream.startsWith("http")) {
                        streamCache.put(url, stream);
                        // Sem timestamp, playMusic tratava o prefetch
                        // como expirado e extraia outra vez.
                        streamCacheAt.put(url,
                                System.currentTimeMillis());
                    }
                } catch (Exception ignored) {
                    Quiet.note(ignored);
                }
            }
        }).start();
    }

    // Teal escuro (azul meio verde), legível nos dois temas:
    // #00695C sobre branco (6,6:1) e #4DB6AC sobre a superfície
    // escura (6,8:1). Sem cor nova em colors.xml: calculado aqui
    // pelo modo noturno, como o resto das cores dinâmicas.
    public int playingTextColor() {
        int night = activity.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return night == android.content.res.Configuration.UI_MODE_NIGHT_YES
                ? 0xFF4DB6AC : 0xFF00695C;
    }

    public boolean musicIsPlaying() {
        if (player == null || !playerReady) return false;
        try {
            return player.isPlaying();
        } catch (Exception ignored) {
            return false;
        }
    }

    // Destaque de quem está a tocar: filtro teal só no texto
    // (título + detalhes) e no ícone play/pause. O fundo do cartão
    // fica sempre bg_card, sem fundo azul.
    public void refreshMusicRow(String url, View card) {
        if (card == null) return;
        boolean current = url.equals(playingUrl);
        int teal = playingTextColor();
        ((TextView) card.findViewById(R.id.search_title)).setTextColor(
                current ? teal
                        : activity.getColor(R.color.text_primary));
        ((TextView) card.findViewById(R.id.search_detail)).setTextColor(
                current ? teal
                        : activity.getColor(R.color.text_secondary));
        android.widget.ImageButton play =
                card.findViewById(R.id.search_play);
        // A preparar também mostra pause: tocar outra vez cancela.
        boolean showPause = current
                && (musicIsPlaying() || !playerReady);
        play.setImageResource(showPause
                ? R.drawable.ic_pause : R.drawable.ic_play);
        // Play/pause azul claro, nao vivo, nos dois estados.
        play.setImageTintList(android.content.res.ColorStateList.valueOf(
                0xFF8FB8D8));
        play.setContentDescription(activity.getString(showPause
                ? R.string.menu_pause : R.string.menu_play));
    }

    public void refreshMusicRows() {
        if (!highlightedUrl.equals(playingUrl)) {
            refreshMusicRow(highlightedUrl,
                    host.card(highlightedUrl));
        }
        refreshMusicRow(playingUrl, host.card(playingUrl));
        highlightedUrl = playingUrl;
    }

    // Botão play/pause da linha de detalhes.
    public void toggleMusic(String url, String title) {
        if (!url.equals(playingUrl)) {
            playMusic(url, title);
            return;
        }
        if (player != null && playerReady) {
            try {
                if (player.isPlaying()) {
                    player.pause();
                    toggle.setImageResource(R.drawable.ic_play);
                    toggle.setContentDescription(
                            activity.getString(R.string.menu_play));
                } else {
                    player.start();
                    toggle.setImageResource(R.drawable.ic_pause);
                    toggle.setContentDescription(
                            activity.getString(R.string.menu_pause));
                }
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
            refreshMusicRows();
        } else {
            // Ainda a preparar: tocar outra vez cancela.
            stopMusic();
            bar.setVisibility(View.GONE);
        }
    }

    public void playMusic(String url, String title) {
        stopMusic();
        playingUrl = url;
        final int gen = playGen;
        bar.setVisibility(View.VISIBLE);
        titleView.setText(title);
        timeView.setText("A preparar...");
        toggle.setImageResource(R.drawable.ic_pause);
        toggle.setContentDescription(
                activity.getString(R.string.menu_pause));
        seek.setProgress(0);
        refreshMusicRows();
        String cached = streamCache.get(url);
        Long cachedAt = streamCacheAt.get(url);
        // URLs de stream expiram; só reutilizar cache recente.
        if (cached != null && cachedAt != null
                && System.currentTimeMillis() - cachedAt < 2 * 60 * 60 * 1000L) {
            startStream(cached, url, title, gen, true);
            return;
        }
        extractAndPlay(url, title, gen);
    }

    public void extractAndPlay(String url, String title, int gen) {
        new Thread(() -> {
            try {
                // Nao verificar formatos: acelera o arranque.
                String stream = StreamExtractor.extractStream(activity, url, "vd-play", true);
                host.uiHandler().post(() -> {
                    if (gen != playGen) return;
                    // Guardar mesmo na cache (antes nunca era
                    // preenchida, por isso tocar outra vez na mesma
                    // música repetia toda a extração).
                    streamCache.put(url, stream);
                    streamCacheAt.put(url, System.currentTimeMillis());
                    startStream(stream, url, title, gen, false);
                });
            } catch (Exception e) {
                host.uiHandler().post(() -> {
                    if (gen != playGen) return;
                    stopMusic();
                    bar.setVisibility(View.GONE);
                    host.toast("Não consegui reproduzir.");
                });
            }
        }).start();
    }

    public void startStream(String stream, String url, String title,
                             int gen, boolean fromCache) {
        try {
            if (player != null) player.release();
            playerReady = false;
            player = new android.media.MediaPlayer();
            player.setAudioAttributes(
                    new android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                            .setContentType(android.media.AudioAttributes
                                    .CONTENT_TYPE_MUSIC)
                            .build());
            player.setDataSource(stream);
            player.setOnPreparedListener(mp -> {
                if (gen != playGen) return;
                playerReady = true;
                mp.start();
                titleView.setText(title);
                toggle.setImageResource(R.drawable.ic_pause);
                toggle.setContentDescription(
                        activity.getString(R.string.menu_pause));
                refreshMusicRows();
            });
            player.setOnCompletionListener(mp -> {
                if (gen != playGen) return;
                stopMusic();
                bar.setVisibility(View.GONE);
            });
            player.setOnErrorListener((mp, what, extra) -> {
                if (gen != playGen) return true;
                streamCache.remove(url);
                streamCacheAt.remove(url);
                if (fromCache) {
                    // URL da cache expirado/recusado: extrair de
                    // novo uma vez em vez de falhar logo.
                    try {
                        mp.release();
                    } catch (Exception ignored) {
                        Quiet.note(ignored);
                    }
                    if (player == mp) player = null;
                    playerReady = false;
                    timeView.setText("A preparar...");
                    extractAndPlay(url, title, gen);
                } else {
                    stopMusic();
                    bar.setVisibility(View.GONE);
                    host.toast("Não consegui reproduzir.");
                }
                return true;
            });
            player.prepareAsync();
        } catch (Exception e) {
            if (gen != playGen) return;
            streamCache.remove(url);
            streamCacheAt.remove(url);
            if (fromCache) {
                timeView.setText("A preparar...");
                extractAndPlay(url, title, gen);
            } else {
                stopMusic();
                bar.setVisibility(View.GONE);
                host.toast("Não consegui reproduzir.");
            }
        }
    }
}
