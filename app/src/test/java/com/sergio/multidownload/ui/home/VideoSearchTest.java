package com.sergio.multidownload.ui.home;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class VideoSearchTest {

    @Test public void readsVideoLine() {
        org.json.JSONObject video = VideoSearch.parse(
                "{\"id\": \"abc\", \"title\": \"Um vídeo\", "
                        + "\"view_count\": 12, \"live_status\": null}");
        assertNotNull(video);
        assertEquals(12, video.optLong("view_count", -1));
    }

    @Test public void ignoresOtherLines() {
        assertNull(VideoSearch.parse(null));
        assertNull(VideoSearch.parse("[download] Finished"));
        assertNull(VideoSearch.parse("{\"id\": \"abc\""));
        assertNull(VideoSearch.parse(
                "{\"id\": \"abc\", \"title\": null}"));
    }

    @Test public void ignoresUpcomingVideos() {
        assertNull(VideoSearch.parse("{\"id\": \"abc\", "
                + "\"title\": \"Estreia\", "
                + "\"live_status\": \"is_upcoming\"}"));
    }
}
