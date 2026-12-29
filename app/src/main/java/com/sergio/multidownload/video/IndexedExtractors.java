package com.sergio.multidownload.video;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.extractor.ChunkIndex;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorInput;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.ExtractorsFactory;
import androidx.media3.extractor.PositionHolder;
import androidx.media3.extractor.SeekMap;
import androidx.media3.extractor.SniffFailure;
import androidx.media3.extractor.TrackOutput;
import androidx.media3.extractor.mp4.FragmentedMp4Extractor;
import androidx.media3.extractor.text.SubtitleParser;

import com.sergio.multidownload.utils.Quiet;

import java.io.FileInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Os leitores de ficheiros do ExoPlayer, mais o que falta aos MP4 em
 *  fragmentos sem indice: a duracao e poder saltar neles. Sem isso o
 *  ExoPlayer toca-os como uma emissao, so do principio. */
@OptIn(markerClass = UnstableApi.class)
public final class IndexedExtractors implements ExtractorsFactory {
    private final Context context;
    private final ExtractorsFactory base;

    public IndexedExtractors(Context context, ExtractorsFactory base) {
        this.context = context.getApplicationContext();
        this.base = base;
    }

    // O ExoPlayer passa por aqui como quer ler as legendas.
    @SuppressWarnings("deprecation")
    @Override
    public ExtractorsFactory experimentalSetTextTrackTranscodingEnabled(
            boolean enabled) {
        base.experimentalSetTextTrackTranscodingEnabled(enabled);
        return this;
    }

    @Override
    public ExtractorsFactory setSubtitleParserFactory(
            SubtitleParser.Factory factory) {
        base.setSubtitleParserFactory(factory);
        return this;
    }

    @Override
    public ExtractorsFactory
            experimentalSetCodecsToParseWithinGopSampleDependencies(
                    int codecs) {
        base.experimentalSetCodecsToParseWithinGopSampleDependencies(
                codecs);
        return this;
    }

    @Override
    public Extractor[] createExtractors() {
        return base.createExtractors();
    }

    @Override
    public Extractor[] createExtractors(Uri uri,
            Map<String, List<String>> headers) {
        Extractor[] all = base.createExtractors(uri, headers);
        if (!ContentResolver.SCHEME_FILE.equals(uri.getScheme())
                && !ContentResolver.SCHEME_CONTENT.equals(
                        uri.getScheme())) return all;
        for (int i = 0; i < all.length; i++) {
            if (all[i].getUnderlyingImplementation()
                    instanceof FragmentedMp4Extractor) {
                all[i] = new Indexed(all[i], uri);
            }
        }
        return all;
    }

    /** O mapa do ficheiro, ou o proprio se nao der para melhor. */
    private SeekMap complete(SeekMap found, Uri uri) {
        try (ParcelFileDescriptor file = context.getContentResolver()
                .openFileDescriptor(uri, "r")) {
            if (file == null || covers(found, file.getStatSize())) {
                return found;
            }
            try (FileInputStream in = new FileInputStream(
                    file.getFileDescriptor())) {
                FragmentIndex index = FragmentIndex.read(
                        in.getChannel());
                return index == null ? found : mapOf(index);
            }
        } catch (IOException | RuntimeException unreadable) {
            Quiet.note(unreadable);
            return found;
        }
    }

    /** Ha ficheiros com um indice so do primeiro fragmento. */
    private static boolean covers(SeekMap found, long size) {
        if (!found.isSeekable()) return false;
        if (!(found instanceof ChunkIndex)) return true;
        ChunkIndex index = (ChunkIndex) found;
        int last = index.length - 1;
        return last >= 0 && index.offsets[last] + index.sizes[last]
                >= size * 0.9;
    }

    private static SeekMap mapOf(FragmentIndex index) {
        int count = index.offsets.length;
        int[] sizes = new int[count];
        long[] durations = new long[count];
        for (int i = 0; i < count; i++) {
            boolean last = i == count - 1;
            sizes[i] = last ? 0 : (int) Math.min(Integer.MAX_VALUE,
                    index.offsets[i + 1] - index.offsets[i]);
            durations[i] = (last ? index.durationUs
                    : index.timesUs[i + 1]) - index.timesUs[i];
        }
        return new ChunkIndex(sizes, index.offsets, durations,
                index.timesUs);
    }

    private final class Indexed implements Extractor {
        private final Extractor base;
        private final Uri uri;

        Indexed(Extractor base, Uri uri) {
            this.base = base;
            this.uri = uri;
        }

        @Override public boolean sniff(ExtractorInput input)
                throws IOException {
            return base.sniff(input);
        }
        @Override public List<SniffFailure> getSniffFailureDetails() {
            return base.getSniffFailureDetails();
        }
        @Override public void init(ExtractorOutput output) {
            base.init(new ExtractorOutput() {
                @Override public TrackOutput track(int id, int type) {
                    return output.track(id, type);
                }
                @Override public void endTracks() { output.endTracks(); }
                @Override public void seekMap(SeekMap map) {
                    output.seekMap(complete(map, uri));
                }
            });
        }
        @Override public int read(ExtractorInput input,
                PositionHolder position) throws IOException {
            return base.read(input, position);
        }
        @Override public void seek(long position, long timeUs) {
            base.seek(position, timeUs);
        }
        @Override public void release() { base.release(); }
        @Override public Extractor getUnderlyingImplementation() {
            return base.getUnderlyingImplementation();
        }
    }
}
