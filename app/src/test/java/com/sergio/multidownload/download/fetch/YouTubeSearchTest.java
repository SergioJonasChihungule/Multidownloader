package com.sergio.multidownload.download.fetch;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class YouTubeSearchTest {
    private static JSONObject video(String id, boolean live)
            throws Exception {
        JSONObject v = new JSONObject().put("videoId", id);
        if (!live) v.put("lengthText", new JSONObject());
        return new JSONObject().put("videoRenderer", v);
    }

    private static String page(JSONArray results) throws Exception {
        return new JSONObject().put("contents", new JSONObject()
                .put("list", new JSONArray().put(new JSONObject()
                        .put("contents", results)))).toString();
    }

    @Test public void oPrimeiroQueNaoSejaUmDireto() throws Exception {
        assertEquals("b", YouTubeSearch.parse(page(new JSONArray()
                .put(new JSONObject().put("adSlotRenderer",
                        new JSONObject()))
                .put(video("a", true)).put(video("b", false))
                .put(video("c", false)))));
    }

    @Test public void semResultados() throws Exception {
        assertNull(YouTubeSearch.parse(page(new JSONArray())));
        assertNull(YouTubeSearch.parse(null));
    }
}
