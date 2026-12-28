package com.sergio.multidownload.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class LiveInfoTest {
    /** Como o yt-dlp entrega o Facebook: is_live e live_status
     *  sempre a null, em live ou nao. */
    private static JSONObject facebook(int fragments)
            throws Exception {
        JSONArray list = new JSONArray();
        for (int i = 0; i < fragments; i++) {
            list.put(new JSONObject().put("path", i + ".m4s"));
        }
        JSONObject format = new JSONObject()
                .put("protocol", fragments > 0
                        ? "http_dash_segments" : "https")
                .put("url", "https://video.xx.fbcdn.net/v/1.mpd");
        if (fragments > 0) format.put("fragments", list);
        return new JSONObject()
                .put("extractor_key", "Facebook")
                .put("is_live", JSONObject.NULL)
                .put("live_status", JSONObject.NULL)
                .put("formats", new JSONArray().put(format));
    }

    @Test public void reconheceLiveDoFacebookPelosSegmentos()
            throws Exception {
        assertTrue(LiveInfo.isLive(facebook(21)));
    }

    @Test public void videoNormalDoFacebookNaoELive()
            throws Exception {
        assertFalse(LiveInfo.isLive(facebook(0)));
        assertFalse(LiveInfo.isLive(facebook(1)));
    }

    @Test public void estadoDitoPeloExtractorManda()
            throws Exception {
        assertFalse(LiveInfo.isLive(facebook(21)
                .put("live_status", "was_live")));
    }

    @Test public void segmentosDeOutroSiteNaoSaoLive()
            throws Exception {
        JSONObject info = facebook(21).put("extractor_key", "Outro");
        info.getJSONArray("formats").getJSONObject(0)
                .put("url", "https://ex.com/v/1.mpd");
        assertFalse(LiveInfo.isLive(info));
    }

    @Test public void duracaoDoFacebookEOdecorrido()
            throws Exception {
        long now = System.currentTimeMillis() / 1000;
        JSONObject info = facebook(21).put("duration", 600)
                .put("timestamp", now - 5 * 86400);
        assertEquals(600, LiveInfo.elapsedSec(info), 2);
    }
}
