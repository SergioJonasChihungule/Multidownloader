package com.sergio.multidownload.ui.clip;

import com.sergio.multidownload.utils.CallWatch;
import com.sergio.multidownload.utils.Quiet;
import android.app.Activity;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;

/**
 * Foco de audio do dialogo de pre-visualizacao do trecho.
 *
 * Problema: nenhum leitor da pre-visualizacao (ExoPlayer,
 * pagina movel/incorporado do YouTube) pedia audio focus. A pre-visualizacao tocava por
 * cima de outra app e, pior, por cima de uma chamada: nada
 * a pausava quando a chamada entrava. O leitor interno
 * (Recentes/Cofre) ja tratava disto no VideoEngine; o
 * dialogo do trecho ficou de fora.
 *
 * Solucao: um so pedido, centralizado aqui e nao em cada
 * leitor (trocar de reserva nao perde nem duplica o foco),
 * feito mal o dialogo abre, como pedido. Transitorio
 * (AUDIOFOCUS_GAIN_TRANSIENT) e nao definitivo: o dialogo e
 * uma interrupcao temporaria -- a outra app pausa e retoma
 * quando o dialogo fecha e o foco e abandonado, em vez de
 * parar de vez. Durante uma chamada o Android recusa o foco:
 * um play nessa altura toca sem ele, como nos outros leitores
 * da app, e o foco volta a pedir-se quando ela acaba.
 *
 * Ceder: perda transitoria (chamada) pausa e retoma ao
 * recuperar, se estava a tocar ou com play em fila; perda
 * definitiva pausa sem retomar (o proximo play volta a
 * pedir); duck baixa o volume sem parar, como no
 * VideoEngine.
 */
final class ClipAudioFocus {

    /** O que o dialogo faz com cada mudanca de foco. */
    interface Host {
        /** Estava a tocar ou com play em fila (quer tocar). */
        boolean wantsPlayback();
        /** Pausar ja, sem apagar a intencao de tocar. */
        void pauseForFocusLoss();
        /** Foco recuperado e havia intencao: retomar. */
        void resumeAfterFocusGain();
        /** Volume do leitor activo (1 = normal, duck < 1). */
        void setVolume(float volume);
        /** A tocar durante uma chamada: abrir outra saida de som. */
        void reopenAudio();
        /** O leitor activo trata ele proprio do foco (WebView). */
        boolean playerTakesFocus();
        boolean isClosed();
    }

    private static final float DUCK_VOLUME = 0.2f;

    private final Activity activity;
    private final Host host;
    private final Handler handler =
            new Handler(Looper.getMainLooper());
    private AudioFocusRequest request;
    // Foco concedido e utilizavel agora. Falso durante
    // chamada (perda transitoria), ganho adiado ou recusa:
    // nenhum play arranca por cima.
    private boolean granted;
    private boolean ducked;
    private boolean resumeOnGain;
    private final CallWatch call;
    // Ja se tocou (ou abriu) durante a chamada em curso.
    private boolean playedInCall;

    ClipAudioFocus(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
        call = new CallWatch(activity, this::onCallEnded);
    }

    /** Pede o foco (ao abrir o dialogo e a cada play).
     *  true = pode tocar ja; false = recusa (a chamar, por
     *  exemplo), o play fica em fila ate ao ganho. */
    boolean request() {
        if (call.inCall()) {
            if (!playedInCall) {
                playedInCall = true;
                call.start();
                host.reopenAudio();
            }
            return true;
        }
        // Pedir tambem aqui tirava o foco ao WebView e parava-o.
        if (granted || host.playerTakesFocus()) return true;
        try {
            AudioManager audio = (AudioManager) activity
                    .getSystemService(Context.AUDIO_SERVICE);
            if (audio == null) return true;
            if (request == null) {
                request = new AudioFocusRequest.Builder(
                        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                        .setAudioAttributes(new AudioAttributes
                                .Builder()
                                .setUsage(AudioAttributes
                                        .USAGE_MEDIA)
                                .setContentType(AudioAttributes
                                        .CONTENT_TYPE_MOVIE)
                                .build())
                        .setAcceptsDelayedFocusGain(true)
                        // Duck tratamos nos (baixar volume);
                        // sem isto o sistema podia pausar.
                        .setWillPauseWhenDucked(false)
                        .setOnAudioFocusChangeListener(
                                this::onFocusChange, handler)
                        .build();
            }
            int result = audio.requestAudioFocus(request);
            granted = result
                    == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            // DELAYED (telefone a tocar) e FAILED: nao tocar
            // por cima; o ganho adiado chega no listener.
            return granted;
        } catch (Exception e) {
            // Como no VideoEngine: sem AudioManager nao se
            // bloqueia a pre-visualizacao.
            granted = true;
            return true;
        }
    }

    private void onCallEnded() {
        playedInCall = false;
        if (!host.isClosed() && !request()) host.pauseForFocusLoss();
    }

    float volume() {
        return ducked ? DUCK_VOLUME : 1f;
    }

    /** Fechar o dialogo: largar o foco para a outra app
     *  retomar. Chamado depois de parar os leitores. */
    void abandon() {
        call.stop();
        playedInCall = false;
        granted = false;
        ducked = false;
        resumeOnGain = false;
        if (request == null) return;
        try {
            AudioManager audio = (AudioManager) activity
                    .getSystemService(Context.AUDIO_SERVICE);
            if (audio != null) {
                audio.abandonAudioFocusRequest(request);
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    private void onFocusChange(int change) {
        if (host.isClosed()) return;
        if (change == AudioManager.AUDIOFOCUS_LOSS) {
            // Definitivo (outra app tomou o foco): pausar
            // sem retomar e largar o pedido; o proximo play
            // do utilizador volta a pedir.
            granted = false;
            resumeOnGain = false;
            // Com o WebView, quem o tomou foi o proprio leitor.
            if (!host.playerTakesFocus()) host.pauseForFocusLoss();
            abandon();
        } else if (change
                == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            // Chamada: ceder ja e retomar quando acabar,
            // se estava a tocar ou com play em fila.
            granted = false;
            resumeOnGain = host.wantsPlayback();
            host.pauseForFocusLoss();
        } else if (change == AudioManager
                .AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            ducked = true;
            host.setVolume(DUCK_VOLUME);
        } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
            boolean wasGranted = granted;
            granted = true;
            if (ducked) {
                ducked = false;
                host.setVolume(1f);
            }
            // Duck nao pausa: ganho a seguir a duck so repoe
            // o volume, nao e um retomar.
            boolean resume = !wasGranted && (resumeOnGain
                    || host.wantsPlayback());
            resumeOnGain = false;
            if (resume) host.resumeAfterFocusGain();
        }
    }
}
