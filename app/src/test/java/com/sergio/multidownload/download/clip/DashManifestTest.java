package com.sergio.multidownload.download.clip;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.util.List;
import org.junit.Test;

public class DashManifestTest {
    private static final long START = 1_766_786_400_000L;

    private static String rep(String id, int height, int bandwidth) {
        return "<Representation id='" + id + "' bandwidth='" + bandwidth
                + "' height='" + height + "'/>";
    }

    private static final String MPD = "<MPD type='dynamic' "
            + "availabilityStartTime='"
            + java.time.Instant.ofEpochMilli(START) + "'><Period>"
            + "<AdaptationSet mimeType='video/mp4'>"
            + "<SegmentTemplate timescale='1000' startNumber='1' "
            + "initialization='$RepresentationID$/i.mp4' "
            + "media='$RepresentationID$/$Number$.m4s?a=1&b=2'>"
            + "<SegmentTimeline><S t='0' d='2000' r='4'/>"
            + "</SegmentTimeline></SegmentTemplate>"
            + rep("hd", 1080, 900) + rep("md", 720, 500)
            + "</AdaptationSet></Period></MPD>";

    @Test public void escolheQualidadeEAncoraEmHoraReal()
            throws Exception {
        DashManifest m = DashManifest.parse("https://ex.com/v/m.mpd",
                MPD, 720);
        assertEquals(720, m.video.height);
        List<DashManifest.Segment> all = m.video.segments;
        assertEquals(5, all.size());
        assertEquals("https://ex.com/v/md/1.m4s?a=1&b=2", all.get(0).url);
        assertEquals(START, all.get(0).startMs);
        assertEquals(2000, all.get(0).durationMs);
    }

    @Test public void selecionaSoOsSegmentosDoTrecho() throws Exception {
        DashManifest m = DashManifest.parse("https://ex.com/v/m.mpd",
                MPD, 1080);
        List<DashManifest.Segment> cut = DashManifest.select(
                m.video.segments, START + 3000, START + 6000);
        assertEquals(2, cut.size());
        assertEquals(START + 2000, cut.get(0).startMs);
    }

    @Test public void recusaManifestoSemPeriodos() {
        assertThrows(IllegalStateException.class, () -> DashManifest
                .parse("https://ex.com/m.mpd", "<MPD/>", 720));
    }
}
