package com.sergio.multidownload.download.fetch;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class VideoListerTest {

    @Test public void readsVideoLine() {
        org.json.JSONObject video = VideoLister.parse(
                "{\"id\": \"abc\", \"title\": \"Um vídeo\", "
                        + "\"view_count\": 12, \"live_status\": null}");
        assertNotNull(video);
        assertEquals(12, video.optLong("view_count", -1));
    }

    @Test public void ignoresOtherLines() {
        assertNull(VideoLister.parse(null));
        assertNull(VideoLister.parse("[download] Finished"));
        assertNull(VideoLister.parse("{\"id\": \"abc\""));
        assertNull(VideoLister.parse(
                "{\"id\": \"abc\", \"title\": null}"));
    }

    @Test public void ignoresUpcomingVideos() {
        assertNull(VideoLister.parse("{\"id\": \"abc\", "
                + "\"title\": \"Estreia\", "
                + "\"live_status\": \"is_upcoming\"}"));
    }

    @Test public void ignoresVideosRemovedFromPlaylist() {
        assertNull(VideoLister.parse("{\"id\": \"abc\", "
                + "\"title\": \"[Private video]\"}"));
        assertNull(VideoLister.parse("{\"id\": \"abc\", "
                + "\"title\": \"[Deleted video]\"}"));
    }
}
