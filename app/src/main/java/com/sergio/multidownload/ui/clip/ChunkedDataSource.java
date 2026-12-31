package com.sergio.multidownload.ui.clip;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSourceException;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Ficheiros do YouTube lidos aos blocos. Pedidos de uma vez, o
 *  servidor entrega-os quase ao ritmo da reproducao (uns 30 KB/s) e
 *  o video leva segundos a comecar; um bloco pequeno vem a toda a
 *  velocidade. Os outros enderecos passam sem mudar nada. */
final class ChunkedDataSource implements DataSource {
    static final long CHUNK = 2 * 1024 * 1024;

    private final DataSource source;
    private DataSpec whole;
    // Do pedido: quanto ja se leu, e quanto falta do bloco aberto.
    private long read;
    private long length;
    private long chunkLeft;
    private boolean chunked;

    ChunkedDataSource(DataSource source) {
        this.source = source;
    }

    static DataSource.Factory factory(DataSource.Factory sources) {
        return () -> new ChunkedDataSource(sources.createDataSource());
    }

    /** Tamanho que o endereco indica; -1 se nao for um ficheiro do
     *  YouTube. */
    static long fileSize(String url) {
        if (!url.contains(".googlevideo.com/videoplayback?")) return -1;
        int at = url.indexOf("&clen=");
        if (at < 0) return -1;
        int end = url.indexOf('&', at + 1);
        try {
            return Long.parseLong(url.substring(at + 6,
                    end < 0 ? url.length() : end));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    @Override
    public long open(DataSpec spec) throws IOException {
        long size = fileSize(spec.uri.toString());
        chunked = size > 0;
        if (!chunked) return source.open(spec);
        if (spec.position > size) {
            throw new DataSourceException(PlaybackException
                    .ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE);
        }
        whole = spec;
        read = 0;
        length = size - spec.position;
        if (spec.length != C.LENGTH_UNSET) {
            length = Math.min(length, spec.length);
        }
        chunkLeft = 0;
        if (length > 0) openChunk();
        return length;
    }

    private void openChunk() throws IOException {
        chunkLeft = Math.min(CHUNK, length - read);
        source.open(whole.subrange(read, chunkLeft));
    }

    @Override
    public int read(byte[] buffer, int offset, int count)
            throws IOException {
        if (!chunked) return source.read(buffer, offset, count);
        if (count == 0) return 0;
        if (read == length) return C.RESULT_END_OF_INPUT;
        if (chunkLeft == 0) {
            source.close();
            openChunk();
        }
        int got = source.read(buffer, offset, count);
        if (got == C.RESULT_END_OF_INPUT) {
            throw new java.io.EOFException("bloco incompleto");
        }
        read += got;
        chunkLeft -= got;
        return got;
    }

    @Override
    public void addTransferListener(TransferListener listener) {
        source.addTransferListener(listener);
    }

    @Override
    public Uri getUri() { return source.getUri(); }

    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return source.getResponseHeaders();
    }

    @Override
    public void close() throws IOException { source.close(); }
}
