package com.sergio.multidownload.ui.recents;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

public class RecentsFilterTest {
    private static final JSONObject VIDEO = item(
            "Coração de Mãe.mp4", "https://www.youtube.com/watch?v=a",
            false);
    private static final JSONObject SONG = item("Canção.mp3",
            "https://www.facebook.com/reel/1", true);

    private static JSONObject item(String title, String url,
                                   boolean audio) {
        return new JSONObject(java.util.Map.of("title", title,
                "url", url, "audio", audio));
    }

    private static boolean finds(JSONObject item, String typed) {
        return RecentsFilter.matches(item, RecentsFilter.plain(typed),
                RecentsFilter.ALL);
    }

    @Test public void ignoresAccentsCaseAndOrder() {
        assertTrue(finds(VIDEO, "  MAE   coracao "));
        assertTrue(finds(VIDEO, "Mãe"));
        assertFalse(finds(VIDEO, "mae pai"));
        assertTrue(finds(VIDEO, ""));
    }

    @Test public void findsBySite() {
        assertTrue(finds(VIDEO, "youtube"));
        assertFalse(finds(VIDEO, "facebook"));
        assertTrue(finds(SONG, "facebook"));
    }

    @Test public void filtersByType() {
        assertTrue(RecentsFilter.matches(VIDEO, "",
                RecentsFilter.VIDEO));
        assertFalse(RecentsFilter.matches(VIDEO, "",
                RecentsFilter.AUDIO));
        assertTrue(RecentsFilter.matches(SONG, "cancao",
                RecentsFilter.AUDIO));
        assertFalse(RecentsFilter.matches(SONG, "",
                RecentsFilter.VIDEO));
    }
}
