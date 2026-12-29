package com.sergio.multidownload.recognize;

import com.sergio.multidownload.utils.Quiet;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.util.Arrays;

/** Ouve pelo microfone e tenta reconhecer a musica varias vezes, com
 *  cada vez mais som, ate acertar ou acabar o tempo. A gravacao fica
 *  so na memoria. */
public final class SongListener {
    public enum Failure { NOT_FOUND, SILENCE, MICROPHONE, NETWORK, BUSY }

    /** Tudo na thread principal; nada depois de stop(). */
    public interface Listener {
        /** Volume do som, de 0 a 1. */
        void onLevel(float level);
        void onFound(Song song);
        void onFailed(Failure failure);
    }

    // Segundos de som ouvidos em cada tentativa.
    private static final int[] TRIES = {5, 9, 13, 18};
    // Mais do que isto nao melhora o reconhecimento.
    private static final int MAX_SECONDS = 12;
    // Um microfone bloqueado so entrega zeros.
    private static final int SILENT_PEAK = 40;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private final short[] sound = new short[
            TRIES[TRIES.length - 1] * Fingerprint.RATE];
    // Os dois sob o cadeado de sound.
    private int heard;
    private boolean microphoneFailed;
    private volatile boolean stopped;

    public SongListener(Listener listener) { this.listener = listener; }

    /** So com a autorizacao do microfone; uma vez por objeto. */
    public void start() {
        new Thread(this::record, "ouvir-musica").start();
        new Thread(this::recognize, "reconhecer-musica").start();
    }

    public void stop() {
        stopped = true;
        synchronized (sound) { sound.notifyAll(); }
    }

    // ------------------------------------------------- microfone

    private void record() {
        AudioRecord recorder = null;
        try {
            recorder = open();
            recorder.startRecording();
            short[] chunk = new short[Fingerprint.RATE / 10];
            while (!stopped && heard < sound.length) {
                int count = recorder.read(chunk, 0, Math.min(
                        chunk.length, sound.length - heard));
                if (count <= 0) {
                    throw new IllegalStateException("leitura " + count);
                }
                synchronized (sound) {
                    System.arraycopy(chunk, 0, sound, heard, count);
                    heard += count;
                    sound.notifyAll();
                }
                float level = level(chunk, count);
                post(() -> listener.onLevel(level));
            }
        } catch (RuntimeException e) {
            Quiet.note(e);
            synchronized (sound) {
                microphoneFailed = true;
                sound.notifyAll();
            }
        } finally {
            if (recorder != null) recorder.release();
        }
    }

    // Quem chama start() ja verificou a autorizacao.
    @SuppressLint("MissingPermission")
    private static AudioRecord open() {
        int bytes = Math.max(Fingerprint.RATE, AudioRecord.getMinBufferSize(
                Fingerprint.RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT));
        // O de reconhecimento nao corta o «ruido», que aqui e a musica.
        for (int source : new int[]{
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC}) {
            AudioRecord recorder = new AudioRecord(source,
                    Fingerprint.RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bytes);
            if (recorder.getState() == AudioRecord.STATE_INITIALIZED) {
                return recorder;
            }
            recorder.release();
        }
        throw new IllegalStateException("microfone indisponivel");
    }

    /** Volume percebido: -60 dB e 0, o maximo e 1. */
    static float level(short[] chunk, int count) {
        double sum = 0;
        for (int i = 0; i < count; i++) sum += (double) chunk[i] * chunk[i];
        double volume = Math.sqrt(sum / count) / Short.MAX_VALUE;
        if (volume <= 0.001) return 0f;
        return (float) Math.min(1, 1 + Math.log10(volume) / 3);
    }

    // ---------------------------------------------- reconhecimento

    private void recognize() {
        Song unsure = null;
        boolean answered = false;
        Exception lastError = null;
        for (int seconds : TRIES) {
            short[] piece;
            try {
                piece = waitFor(seconds * Fingerprint.RATE);
            } catch (InterruptedException e) {
                return;
            }
            if (stopped) return;
            if (piece == null) {
                fail(Failure.MICROPHONE);
                return;
            }
            if (isSilent(piece)) continue;
            try {
                Song song = ShazamClient.identify(piece);
                answered = true;
                if (song != null && song.sure) {
                    found(song);
                    return;
                }
                if (song != null) unsure = song;
            } catch (ShazamClient.BusyException e) {
                fail(Failure.BUSY);
                return;
            } catch (IOException | RuntimeException e) {
                Quiet.note(e);
                // Segunda falha seguida: nao faz esperar pelo resto.
                if (lastError != null && !answered) {
                    fail(Failure.NETWORK);
                    return;
                }
                lastError = e;
            }
        }
        if (unsure != null) {
            found(unsure);
        } else {
            fail(answered ? Failure.NOT_FOUND
                    : lastError != null ? Failure.NETWORK
                    : Failure.SILENCE);
        }
    }

    /** Os ultimos segundos de som; null se o microfone falhou. */
    private short[] waitFor(int samples) throws InterruptedException {
        synchronized (sound) {
            while (heard < samples && !microphoneFailed && !stopped) {
                sound.wait();
            }
            if (microphoneFailed) return null;
            return Arrays.copyOfRange(sound, Math.max(0,
                    heard - MAX_SECONDS * Fingerprint.RATE), heard);
        }
    }

    static boolean isSilent(short[] piece) {
        for (short sample : piece) {
            if (Math.abs(sample) > SILENT_PEAK) return false;
        }
        return true;
    }

    private void found(Song song) {
        post(() -> {
            stop();
            listener.onFound(song);
        });
    }

    private void fail(Failure failure) {
        post(() -> {
            stop();
            listener.onFailed(failure);
        });
    }

    private void post(Runnable action) {
        main.post(() -> {
            if (!stopped) action.run();
        });
    }
}
