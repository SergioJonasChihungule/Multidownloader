package com.sergio.multidownload.ui.browser;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public class StreamHeadersTest {
    private static final String PAGE = "https://site.example/video/1";

    @Test public void browserHeadersWin() {
        Map<String, String> sent = new HashMap<>();
        sent.put("referer", "https://player.example/");
        sent.put("Origin", "https://player.example");
        sent.put("Cookie", "a=b");
        sent.put("Range", "bytes=0-");
        Map<String, String> h = MediaCapture.streamHeaders(sent, PAGE,
                "UA");
        assertEquals("https://player.example/", h.get("Referer"));
        assertEquals("https://player.example", h.get("Origin"));
        assertEquals("UA", h.get("User-Agent"));
        assertFalse(h.containsKey("Cookie"));
        assertFalse(h.containsKey("Range"));
    }

    @Test public void pageIsTheDefaultReferer() {
        assertEquals(PAGE, MediaCapture.streamHeaders(
                Collections.emptyMap(), PAGE, "UA").get("Referer"));
    }
}
