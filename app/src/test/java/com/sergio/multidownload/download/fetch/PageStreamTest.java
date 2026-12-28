package com.sergio.multidownload.download.fetch;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;

public class PageStreamTest {
    private static final String M3U8 =
            "https://cdn.example/v/720P.mp4/master.m3u8?h=abc";

    private static PageStream stream(String title, long seconds) {
        return new PageStream(M3U8, Collections.emptyMap(), title,
                "https://cdn.example/capa.jpg", seconds);
    }

    @Test public void playlistsAreRecognised() {
        assertTrue(PageStream.isPlaylist(M3U8));
        assertTrue(PageStream.isPlaylist("https://a.example/x.MPD"));
        assertFalse(PageStream.isPlaylist(
                "https://a.example/v.mp4/seg-1.ts"));
        assertFalse(PageStream.isPlaylist(
                "https://a.example/log?u=x.m3u8"));
        assertFalse(PageStream.isPlaylist("blob:https://a.example/1"));
        assertFalse(PageStream.isPlaylist(null));
    }

    @Test public void pageNamesTheVideo() throws Exception {
        JSONObject info = new JSONObject(stream(" Um vídeo ", 300)
                .describe("{\"title\":\"master\",\"formats\":[{}]}"));
        assertEquals("Um vídeo", info.getString("title"));
        assertEquals(300, info.getLong("duration"));
        assertEquals("https://cdn.example/capa.jpg",
                info.getString("thumbnail"));
        assertEquals(1, info.getJSONArray("formats").length());
    }

    @Test public void knownDurationAndLiveAreKept() throws Exception {
        assertEquals(10, new JSONObject(stream("a", 300)
                .describe("{\"duration\":10}")).getLong("duration"));
        assertFalse(new JSONObject(stream("a", 300)
                .describe("{\"is_live\":true}")).has("duration"));
        assertEquals("master", new JSONObject(stream("", 0)
                .describe("{\"title\":\"master\"}")).getString("title"));
    }

    @Test public void playlistWithoutCodecsHasQualities()
            throws Exception {
        JSONObject info = new JSONObject(stream("a", 0).describe(
                "{\"formats\":["
                        + "{\"format_id\":\"800\",\"height\":360,"
                        + "\"ext\":\"mp4\",\"protocol\":\"m3u8_native\"},"
                        + "{\"format_id\":\"2000\",\"height\":720,"
                        + "\"ext\":\"mp4\",\"protocol\":\"m3u8_native\"},"
                        + "{\"format_id\":\"som\",\"vcodec\":\"none\"}]}"));
        FormatLevels levels = new FormatLevels(info,
                info.getJSONArray("formats"));
        assertArrayEquals(new int[] {720, 360}, levels.allQualities);
        assertFalse(info.getJSONArray("formats").getJSONObject(2)
                .has("acodec"));
    }

    @Test public void eachPageHasItsOwnStream() {
        PageStream a = stream("a", 0);
        PageStream.remember("https://site.example/a", a);
        assertSame(a, PageStream.of("https://site.example/a"));
        assertNull(PageStream.of("https://site.example/b"));
        for (int i = 0; i < 8; i++) {
            PageStream.remember("https://site.example/n" + i,
                    stream("n", 0));
        }
        assertNull(PageStream.of("https://site.example/a"));
    }
}
