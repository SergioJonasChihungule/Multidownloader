package com.sergio.multidownload.recognize;

import com.sergio.multidownload.utils.Quiet;

import android.annotation.SuppressLint;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

/** Ouve pelo microfone, e tambem o que o proprio telemovel esta a
 *  tocar quando ha autorizacao para isso, e tenta reconhecer a musica
 *  varias vezes, com cada vez mais som, ate acertar ou acabar o tempo.
 *  A gravacao fica so na memoria. */
public final class SongListener {
    public enum Failure { NOT_FOUND, SILENCE, MICROPHONE, NETWORK, BUSY }

    /** Tudo na thread principal; nada depois de stop(). */
    public interface Listener {
        /** Volume do som no microfone, de 0 a 1. */
        default void onLevel(float level) { }
        void onFound(Song song);
        void onFailed(Failure failure);
    }

    // Segundos de som ouvidos em cada tentativa.
    private static final int[] TRIES = {5, 9, 13, 18};
    // Mais do que isto nao melhora o reconhecimento.
    private static final int MAX_SECONDS = 12;
    // Menos do que isto nao chega para reconhecer.
    private static final int MIN_SECONDS = 3;
    // Um microfone bloqueado so entrega zeros.
    private static final int SILENT_PEAK = 40;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Listener listener;
    // Por ordem de preferencia: o som do telemovel chega sem ruido.
    private final List<Source> sources = new ArrayList<>();
    private final Object lock = new Object();
    private volatile boolean stopped;

    public SongListener(Listener listener) { this(listener, null); }

    /** device: autorizacao para ouvir as outras apps, ou null. */
    public SongListener(Listener listener, MediaProjection device) {
        this.listener = listener;
        if (device != null) {
            sources.add(new Source(() -> openDevice(device), false));
        }
        sources.add(new Source(SongListener::openMicrophone, true));
    }

    /** So com a autorizacao do microfone; uma vez por objeto. */
    public void start() {
        for (Source source : sources) {
            new Thread(source::record, "ouvir-musica").start();
        }
        new Thread(this::recognize, "reconhecer-musica").start();
    }

    public void stop() {
        stopped = true;
        synchronized (lock) { lock.notifyAll(); }
    }

    // -------------------------------------------------- gravacao

    /** De onde vem o som: o microfone ou o proprio telemovel. */
    private final class Source {
        final Supplier<AudioRecord> opener;
        final boolean showsLevel;
        final short[] sound = new short[
                TRIES[TRIES.length - 1] * Fingerprint.RATE];
        // Os dois sob o cadeado.
        int heard;
        boolean failed;

        Source(Supplier<AudioRecord> opener, boolean showsLevel) {
            this.opener = opener;
            this.showsLevel = showsLevel;
        }

        void record() {
            AudioRecord recorder = null;
            try {
                recorder = opener.get();
                recorder.startRecording();
                short[] chunk = new short[Fingerprint.RATE / 10];
                while (!stopped && heard < sound.length) {
                    int count = recorder.read(chunk, 0, Math.min(
                            chunk.length, sound.length - heard));
                    if (count <= 0) {
                        throw new IllegalStateException(
                                "leitura " + count);
                    }
                    synchronized (lock) {
                        System.arraycopy(chunk, 0, sound, heard, count);
                        heard += count;
                        lock.notifyAll();
                    }
                    if (!showsLevel) continue;
                    float level = level(chunk, count);
                    post(() -> listener.onLevel(level));
                }
            } catch (RuntimeException e) {
                Quiet.note(e);
                synchronized (lock) {
                    failed = true;
                    lock.notifyAll();
                }
            } finally {
                if (recorder != null) recorder.release();
            }
        }
    }

    // Quem chama start() ja verificou a autorizacao.
    @SuppressLint("MissingPermission")
    private static AudioRecord openDevice(MediaProjection device) {
        // Uma app pode proibir que a oucam (o Spotify, por exemplo):
        // dela so chegam zeros, e fica o microfone.
        return new AudioRecord.Builder()
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(Fingerprint.RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build())
                .setBufferSizeInBytes(bufferBytes())
                .setAudioPlaybackCaptureConfig(
                        new AudioPlaybackCaptureConfiguration
                                .Builder(device)
                                .addMatchingUsage(
                                        AudioAttributes.USAGE_MEDIA)
                                .addMatchingUsage(
                                        AudioAttributes.USAGE_GAME)
                                .addMatchingUsage(
                                        AudioAttributes.USAGE_UNKNOWN)
                                .build())
                .build();
    }

    private static int bufferBytes() {
        return Math.max(Fingerprint.RATE, AudioRecord.getMinBufferSize(
                Fingerprint.RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT));
    }

    // Quem chama start() ja verificou a autorizacao.
    @SuppressLint("MissingPermission")
    private static AudioRecord openMicrophone() {
        // O de reconhecimento nao corta o «ruido», que aqui e a musica.
        for (int source : new int[]{
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC}) {
            AudioRecord recorder = new AudioRecord(source,
                    Fingerprint.RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufferBytes());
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

    /** Espera pelo som e devolve os ultimos segundos da melhor fonte;
     *  null se todas falharam. */
    private short[] waitFor(int samples) throws InterruptedException {
        synchronized (lock) {
            while (!stopped && !ready(samples)) lock.wait();
            short[] piece = null;
            for (Source source : sources) {
                if (source.heard < MIN_SECONDS * Fingerprint.RATE
                        || source.failed) continue;
                piece = Arrays.copyOfRange(source.sound, Math.max(0,
                        source.heard - MAX_SECONDS * Fingerprint.RATE),
                        source.heard);
                if (!isSilent(piece)) return piece;
            }
            return piece;
        }
    }

    /** Alguma fonte ja tem o som todo, ou nenhuma o vai ter. */
    private boolean ready(int samples) {
        boolean waiting = false;
        for (Source source : sources) {
            if (source.failed) continue;
            if (source.heard >= samples) return true;
            waiting = true;
        }
        return !waiting;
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
