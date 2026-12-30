package com.sergio.multidownload.download.fetch;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class YouTubeQuickTest {
    private static JSONObject format(int itag, String mime, int height,
            int bitrate, String size)
            throws Exception {
        JSONObject f = new JSONObject().put("itag", itag)
                .put("mimeType", mime).put("averageBitrate", bitrate)
                .put("url", "https://ex.com/" + itag);
        if (height > 0) f.put("height", height);
        if (size != null) f.put("contentLength", size);
        return f;
    }

    private static JSONObject video(boolean live)
            throws Exception {
        return new JSONObject()
                .put("videoDetails", new JSONObject().put("title", "Tema")
                        .put("lengthSeconds", "213").put("isLive", live))
                .put("streamingData", new JSONObject()
                        .put("formats", new JSONArray().put(format(18,
                                "video/mp4; codecs=\"avc1, mp4a\"",
                                360, 500000, "9000")))
                        .put("adaptiveFormats", new JSONArray()
                                .put(format(137,
                                        "video/mp4; codecs=\"avc1\"",
                                        1080, 4000000, "80000"))
                                .put(format(248,
                                        "video/webm; codecs=\"vp9\"",
                                        1080, 5000000, "70000"))
                                .put(format(136,
                                        "video/mp4; codecs=\"avc1\"",
                                        720, 2000000, null))
                                .put(format(140,
                                        "audio/mp4; codecs=\"mp4a\"",
                                        0, 128000, "5000"))
                                .put(format(251,
                                        "audio/webm; codecs=\"opus\"",
                                        0, 160000, "6000"))));
    }

    @Test public void tamanhosComOAudioQueSeJunta() throws Exception {
        YouTubeQuick q = YouTubeQuick.parse(video(false).toString());
        assertEquals("Tema", q.title);
        assertEquals(213, q.duration);
        assertArrayEquals(new int[] {1080, 720, 480}, q.qualities);
        // 720p sem tamanho na resposta: por saber, nunca estimado.
        assertArrayEquals(new long[] {85000, 0, 9000}, q.videoBytes());
        assertEquals(85000, q.bytesFor(false, false, 1080));
        assertEquals(9000, q.bytesFor(false, false, 480));
        // Audio so com a capa ja medida.
        assertEquals(0, q.bytesFor(true, false, 0));
        assertEquals(0, q.bytesFor(true, true, 0));
    }

    @Test public void directoERecusaFicamParaOYtDlp() throws Exception {
        assertNull(YouTubeQuick.parse(video(true).toString()));
        assertNull(YouTubeQuick.parse(null));
        assertNull(YouTubeQuick.parse(
                "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\"}}"));
    }

    @Test public void volumeMedidoPeloYouTube() throws Exception {
        assertEquals(Double.NaN, YouTubeQuick.parse(
                video(false).toString()).loudness, 0);
        JSONObject json = video(false).put("playerConfig",
                new JSONObject().put("audioConfig", new JSONObject()
                        .put("loudnessDb", 5.5)));
        assertEquals(-8.5, YouTubeQuick.parse(json.toString())
                .loudness, 0.001);
    }

    @Test public void streamsParaTocarSoComOSomOriginal()
            throws Exception {
        JSONObject json = video(false);
        JSONObject streaming = json.getJSONObject("streamingData")
                .put("hlsManifestUrl", "https://ex.com/a.m3u8");
        streaming.getJSONArray("adaptiveFormats")
                .put(format(135, "video/mp4; codecs=\"avc1\"", 480,
                        900000, "1"))
                .put(format(397, "video/mp4; codecs=\"av01\"", 480,
                        950000, "1"))
                .put(format(141, "audio/mp4; codecs=\"mp4a\"", 0,
                        256000, "1").put("audioTrack", new JSONObject()
                                .put("audioIsDefault", false)));
        YouTubeQuick q = YouTubeQuick.parse(json.toString());
        assertEquals("https://ex.com/135", PreviewPair.video(q.stream));
        assertEquals("https://ex.com/140", PreviewPair.audio(q.stream));
        assertEquals("https://ex.com/a.m3u8", q.hls);
        assertNull(YouTubeQuick.parse(video(false).toString()).hls);
    }
}
