package com.sergio.multidownload.ui.clip;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.utils.UrlUtils;

import com.sergio.multidownload.download.fetch.ClipPreviewFetcher;
import com.sergio.multidownload.download.fetch.PreviewPair;

import com.sergio.multidownload.download.fetch.SizeFetcher;

import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.StorageSpace;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ArrayAdapter;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;

import com.sergio.multidownload.R;


/**
 * Diálogo «Baixar só um trecho»: leitor de pré-visualização com
 * linha do tempo e dois marcadores arrastáveis (início/fim),
 * pré-visualizar o trecho e confirmar em vídeo ou áudio MP3.
 * O download em si vai para a fila normal do YtDlpService.
 */
public final class ClipController {

    /** Confirmação do trecho escolhido. */
    public interface Confirm {
        void onConfirm(boolean audioMp3, int quality,
                       long startMs, long endMs,
                       boolean live, long durationMs);
    }

    private final Activity activity;
    private final String url;
    private final String cookies;
    private final int maxQuality;
    // Parametros lembrados (Repetir): inicio/fim, qualidade
    // e formato pre-preenchidos; null = trecho novo (1:30).
    private final ClipParams initial;
    private final Confirm confirm;
    private final Runnable onCancel;
    private boolean confirmed;
    // Live a decorrer: a linha do tempo e o tempo decorrido
    // (cresce com o dialogo aberto) e o trecho padrao sao os
    // ultimos 1:30 antes da borda do direto.
    private boolean live;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private AlertDialog dialog;
    private ClipTimelineView timeline;
    private TextView titleView;
    private TextView statusView;
    private TextView startLabel;
    private TextView endLabel;
    private TextView lengthLabel;
    private TextView sizeLabel;
    private TextView storageLabel;
    // Tamanhos reais do inteiro (dialogo de opcoes), para o
    // tamanho esperado do trecho conforme inicio/fim,
    // qualidade e formato. 0 = ainda nao descoberto.
    private int[] sizeQualities = new int[0];
    private long[] sizeVideoBytes = new long[0];
    // Qualidades do spinner: todas as possiveis ate 1080p,
    // mal os formatos chegam; antes, provisoria da maxima/
    // lembrada.
    private final java.util.List<Integer> qualityOptions =
            new java.util.ArrayList<>();
    private ArrayAdapter<String> qualityAdapter;
    private boolean userPickedQuality;
    private long sizeMp3Bytes;
    private boolean sizesComplete;
    private TextView typeVideo;
    private TextView typeMp3;
    // Controlos compactos do prototipo TrechoLive: passo
    // (5 s/1 min/10 min) + Inicio/Fim -/+ e Ver inicio/fim,
    // nos fundos/cores que ja existem -- tema intacto.
    private long nudgeStepMs = 5000;
    private TextView step5;
    private TextView step60;
    private TextView step600;
    private Spinner qualitySpinner;
    private int selectedQuality;
    private ProgressBar loading;
    private ImageButton playButton;
    private SurfaceView surfaceView;

    // Leitor de pre-visualizacao activo: ExoPlayer/Media3
    // (primario, quando o stream chega), pagina movel/
    // incorporado do YouTube (reserva) -- mesma superficie.
    private ClipPreviewPlayer webPreview;
    private boolean previewIsExo;
    private String exoStreamUrl;
    private boolean webPreviewIsWatch;
    private boolean triedEmbed;
    private boolean previewReadyOnce;
    private FrameLayout playerFrame;
    private MediaPlayer player;
    private boolean playerReady;
    private boolean surfaceReady;
    private String streamUrl;
    private String fallbackUrl;
    // Fonte fixa de live (playlist/MPD com todo o historico
    // disponivel): desvio da origem face a linha do tempo.
    // So vale para esse stream; a reserva dinamica mapeia
    // a janela como antes.
    private String staticPreviewUrl;
    private long staticPreviewOffsetMs = Long.MIN_VALUE;
    private java.util.Map<String, String> streamHeaders;
    private boolean triedFallback;
    private boolean triedFresh;
    private boolean previewFailed;
    private boolean previewingClip;
    private boolean audioMp3;
    private boolean closed;
    private long seekWhenReadyMs = -1;
    private boolean playWhenReady;
    // Audio focus do dialogo (ClipAudioFocus): pedido ao
    // abrir, cede nas chamadas. previewWantedPlaying e a
    // intencao do utilizador, separada de estar a tocar
    // agora: chamada pausa sem a apagar e o ganho retoma.
    private ClipAudioFocus audioFocus;
    private boolean previewWantedPlaying;

    private final Runnable positionTick = new Runnable() {
        @Override
        public void run() {
            if (closed) return;
            if (live) {
                // A live continua: a linha do tempo cresce
                // com o decorrido, sem mexer no trecho
                // escolhido.
                long elapsedMs = com.sergio.multidownload.utils
                        .LiveInfo.elapsedSecondsFor(url) * 1000;
                if (elapsedMs > timeline.getDurationMs()) {
                    timeline.setDuration(elapsedMs);
                }
            }
            if (webPreview != null && webPreview.isReady()) {
                long pos = webPreview.positionMs();
                timeline.setPosition(pos);
                if (previewingClip && webPreview.isPlaying()
                        && pos >= timeline.getEndMs()) {
                    // Loop da seleccao, como no prototipo:
                    // volta ao inicio e continua ate pausar.
                    webPreview.seek(timeline.getStartMs());
                }
            } else if (player != null && playerReady) {
                try {
                    long pos = player.getCurrentPosition();
                    timeline.setPosition(pos);
                    if (previewingClip && player.isPlaying()
                            && pos >= timeline.getEndMs()) {
                        player.seekTo(
                                (int) timeline.getStartMs());
                    }
                } catch (Exception ignored) {
                }
            }
            handler.postDelayed(this, 200);
        }
    };

