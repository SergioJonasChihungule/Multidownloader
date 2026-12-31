package com.sergio.multidownload.ui.clip;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ChunkedDataSourceTest {
    private static final String FILE =
            "https://rr1---sn-x.googlevideo.com/videoplayback?itag=135";

    @Test public void soFicheirosDoYouTubeComTamanho() {
        assertEquals(1234, ChunkedDataSource.fileSize(
                FILE + "&clen=1234&dur=5"));
        assertEquals(1234, ChunkedDataSource.fileSize(
                FILE + "&clen=1234"));
        assertEquals(-1, ChunkedDataSource.fileSize(FILE));
        assertEquals(-1, ChunkedDataSource.fileSize(
                "https://ex.com/videoplayback?a=1&clen=1234"));
        assertEquals(-1, ChunkedDataSource.fileSize(
                "https://manifest.googlevideo.com/a/b.m3u8"));
    }
}
