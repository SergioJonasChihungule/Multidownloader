package com.sergio.multidownload.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Process;

import com.sergio.multidownload.download.fetch.YouTubeQuick;
import com.sergio.multidownload.utils.Quiet;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Volume medido de cada musica. Mede-se uma vez, em segundo
 *  plano, quando a musica toca ou e a seguinte, e fica guardado.
 *  Nas online usa-se a medida que o proprio YouTube fez. */
final class Loudness {
    /** Trechos espalhados pela musica: chegam para a medida e
     *  demoram muito menos do que a ouvir toda. */
    private static final int EXCERPTS = 12;
    private static final long EXCERPT_US = 8_000_000;
    private static final long WAIT_US = 10_000;
    private static final int MAX_STUCK = 300;
    private static final int MAX_SAVED = 5000;

    private static final ExecutorService POOL =
            Executors.newSingleThreadExecutor();

    private final SharedPreferences saved;
    private final Map<String, Double> known = new ConcurrentHashMap<>();
    /** Pedidas nesta sessao: uma que falhe nao se repete sempre. */
    private final Set<String> asked = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    Loudness(Context context) {
        saved = context.getSharedPreferences("loudness",
                Context.MODE_PRIVATE);
    }

    /** null enquanto nao houver medida; pede-a na primeira vez. */
    Double of(String id) {
        Double value = known.get(id);
        if (value != null || !asked.add(id)) return value;
        String stamp = stamp(id);
        value = read(saved.getString(id, ""), stamp);
        if (value != null) {
            known.put(id, value);
            return value;
        }
        POOL.execute(() -> {
            if (closed) return;
            Process.setThreadPriority(
                    Process.THREAD_PRIORITY_BACKGROUND);
            try {
                Double measured = id.startsWith(Track.YT)
                        ? online(id) : file(id);
                if (measured == null) return;
                known.put(id, measured);
                save(id, stamp + " " + measured);
            } catch (Exception unreadable) {
                Quiet.note(unreadable);
            }
        });
        return null;
    }

    void close() { closed = true; }

    private void save(String id, String value) {
        SharedPreferences.Editor edit = saved.edit();
        if (saved.getAll().size() >= MAX_SAVED) edit.clear();
        edit.putString(id, value).apply();
    }

    /** Outro ficheiro com o mesmo nome volta a medir-se. */
    private static String stamp(String id) {
        if (id.startsWith(Track.YT)) return "yt";
        File file = new File(id);
        return file.length() + ":" + file.lastModified();
    }

    static Double read(String text, String stamp) {
        if (!text.startsWith(stamp + " ")) return null;
        try {
            return Double.valueOf(text.substring(stamp.length() + 1));
        } catch (NumberFormatException damaged) {
            return null;
        }
    }

    private static Double online(String id) {
        YouTubeQuick video = YouTubeQuick.get(
                "https://www.youtube.com/watch?v="
                        + id.substring(Track.YT.length()));
        return video == null || Double.isNaN(video.loudness)
                ? null : video.loudness;
    }

    // ------------------------------------------------- ficheiros

    private Double file(String path) throws IOException {
        MediaExtractor source = new MediaExtractor();
        MediaCodec codec = null;
        try {
            source.setDataSource(path);
            MediaFormat format = null;
            for (int i = 0; i < source.getTrackCount(); i++) {
                MediaFormat found = source.getTrackFormat(i);
                String mime = found.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    source.selectTrack(i);
                    format = found;
                    break;
                }
            }
            if (format == null) return null;
            codec = MediaCodec.createDecoderByType(
                    format.getString(MediaFormat.KEY_MIME));
            codec.configure(format, null, null, 0);
            codec.start();
            return new Reading(source, codec, format).run();
        } finally {
            if (codec != null) codec.release();
            source.release();
        }
    }

    private final class Reading {
        private final MediaExtractor source;
        private final MediaCodec codec;
        private final long durationUs;
        private MediaFormat format;
        private LoudnessMeter meter;
        private float[] frame;
        private boolean floats;

        Reading(MediaExtractor source, MediaCodec codec,
                MediaFormat format) {
            this.source = source;
            this.codec = codec;
            durationUs = format.containsKey(MediaFormat.KEY_DURATION)
                    ? format.getLong(MediaFormat.KEY_DURATION) : 0;
        }

        Double run() throws IOException {
            long whole = EXCERPTS * EXCERPT_US;
            if (durationUs <= whole) {
                // Curta, ou sem duracao: seguida desde o inicio.
                excerpt(whole);
            } else {
                for (int i = 0; i < EXCERPTS && !closed; i++) {
                    long start = (durationUs - EXCERPT_US) * i
                            / (EXCERPTS - 1);
                    if (i > 0) {
                        // Um flush logo ao inicio apagava a
                        // configuracao do descodificador.
                        source.seekTo(start, MediaExtractor
                                .SEEK_TO_CLOSEST_SYNC);
                        codec.flush();
                        if (meter != null) meter.jump();
                    }
                    excerpt(EXCERPT_US);
                }
            }
            return closed || meter == null ? null : meter.result();
        }

        private void excerpt(long lengthUs) throws IOException {
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long first = source.getSampleTime();
            boolean sent = false;
            int stuck = 0;
            while (!closed) {
                if (!sent) sent = feed(first + lengthUs);
                int at = codec.dequeueOutputBuffer(info, WAIT_US);
                if (at == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    format = codec.getOutputFormat();
                } else if (at >= 0) {
                    stuck = 0;
                    if (info.size > 0) {
                        ByteBuffer sound = codec.getOutputBuffer(at);
                        sound.position(info.offset);
                        sound.limit(info.offset + info.size);
                        measure(sound.order(ByteOrder.nativeOrder()));
                    }
                    codec.releaseOutputBuffer(at, false);
                    if ((info.flags & MediaCodec
                            .BUFFER_FLAG_END_OF_STREAM) != 0) return;
                } else if (++stuck > MAX_STUCK) {
                    throw new IOException("descodificador parado");
                }
            }
        }

        /** true depois de entregue o ultimo bocado do trecho. */
        private boolean feed(long endUs) {
            int at = codec.dequeueInputBuffer(WAIT_US);
            if (at < 0) return false;
            long time = source.getSampleTime();
            int size = time < 0 || time >= endUs ? -1
                    : source.readSampleData(codec.getInputBuffer(at), 0);
            if (size < 0) {
                codec.queueInputBuffer(at, 0, 0, 0,
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                return true;
            }
            codec.queueInputBuffer(at, 0, size, time, 0);
            source.advance();
            return false;
        }

        private void measure(ByteBuffer sound) {
            if (format != null) {
                int channels = format.getInteger(
                        MediaFormat.KEY_CHANNEL_COUNT);
                int rate = format.getInteger(
                        MediaFormat.KEY_SAMPLE_RATE);
                floats = format.getInteger(
                        MediaFormat.KEY_PCM_ENCODING,
                        AudioFormat.ENCODING_PCM_16BIT)
                        == AudioFormat.ENCODING_PCM_FLOAT;
                // Depois de cada salto o formato repete-se.
                if (meter == null || !meter.fits(rate, channels)) {
                    meter = new LoudnessMeter(rate, channels);
                    frame = new float[channels];
                }
                format = null;
            }
            if (meter == null) return;
            int bytes = frame.length * (floats ? 4 : 2);
            while (sound.remaining() >= bytes) {
                for (int c = 0; c < frame.length; c++) {
                    frame[c] = floats ? sound.getFloat()
                            : sound.getShort() / 32768f;
                }
                meter.add(frame);
            }
        }
    }
}
