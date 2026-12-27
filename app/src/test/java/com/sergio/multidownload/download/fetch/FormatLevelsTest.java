package com.sergio.multidownload.download.fetch;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class FormatLevelsTest {
    private static JSONObject format(String id, int height, String ext,
            String video, String audio, double tbr, long size)
            throws Exception {
        return new JSONObject().put("format_id", id).put("height", height)
                .put("ext", ext).put("vcodec", video).put("acodec", audio)
                .put("tbr", tbr).put("filesize", size)
                .put("url", "https://ex.com/" + id)
                .put("protocol", "https");
    }

    @Test public void prefereMp4ComM4aESoMostraQualidadesDistintas()
            throws Exception {
        FormatLevels l = new FormatLevels(new JSONObject(), new JSONArray()
                .put(format("vp9", 1080, "webm", "vp9", "none", 9000, 90))
                .put(format("137", 1080, "mp4", "avc1", "none", 4000, 80))
                .put(format("136", 720, "mp4", "avc1", "none", 2000, 40))
                .put(format("140", 0, "m4a", "none", "mp4a", 128, 5))
                .put(format("251", 0, "webm", "none", "opus", 160, 6)));
        assertEquals(1080, l.maxQuality);
        assertArrayEquals(new int[] {1080, 720}, l.allQualities);
        assertEquals("137", l.levelFormat[l.maxIdx].optString("format_id"));
        assertTrue(l.levelUseM4a[l.maxIdx]);
        assertEquals(5, l.bestM4a);
        assertEquals(6, l.bestAudio);
    }

    @Test public void facebookSoComHdESd() throws Exception {
        FormatLevels l = new FormatLevels(
                new JSONObject().put("width", 720).put("height", 1280),
                new JSONArray()
                        .put(format("hd", 0, "mp4", "none", "none", 0, 50))
                        .put(format("sd", 0, "mp4", "none", "none", 0, 20)));
        assertArrayEquals(new int[] {720, 360}, l.allQualities);
        assertTrue(l.levelHasAudio[l.maxIdx]);
    }

    @Test public void semFormatosNaoInventaQualidades() {
        FormatLevels l = new FormatLevels(new JSONObject(), null);
        assertEquals(0, l.maxQuality);
        assertEquals(0, l.allQualities.length);
    }
}
