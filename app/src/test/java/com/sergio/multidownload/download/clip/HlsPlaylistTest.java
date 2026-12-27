package com.sergio.multidownload.download.clip;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.StringReader;
import org.junit.Test;

public class HlsPlaylistTest {
    private static HlsPlaylist parse(String text) throws Exception {
        return HlsPlaylist.parse(new BufferedReader(
                new StringReader(text)), "https://ex.com/live/a.m3u8");
    }

    @Test public void segmentosComHoraRealEUrlsRelativos()
            throws Exception {
        HlsPlaylist p = parse("#EXTM3U\n"
                + "#EXT-X-PROGRAM-DATE-TIME:2026-12-26T22:00:00.000Z\n"
                + "#EXTINF:5.0,\nsq/10/x.ts\n"
                + "#EXTINF:4.5,\nsq/11/x.ts\n#EXT-X-ENDLIST\n");
        assertEquals(2, p.segments.size());
        assertEquals("https://ex.com/live/sq/10/x.ts",
                p.segments.get(0).url);
        assertEquals(5000, p.segments.get(1).programDateMs
                - p.segments.get(0).programDateMs);
        assertEquals(9.5, p.totalDurationSec(), 1e-9);
        assertTrue(p.endList);
    }

    @Test public void estendeParaTrasPeloNumeroDeSequencia()
            throws Exception {
        HlsPlaylist p = parse("#EXTM3U\n#EXTINF:5,\nsq/10/x.ts\n");
        assertEquals(10, p.extendBack(8), 1e-9);
        assertEquals("https://ex.com/live/sq/8/x.ts",
                p.segments.get(0).url);
        assertEquals(3, p.segments.size());
    }

    @Test public void escolheAMaiorVarianteQueCabe() throws Exception {
        HlsPlaylist p = parse("#EXTM3U\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=9,RESOLUTION=1920x1080\n"
                + "h.m3u8\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=5,RESOLUTION=1280x720\n"
                + "m.m3u8\n");
        assertEquals(720, p.bestVariant(800).height);
        assertEquals(1080, p.bestVariant(1080).height);
        assertEquals("todas acima: a menor", 720, p.bestVariant(144).height);
    }

    @Test public void recusaOQueNaoEHls() throws Exception {
        assertNull(parse("<html></html>"));
    }
}