    private ClipController(Activity activity, String url, String cookies,
                           int maxQuality, ClipParams initial,
                           Confirm confirm, Runnable onCancel) {
        this.activity = activity;
        this.url = url;
        this.cookies = cookies;
        this.maxQuality = maxQuality;
        this.initial = initial;
        this.confirm = confirm;
        this.onCancel = onCancel;
    }

    public static void show(Activity activity, String url, String cookies,
                            int maxQuality, Confirm confirm) {
        show(activity, url, cookies, maxQuality, null, confirm, null);
    }

    public static void show(Activity activity, String url, String cookies,
                            int maxQuality, Confirm confirm,
                            Runnable onCancel) {
        show(activity, url, cookies, maxQuality, null, confirm,
                onCancel);
    }

    public static void show(Activity activity, String url, String cookies,
                            int maxQuality, ClipParams initial,
                            Confirm confirm, Runnable onCancel) {
        new ClipController(activity, url, cookies, maxQuality, initial,
                confirm, onCancel).open();
    }

    private void open() {
        View view = activity.getLayoutInflater()
                .inflate(R.layout.dialog_clip, null);
        dialog = new AlertDialog.Builder(activity)
                .setView(view)
                .setOnDismissListener(d -> {
                    close();
                    if (!confirmed && onCancel != null) onCancel.run();
                })
                .create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    new ColorDrawable(Color.TRANSPARENT));
        }
        titleView = view.findViewById(R.id.clip_title);
        statusView = view.findViewById(R.id.clip_status);
        timeline = view.findViewById(R.id.clip_timeline);
        startLabel = view.findViewById(R.id.clip_start_label);
        endLabel = view.findViewById(R.id.clip_end_label);
        lengthLabel = view.findViewById(R.id.clip_length_label);
        sizeLabel = view.findViewById(R.id.clip_size_label);
        storageLabel = view.findViewById(R.id.clip_storage);
        typeVideo = view.findViewById(R.id.clip_type_video);
        typeMp3 = view.findViewById(R.id.clip_type_mp3);
        loading = view.findViewById(R.id.clip_loading);
        playButton = view.findViewById(R.id.clip_play);
        surfaceView = view.findViewById(R.id.clip_surface);
        playerFrame = view.findViewById(R.id.clip_player_frame);
        audioMp3 = initial != null && initial.audioMp3;
        // Qualidade lembrada manda sobre a maxima: repetir um
        // trecho a 360p nao volta a abrir a 1080p. Spinner com
        // todas as qualidades possiveis ate 1080p, mal os
        // formatos chegam (applySizes); antes so a provisoria.
        selectedQuality = initial != null && initial.quality > 0
                ? Math.min(initial.quality, 1080)
                : maxQuality > 0 ? Math.min(maxQuality, 1080)
                : 1080;
        qualityOptions.add(selectedQuality);
        qualitySpinner = view.findViewById(
                R.id.clip_quality_spinner);
        qualityAdapter = new ArrayAdapter<>(activity,
                R.layout.spinner_item,
                new java.util.ArrayList<>());
        qualityAdapter.setDropDownViewResource(
                R.layout.spinner_dropdown_item);
        qualitySpinner.setAdapter(qualityAdapter);
        refreshQualitySpinner();
        qualitySpinner.setOnItemSelectedListener(
                new android.widget.AdapterView
                        .OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(
                            android.widget.AdapterView<?> parent,
                            View item, int position, long id) {
                        if (position < 0
                                || position >= qualityOptions.size()) {
                            return;
                        }
                        int picked = qualityOptions.get(position);
                        if (picked != selectedQuality) {
                            userPickedQuality = true;
                        }
                        selectedQuality = picked;
                        typeVideo.setText(activity.getString(
                                R.string.clip_type_video_quality,
                                selectedQuality));
                        updateSizeLabel();
                    }

                    @Override
                    public void onNothingSelected(
                            android.widget.AdapterView<?> parent) {
                    }
                });
        typeVideo.setText(activity.getString(
                R.string.clip_type_video_quality, selectedQuality));
        // Duracao ja conhecida do dialogo de opcoes (a opcao
        // trecho so aparece com >4 min): timeline utilizavel
        // ja, mesmo se a pre-visualizacao falhar/demorar.
        live = com.sergio.multidownload.utils.LiveInfo
                .isLive(url);
        long knownSec = SizeFetcher.durationSecondsFor(url);
        if (knownSec > 0) {
            timeline.setDuration(knownSec * 1000);
            applyInitialClip(knownSec * 1000);
        } else if (initial != null) {
            // Tempos lembrados ja nos rotulos, mesmo antes de
            // a duracao/pre-visualizacao chegarem.
            timeline.setClip(initial.startMs, initial.endMs);
        }
        updateTypeSelection();
        updateLabels();
        timeline.setListener((startMs, endMs, dragging) -> {
            updateLabels();
            if (!dragging) {
                // Fim do arrasto: mostrar o fotograma do início.
                seekPreview(startMs, false);
            }
        });
        typeVideo.setOnClickListener(v -> {
            audioMp3 = false;
            updateTypeSelection();
        });
        typeMp3.setOnClickListener(v -> {
            audioMp3 = true;
            updateTypeSelection();
        });
        playButton.setOnClickListener(v -> togglePlay());
        view.findViewById(R.id.clip_player_frame)
                .setOnClickListener(v -> togglePlay());
        view.findViewById(R.id.clip_preview).setOnClickListener(v -> {
            previewingClip = true;
            seekPreview(timeline.getStartMs(), true);
        });
        step5 = view.findViewById(R.id.clip_step_5);
        step60 = view.findViewById(R.id.clip_step_60);
        step600 = view.findViewById(R.id.clip_step_600);
        step5.setOnClickListener(v -> setNudgeStep(5000));
        step60.setOnClickListener(v -> setNudgeStep(60000));
        step600.setOnClickListener(v -> setNudgeStep(600000));
        updateStepSelection();
        view.findViewById(R.id.clip_start_minus)
                .setOnClickListener(v -> nudge(0, -1));
        view.findViewById(R.id.clip_start_plus)
                .setOnClickListener(v -> nudge(0, 1));
        view.findViewById(R.id.clip_end_minus)
                .setOnClickListener(v -> nudge(1, -1));
        view.findViewById(R.id.clip_end_plus)
                .setOnClickListener(v -> nudge(1, 1));
        view.findViewById(R.id.clip_see_start)
                .setOnClickListener(v -> {
                    previewingClip = true;
                    seekPreview(timeline.getStartMs(), true);
                });
        view.findViewById(R.id.clip_see_end)
                .setOnClickListener(v -> {
                    previewingClip = true;
                    // Ultimos 5 s da seleccao, como o
                    // preview(1, -5) do prototipo; o loop
                    // volta ao inicio no fim.
                    seekPreview(Math.max(timeline.getStartMs(),
                            timeline.getEndMs() - 5000), true);
                });
        view.findViewById(R.id.clip_cancel)
                .setOnClickListener(v -> dialog.dismiss());
        view.findViewById(R.id.clip_download).setOnClickListener(v -> {
            long startMs = timeline.getStartMs();
            long endMs = timeline.getEndMs();
            if (live) {
                // Fim colado a borda do direto: os ultimos
                // segmentos ainda nao estao na playlist.
                long capMs = com.sergio.multidownload.utils
                        .LiveInfo.elapsedSecondsFor(url) * 1000
                        - 15000;
                if (capMs > 0 && endMs > capMs) {
                    endMs = capMs;
                    if (startMs >= endMs) {
                        startMs = Math.max(0, endMs - 90000);
                    }
                }
            }
            if (timeline.getDurationMs() <= 0 || endMs <= startMs) {
                // Sem duracao conhecida nao ha trecho para
                // confirmar (0-0 descarregava o video inteiro).
                statusView.setText(R.string.clip_no_preview);
                return;
            }
            confirmed = true;
            dialog.dismiss();
            confirm.onConfirm(audioMp3, selectedQuality,
                    startMs, endMs, live,
                    timeline.getDurationMs());
        });
        surfaceView.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {
                surfaceReady = true;
                if (player != null) {
                    // Surface recriada (resize/rotacao): religar,
                    // senao o leitor fica preto para sempre.
                    try {
                        player.setSurface(holder.getSurface());
                    } catch (Exception ignored) {
                        Quiet.note(ignored);
                    }
                }
                preparePlayerIfPossible();
            }

            @Override
            public void surfaceChanged(SurfaceHolder holder, int format,
                                       int width, int height) {
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {
                surfaceReady = false;
                if (player != null) {
                    try {
                        player.setSurface(null);
                    } catch (Exception ignored) {
                        Quiet.note(ignored);
                    }
                }
            }
        });
        dialog.show();
        // Foco de audio mal o dialogo com pre-visualizacao
        // abre (pedido dele): outra app pausa e retoma ao
        // fechar; chamada cede e retoma no fim. Antes
        // nenhum leitor da pre-visualizacao pedia foco e
        // tocava por cima de tudo, chamadas incluidas.
        audioFocus = new ClipAudioFocus(activity,
                new ClipAudioFocus.Host() {
                    @Override
                    public boolean wantsPlayback() {
                        return previewWantedPlaying;
                    }

                    @Override
                    public void pauseForFocusLoss() {
                        pausePreviewForFocusLoss();
                    }

                    @Override
                    public void resumeAfterFocusGain() {
                        resumePreviewAfterFocusGain();
                    }

                    @Override
                    public void setVolume(float volume) {
                        applyPreviewVolume(volume);
                    }

                    @Override
                    public boolean isClosed() {
                        return closed;
                    }
                });
        audioFocus.request();
        if (dialog.getWindow() != null) {
            int width = (int) (activity.getResources()
                    .getDisplayMetrics().widthPixels * 0.94);
            dialog.getWindow().setLayout(width,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        handler.post(positionTick);
        // Tamanhos do inteiro (cache do dialogo de opcoes ou
        // obtencao em curso): o rotulo do trecho actualiza
        // conforme cada um e descoberto, sem nova extraccao
        // a competir quando ja estao em cache.
        SizeFetcher.fetchSizes(activity, url, cookies,
                this::applySizes);
        // ExoPlayer e o leitor primario: arranca mal o
        // stream (HLS/progressivo) chega do fetcher; a
        // pagina movel/incorporado ficam de reserva se o
        // stream nao vier ou o ExoPlayer falhar. Arrancar
        // a pagina web ja so gastava dados para a deitar
        // fora quando o stream chegasse.
        // Título/duração/stream: reutiliza a extração do diálogo
        // de opções quando ainda está fresca. No YouTube e nos
        // diretos pede-se sempre uma nova (URLs que dão 403 no
        // leitor, histórico que cresce); no resto, a segunda
        // extração seguida só atrasava e podia falhar.
        ClipPreviewFetcher.fetchClipPreview(activity, url, cookies,
                this::applyPreview, live
                        || com.sergio.multidownload.utils.UrlUtils
                                .isYouTubeUrl(url));
        statusView.setOnClickListener(v -> restartPreview());
        playerFrame.setOnClickListener(v -> restartPreview());
    }

    /** Trecho inicial na timeline: o lembrado no Repetir
     *  (limitado a duracao real), senao os primeiros 1:30.
     *  Numa live sao os ultimos 1:30, terminando 30 s antes
     *  da borda: os segmentos do instante actual ainda nao
     *  existem na playlist. */
    private void applyInitialClip(long durationMs) {
        if (initial != null && initial.endMs > initial.startMs) {
            long start = Math.min(initial.startMs,
                    Math.max(0, durationMs - 1000));
            long end = Math.min(Math.max(initial.endMs,
                    start + 1000), durationMs);
            timeline.setClip(start, end);
        } else if (live && durationMs > 120000) {
            long end = durationMs - 30000;
            timeline.setClip(Math.max(0, end - 90000), end);
        } else {
            timeline.setClip(0, Math.min(durationMs, 90000));
        }
    }

    private int hintRes() {
        return live ? R.string.clip_hint_live
                : R.string.clip_hint;
    }

    /** Estado do dialogo: com fonte fixa de live cujo
     *  historico comeca depois do inicio (DVR curto), diz
     *  desde quando esta disponivel, como o rotulo
     *  «Disponivel desde» do prototipo. */
    private void setHintStatus() {
        if (live && staticPreviewOffsetMs > 60000) {
            statusView.setText(activity.getString(
                    R.string.clip_available_from,
                    formatTime(staticPreviewOffsetMs)));
        } else {
            statusView.setText(hintRes());
        }
    }

    // Reservas web do YouTube: pagina movel (a que ja
    // reproduz no Mais, com a sessao), depois incorporado
    // oficial, depois stream no MediaPlayer. O primario e
    // o ExoPlayer, mal o fetcher entrega o stream.
    private void startExoPreview(String stream) {
        previewIsExo = true;
        exoStreamUrl = stream;
        surfaceView.setVisibility(View.VISIBLE);
        loading.setVisibility(View.VISIBLE);
        webPreview = new ClipExoPreview(activity, surfaceView,
                stream, streamHeaders,
                live ? com.sergio.multidownload.utils.LiveInfo
                        .startEpochFor(url) : 0,
                stream.equals(staticPreviewUrl)
                        ? staticPreviewOffsetMs : Long.MIN_VALUE,
                previewListener());
        applyPreviewVolume(currentVolume());
    }

    private void startWebPreview(String videoId, boolean watch) {
        webPreviewIsWatch = watch;
        previewIsExo = false;
        ClipPreviewPlayer.Listener listener = previewListener();
        webPreview = watch
                ? new ClipWatchPreview(activity, videoId, listener)
                : new ClipWebPreview(activity, videoId, listener);
        surfaceView.setVisibility(View.GONE);
        playerFrame.addView(webPreview.view(), 0);
        applyPreviewVolume(currentVolume());
    }

    // Listener comum ao ExoPlayer e as reservas web: pronto/
    // estado iguais; o erro e que segue a cadeia de reservas
    // de cada um (ExoPlayer -> stream de reserva no
    // ExoPlayer -> pagina movel -> incorporado -> stream no
    // MediaPlayer).
    private ClipPreviewPlayer.Listener previewListener() {
        return new ClipPreviewPlayer.Listener() {
            @Override
            public void onReady(long durationMs) {
                if (closed || webPreview == null) return;
                loading.setVisibility(View.GONE);
                playButton.setVisibility(View.VISIBLE);
                setHintStatus();
                if (durationMs > 0
                        && timeline.getDurationMs() <= 0) {
                    timeline.setDuration(durationMs);
                    applyInitialClip(durationMs);
                    updateLabels();
                }
                if (seekWhenReadyMs >= 0) {
                    webPreview.seek(seekWhenReadyMs);
                    seekWhenReadyMs = -1;
                } else if (!previewReadyOnce) {
                    // Fotograma no inicio do trecho, nao
                    // onde o autoplay parou.
                    webPreview.seek(timeline.getStartMs());
                }
                previewReadyOnce = true;
                if (playWhenReady && audioFocus != null
                        && audioFocus.request()) {
                    playWhenReady = false;
                    webPreview.play();
                }
                // Sem foco (chamada): playWhenReady fica em
                // fila e o ganho do foco retoma.
                updatePlayButton();
            }

            @Override
            public void onError() {
                if (closed || webPreview == null) return;
                if (previewWantedPlaying) {
                    // Reserva seguinte retoma onde esta
                    // falhou, sem novo toque no play.
                    playWhenReady = true;
                }
                boolean wasExo = previewIsExo;
                if (!wasExo) {
                    playerFrame.removeView(webPreview.view());
                }
                // A view do ExoPlayer e a SurfaceView do
                // dialogo: nao se remove, as reservas
                // seguintes desenham nela.
                webPreview.close();
                webPreview = null;
                previewIsExo = false;
                // Play morto sobre rectangulo preto era
                // o sintoma na captura: sem leitor, sem
                // botao, ate uma reserva ficar pronta.
                playButton.setVisibility(View.GONE);
                if (wasExo) {
                    if (!triedFallback && fallbackUrl != null
                            && !fallbackUrl.isEmpty()
                            && !fallbackUrl.equals(exoStreamUrl)) {
                        triedFallback = true;
                        streamUrl = fallbackUrl;
                        startExoPreview(streamUrl);
                        return;
                    }
                    String videoId = com.sergio.multidownload
                            .utils.UrlUtils.youtubeVideoId(url);
                    if (videoId != null) {
                        loading.setVisibility(View.VISIBLE);
                        startWebPreview(videoId, true);
                        return;
                    }
                } else if (webPreviewIsWatch && !triedEmbed) {
                    triedEmbed = true;
                    loading.setVisibility(View.VISIBLE);
                    String videoId = com.sergio.multidownload
                            .utils.UrlUtils.youtubeVideoId(url);
                    if (videoId != null) {
                        startWebPreview(videoId, false);
                        return;
                    }
                }
                surfaceView.setVisibility(View.VISIBLE);
                loading.setVisibility(View.VISIBLE);
                // Stream ja resolvido entretanto?
                preparePlayerIfPossible();
                if (player == null && !triedFresh) {
                    triedFresh = true;
                    ClipPreviewFetcher.fetchClipPreview(
                            activity, url, cookies,
                            ClipController.this::applyPreview, true);
                } else if (player == null
                        && (streamUrl == null
                                || streamUrl.isEmpty())) {
                    showPreviewFailed();
                }
            }

            @Override
            public void onState(boolean playing) {
                updatePlayButton();
            }
        };
    }

    private void applyPreview(String title, long durationMs,
                              String stream, String fallback,
                              java.util.Map<String, String> headers,
                              long previewOffsetMs) {
        if (closed) return;
        if (!live && com.sergio.multidownload.utils.LiveInfo
                .isLive(url)) {
            live = true;
        }
        if (title != null && !title.isEmpty()) {
            titleView.setText(title);
        }
        if (durationMs > 0
                && durationMs != timeline.getDurationMs()) {
            long start = timeline.getStartMs();
            long end = timeline.getEndMs();
            timeline.setDuration(durationMs);
            // Preservar o trecho escolhido, limitado a duracao
            // real; sem escolha ainda, primeiros 1:30.
            if (end <= 0) {
                applyInitialClip(durationMs);
            } else {
                timeline.setClip(Math.min(start, durationMs - 1000),
                        Math.min(Math.max(end, start + 1000),
                                durationMs));
            }
            updateLabels();
        }
        streamUrl = stream;
        fallbackUrl = fallback;
        streamHeaders = headers;
        if (previewOffsetMs != Long.MIN_VALUE
                && stream != null && !stream.isEmpty()) {
            // Fonte fixa so e construida para live: prova
            // suficiente mesmo sem inicio/decorrido no
            // LiveInfo (Facebook), para o download nao
            // voltar a adivinhar e cair na reserva lenta.
            live = true;
            staticPreviewUrl = stream;
            staticPreviewOffsetMs = previewOffsetMs;
        }
        if (webPreview != null) {
            // Leitor activo manda (ExoPlayer ou reserva web);
            // stream novo fica guardado para as reservas.
            if (webPreview.isReady()) {
                loading.setVisibility(View.GONE);
                playButton.setVisibility(View.VISIBLE);
                setHintStatus();
            }
        } else if (stream != null && !stream.isEmpty()
                && !stream.equals(exoStreamUrl)) {
            // ExoPlayer primario mal o stream chega (HLS de
            // live incluido); URL ja falhado nao se repete.
            setHintStatus();
            startExoPreview(stream);
        } else if (stream != null && !stream.isEmpty()) {
            // Este stream ja falhou no ExoPlayer: reserva web
            // no YouTube, senao MediaPlayer no mesmo stream.
            String videoId = com.sergio.multidownload.utils
                    .UrlUtils.youtubeVideoId(url);
            if (videoId != null && !triedEmbed) {
                loading.setVisibility(View.VISIBLE);
                startWebPreview(videoId, true);
            } else {
                setHintStatus();
                preparePlayerIfPossible();
            }
        } else if (!triedFresh) {
            triedFresh = true;
            ClipPreviewFetcher.fetchClipPreview(activity, url, cookies,
                    this::applyPreview, true);
        } else {
            // Sem stream nenhum: pagina movel do YouTube
            // ainda pode pre-visualizar; fora dele, sem leitor.
            String videoId = com.sergio.multidownload.utils
                    .UrlUtils.youtubeVideoId(url);
            if (videoId != null && !triedEmbed) {
                loading.setVisibility(View.VISIBLE);
                startWebPreview(videoId, true);
            } else {
                showPreviewFailed();
            }
        }
    }

    private void showPreviewFailed() {
        previewFailed = true;
        loading.setVisibility(View.GONE);
        playButton.setVisibility(View.GONE);
        statusView.setText(R.string.clip_preview_failed);
    }

    /** Toque no aviso, no ecra preto ou num botao de ver, depois
     *  de falhar: volta a tentar do inicio. */
    private void restartPreview() {
        if (closed || !previewFailed) return;
        previewFailed = false;
        triedFallback = false;
        triedFresh = false;
        triedEmbed = false;
        streamUrl = null;
        fallbackUrl = null;
        exoStreamUrl = null;
        if (player != null) {
            try {
                player.release();
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
            player = null;
        }
        playerReady = false;
        loading.setVisibility(View.VISIBLE);
        statusView.setText(R.string.clip_loading_preview);
        ClipPreviewFetcher.fetchClipPreview(activity, url, cookies,
                this::applyPreview, true);
    }

    // Stream falhou/demorou: reserva mais leve, depois
    // extraccao fresca (URL assinado expirado da 403).
    private void retryPreview() {
        if (closed) return;
        if (player != null) {
            try { player.release(); } catch (Exception ignored) { }
            player = null;
        }
        playerReady = false;
        if (!triedFallback && fallbackUrl != null
                && !fallbackUrl.isEmpty()
                && !fallbackUrl.equals(streamUrl)) {
            triedFallback = true;
            streamUrl = fallbackUrl;
            loading.setVisibility(View.VISIBLE);
            preparePlayerIfPossible();
        } else if (!triedFresh) {
            triedFresh = true;
            triedFallback = false;
            loading.setVisibility(View.VISIBLE);
            ClipPreviewFetcher.fetchClipPreview(activity, url, cookies,
                    this::applyPreview, true);
        } else {
            showPreviewFailed();
        }
    }

    private void preparePlayerIfPossible() {
        if (closed || player != null || webPreview != null
                || !surfaceReady
                || streamUrl == null || streamUrl.isEmpty()) {
            return;
        }
        try {
            player = new MediaPlayer();
            player.setAudioAttributes(
                    new android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes
                                    .USAGE_MEDIA)
                            .setContentType(android.media
                                    .AudioAttributes
                                    .CONTENT_TYPE_MOVIE)
                            .build());
            player.setSurface(surfaceView.getHolder().getSurface());
            if (streamHeaders != null && !streamHeaders.isEmpty()) {
                player.setDataSource(activity,
                        android.net.Uri.parse(
                                PreviewPair.video(streamUrl)),
                        streamHeaders);
            } else {
                player.setDataSource(PreviewPair.video(streamUrl));
            }
            final MediaPlayer preparing = player;
            handler.postDelayed(() -> {
                if (!closed && player == preparing && !playerReady) {
                    retryPreview();
                }
            }, 8000);
            player.setOnPreparedListener(mp -> {
                playerReady = true;
                previewFailed = false;
                applyPreviewVolume(currentVolume());
                loading.setVisibility(View.GONE);
                playButton.setVisibility(View.VISIBLE);
                long dur = mp.getDuration();
                if (dur > 0 && timeline.getDurationMs() <= 0) {
                    timeline.setDuration(dur);
                    applyInitialClip(dur);
                    updateLabels();
                }
                fitSurface(mp.getVideoWidth(), mp.getVideoHeight());
                if (seekWhenReadyMs >= 0) {
                    mp.seekTo((int) seekWhenReadyMs);
                    seekWhenReadyMs = -1;
                }
                if (playWhenReady && audioFocus != null
                        && audioFocus.request()) {
                    playWhenReady = false;
                    mp.start();
                }
                updatePlayButton();
            });
            player.setOnVideoSizeChangedListener((mp, w, h) ->
                    fitSurface(w, h));
            player.setOnCompletionListener(mp -> {
                previewingClip = false;
                previewWantedPlaying = false;
                updatePlayButton();
            });
            player.setOnErrorListener((mp, what, extra) -> {
                if (!playerReady) retryPreview();
                return true;
            });
            player.prepareAsync();
        } catch (Exception e) {
            retryPreview();
        }
    }

    /** Superficie na proporcao do video, sem esticar nem
     *  redimensionar a View (isso destruia a surface e o
     *  leitor ficava preto). */
    private void fitSurface(int videoWidth, int videoHeight) {
        if (videoWidth <= 0 || videoHeight <= 0) return;
        try {
            surfaceView.getHolder()
                    .setFixedSize(videoWidth, videoHeight);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    private float currentVolume() {
        return audioFocus != null ? audioFocus.volume() : 1f;
    }

    private void applyPreviewVolume(float volume) {
        if (webPreview != null) {
            webPreview.setVolume(volume);
        }
        if (player != null) {
            try {
                player.setVolume(volume, volume);
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
        }
    }

    /** Chamada/perda de foco: pausar ja, intencao intacta. */
    private void pausePreviewForFocusLoss() {
        if (webPreview != null) {
            webPreview.pause();
        }
        if (player != null && playerReady) {
            try {
                if (player.isPlaying()) player.pause();
            } catch (Exception ignored) {
            }
        }
        updatePlayButton();
    }

    /** Foco recuperado: retomar se havia intencao. */
    private void resumePreviewAfterFocusGain() {
        if (closed || !previewWantedPlaying) return;
        if (webPreview != null && webPreview.isReady()) {
            playWhenReady = false;
            webPreview.play();
        } else if (player != null && playerReady) {
            playWhenReady = false;
            try {
                player.start();
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
        } else {
            // Leitor ainda a preparar/reserva a caminho:
            // arranca no onReady, ja com foco.
            playWhenReady = true;
        }
        updatePlayButton();
    }

    private void togglePlay() {
        if (webPreview != null) {
            if (webPreview.isPlaying()) {
                previewWantedPlaying = false;
                playWhenReady = false;
                webPreview.pause();
                previewingClip = false;
                updatePlayButton();
                return;
            }
            if (!webPreview.isReady()) {
                // Toque durante o carregamento: fica em fila
                // e arranca no onReady (antes era ignorado).
                previewWantedPlaying = true;
                seekWhenReadyMs = timeline.getStartMs();
                playWhenReady = true;
                previewingClip = true;
                loading.setVisibility(View.VISIBLE);
                return;
            }
            previewWantedPlaying = true;
            long pos = webPreview.positionMs();
            if (pos < timeline.getStartMs()
                    || pos >= timeline.getEndMs()) {
                webPreview.seek(timeline.getStartMs());
            }
            previewingClip = true;
            if (audioFocus != null && audioFocus.request()) {
                playWhenReady = false;
                webPreview.play();
            } else {
                // Chamada em curso: em fila, sem tocar
                // por cima; o ganho retoma.
                playWhenReady = true;
            }
            updatePlayButton();
            return;
        }
        if (player == null || !playerReady) return;
        try {
            if (player.isPlaying()) {
                previewWantedPlaying = false;
                playWhenReady = false;
                player.pause();
                previewingClip = false;
            } else {
                previewWantedPlaying = true;
                long pos = player.getCurrentPosition();
                if (pos < timeline.getStartMs()
                        || pos >= timeline.getEndMs()) {
                    player.seekTo((int) timeline.getStartMs());
                }
                previewingClip = true;
                if (audioFocus != null
                        && audioFocus.request()) {
                    playWhenReady = false;
                    player.start();
                } else {
                    playWhenReady = true;
                }
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        updatePlayButton();
    }

    private void seekPreview(long positionMs, boolean play) {
        if (play) previewWantedPlaying = true;
        boolean canPlay = !play || audioFocus == null
                || audioFocus.request();
        if (webPreview != null) {
            if (webPreview.isReady()) {
                webPreview.seek(positionMs);
                if (play && canPlay) {
                    playWhenReady = false;
                    webPreview.play();
                } else if (play) {
                    // Sem foco (chamada): fotograma certo
                    // ja, som so quando o foco voltar.
                    playWhenReady = true;
                }
                updatePlayButton();
            } else {
                seekWhenReadyMs = positionMs;
                playWhenReady = play || playWhenReady;
            }
        } else if (player != null && playerReady) {
            try {
                player.seekTo((int) positionMs);
                if (play && canPlay) {
                    playWhenReady = false;
                    player.start();
                } else if (play) {
                    playWhenReady = true;
                }
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
            updatePlayButton();
        } else {
            seekWhenReadyMs = positionMs;
            playWhenReady = play || playWhenReady;
            if (play) restartPreview();
        }
    }

    private void updatePlayButton() {
        boolean playing = false;
        if (webPreview != null) {
            playing = webPreview.isPlaying();
        } else if (player != null && playerReady) {
            try {
                playing = player.isPlaying();
            } catch (Exception ignored) {
            }
        }
        playButton.setImageResource(playing
                ? R.drawable.ic_pause : R.drawable.ic_play);
        playButton.setContentDescription(activity.getString(playing
                ? R.string.menu_pause : R.string.menu_play));
    }

    private void setNudgeStep(long stepMs) {
        nudgeStepMs = stepMs;
        updateStepSelection();
    }

    private void updateStepSelection() {
        TextView[] steps = {step5, step60, step600};
        long[] values = {5000, 60000, 600000};
        for (int i = 0; i < steps.length; i++) {
            if (steps[i] == null) continue;
            boolean selected = nudgeStepMs == values[i];
            steps[i].setBackgroundResource(selected
                    ? R.drawable.bg_button_primary
                    : R.drawable.bg_input);
            steps[i].setTextColor(activity.getColor(selected
                    ? R.color.on_primary
                    : R.color.text_primary));
        }
    }

    /** Ajuste fino do prototipo (Inicio/Fim -/+ passo),
     *  compacto: minimo de 1 s de trecho, limitado a
     *  duracao, e fotograma do marcador mexido (fim:
     *  ultimos 5 s). */
    private void nudge(int thumb, int direction) {
        long duration = timeline.getDurationMs();
        if (duration <= 0) return;
        long start = timeline.getStartMs();
        long end = timeline.getEndMs();
        long delta = direction * nudgeStepMs;
        if (thumb == 0) {
            start = Math.max(0, Math.min(end - 1000,
                    start + delta));
        } else {
            end = Math.min(duration, Math.max(start + 1000,
                    end + delta));
        }
        timeline.setClip(start, end);
        updateLabels();
        seekPreview(thumb == 0 ? start
                : Math.max(start, end - 5000), false);
    }

    private void updateTypeSelection() {
        if (qualitySpinner != null) {
            qualitySpinner.setEnabled(!audioMp3);
            qualitySpinner.setAlpha(audioMp3 ? 0.45f : 1f);
        }
        updateSizeLabel();
        typeVideo.setBackgroundResource(audioMp3
                ? R.drawable.bg_input : R.drawable.bg_button_primary);
        typeVideo.setTextColor(activity.getColor(audioMp3
                ? R.color.text_primary : R.color.on_primary));
        typeMp3.setBackgroundResource(audioMp3
                ? R.drawable.bg_button_primary : R.drawable.bg_input);
        typeMp3.setTextColor(activity.getColor(audioMp3
                ? R.color.on_primary : R.color.text_primary));
    }

    // Entrega progressiva dos tamanhos do inteiro: so
    // preencher o que chegou (entregas so-duracao vem a 0 e
    // nao podem apagar tamanhos ja mostrados).
    private void applySizes(int[] qualities, long[] videoBytes,
                            long audioBytes, long mp3Bytes,
                            boolean complete) {
        if (closed) return;
        if (qualities != null && qualities.length > 0) {
            // Fundir sem apagar tamanhos ja mostrados.
            java.util.Map<Integer, Long> merged =
                    new java.util.TreeMap<>(
                            java.util.Collections.reverseOrder());
            for (int i = 0; i < sizeQualities.length; i++) {
                merged.put(sizeQualities[i],
                        i < sizeVideoBytes.length
                                ? sizeVideoBytes[i] : 0L);
            }
            for (int i = 0; i < qualities.length; i++) {
                long v = videoBytes != null
                        && i < videoBytes.length
                        ? videoBytes[i] : 0;
                Long old = merged.get(qualities[i]);
                merged.put(qualities[i],
                        v > 0 ? v : old != null ? old : 0L);
            }
            sizeQualities = new int[merged.size()];
            sizeVideoBytes = new long[merged.size()];
            int i = 0;
            for (java.util.Map.Entry<Integer, Long> e
                    : merged.entrySet()) {
                sizeQualities[i] = e.getKey();
                sizeVideoBytes[i] = e.getValue();
                i++;
            }
            // Spinner: todas as possiveis; selecao lembrada/
            // escolhida mantem-se no nivel que a satisfaz.
            qualityOptions.clear();
            for (int q : sizeQualities) qualityOptions.add(q);
            int best = qualityOptions.get(
                    qualityOptions.size() - 1);
            for (int q : qualityOptions) {
                if (q <= selectedQuality) { best = q; break; }
            }
            selectedQuality = best;
            refreshQualitySpinner();
            typeVideo.setText(activity.getString(
                    R.string.clip_type_video_quality,
                    selectedQuality));
        }
        if (mp3Bytes > 0) sizeMp3Bytes = mp3Bytes;
        if (complete) sizesComplete = true;
        updateSizeLabel();
    }

    private void refreshQualitySpinner() {
        if (qualityAdapter == null || qualitySpinner == null) {
            return;
        }
        qualityAdapter.clear();
        for (int q : qualityOptions) {
            qualityAdapter.add(q + "p");
        }
        qualityAdapter.notifyDataSetChanged();
        int idx = qualityOptions.indexOf(selectedQuality);
        if (idx >= 0) qualitySpinner.setSelection(idx);
    }

    // Tamanho do trecho conforme inicio/fim, qualidade e
    // formato actuais. Sem tamanho real da escolha:
    // «a obter tamanho...» enquanto obtem, indisponivel no
    // fim — nunca o tamanho do inteiro nem de outra
    // qualidade/formato.
    private void updateSizeLabel() {
        if (sizeLabel == null || timeline == null) return;
        long clipMs = timeline.getEndMs() - timeline.getStartMs();
        long fullMs = timeline.getDurationMs() > 0
                ? timeline.getDurationMs()
                : SizeFetcher.durationSecondsFor(url) * 1000;
        long bytes = audioMp3
                ? ClipSizeCalculator.clipMp3Bytes(sizeMp3Bytes,
                        clipMs, fullMs)
                : ClipSizeCalculator.clipVideoBytes(
                        ClipSizeCalculator.fullVideoBytes(
                                selectedQuality, sizeQualities,
                                sizeVideoBytes),
                        clipMs, fullMs);
        if (storageLabel != null) {
            long free = StorageSpace.availableBytes();
            boolean tight = free >= 0 && bytes > 0
                    && bytes > free / 2;
            storageLabel.setText(StorageSpace.label(activity, free)
                    + (tight ? activity.getString(
                            R.string
                                    .storage_insufficient_for_choice)
                            : ""));
            storageLabel.setTextColor(activity.getColor(
                    tight ? R.color.error
                            : R.color.text_secondary));
        }
        if (bytes > 0) {
            sizeLabel.setText(activity.getString(R.string.clip_size,
                    FormatUtils.formatSize(bytes)));
        } else {
            sizeLabel.setText(sizesComplete
                    ? R.string.clip_size_unknown
                    : R.string.clip_size_loading);
        }
    }

    private void updateLabels() {
        startLabel.setText(activity.getString(R.string.clip_start,
                ClipTimeFormat.formatTime(timeline.getStartMs())));
        endLabel.setText(activity.getString(R.string.clip_end,
                ClipTimeFormat.formatTime(timeline.getEndMs())));
        lengthLabel.setText(activity.getString(R.string.clip_length,
                ClipTimeFormat.formatTime(Math.max(0,
                        timeline.getEndMs() - timeline.getStartMs()))));
        updateSizeLabel();
    }


    private void close() {
        closed = true;
        previewWantedPlaying = false;
        playWhenReady = false;
        handler.removeCallbacks(positionTick);
        if (webPreview != null) {
            webPreview.close();
            webPreview = null;
        }
        if (player != null) {
            try {
                player.release();
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
            player = null;
        }
        playerReady = false;
        // Leitores parados primeiro, foco largado depois:
        // a outra app retoma ja sem a pre-visualizacao
        // por cima.
        if (audioFocus != null) {
            audioFocus.abandon();
            audioFocus = null;
        }
    }

    static String formatTime(long ms) {
        return ClipTimeFormat.formatTime(ms);
    }
}
