package com.sergio.multidownload.download.fetch;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class PreviewStreamsTest {
    private static final String CDN = "https://video.fbcdn.example/";

    private static JSONObject format(String id, String ext)
            throws Exception {
        return new JSONObject().put("format_id", id).put("ext", ext)
                .put("url", CDN + id).put("protocol", "https")
                .put("http_headers", new JSONObject()
                        .put("User-Agent", "ua-" + id));
    }

    private static JSONObject video(String id, int height, String codec)
            throws Exception {
        return format(id, "mp4").put("height", height)
                .put("vcodec", codec).put("acodec", "none");
    }

    private static JSONObject audio(String id) throws Exception {
        return format(id, "m4a").put("vcodec", "none")
                .put("acodec", "mp4a.40.5").put("tbr", 64);
    }

    private static JSONObject info(JSONObject... formats)
            throws Exception {
        JSONArray list = new JSONArray();
        for (JSONObject f : formats) list.put(f);
        return new JSONObject().put("formats", list);
    }

    /** sd/hd do Facebook: o yt-dlp nao indica os codecs. */
    @Test public void facebookSdThenHd() throws Exception {
        assertArrayEquals(new String[] {CDN + "sd", CDN + "hd"},
                ClipPreviewFetcher.previewStreamUrls(info(
                        format("hd", "mp4"), format("sd", "mp4"))));
    }

    @Test public void facebookSdThenPair() throws Exception {
        assertArrayEquals(new String[] {CDN + "sd",
                        CDN + "v360\n" + CDN + "a"},
                ClipPreviewFetcher.previewStreamUrls(info(
                        format("sd", "mp4"),
                        video("v1080", 1080, "avc1.64"),
                        video("v360", 360, "avc1.4d"), audio("a"))));
    }

    @Test public void separateFilesPlayTogether() throws Exception {
        JSONObject info = info(video("vp9", 480, "vp09"),
                video("v360", 360, "avc1.4d"),
                video("v720", 720, "avc1.64"), audio("a"));
        String stream =
                ClipPreviewFetcher.previewStreamUrls(info)[0];
        assertEquals(CDN + "v360", PreviewPair.video(stream));
        assertEquals(CDN + "a", PreviewPair.audio(stream));
        assertEquals("ua-v360", ClipPreviewFetcher
                .previewHeaders(info, stream).get("User-Agent"));
    }

    @Test public void liveSegmentsAreNotFiles() throws Exception {
        JSONArray parts = new JSONArray().put(1).put(2);
        assertNull(ClipPreviewFetcher.previewStreamUrls(info(
                video("v", 360, "avc1").put("fragments", parts),
                audio("a").put("fragments", parts)))[0]);
    }

    /** No YouTube os separados nao tocam: continua como estava. */
    @Test public void youtubeSeparateFilesIgnored() throws Exception {
        String url = "https://r1.googlevideo.com/videoplayback?id=";
        assertNull(ClipPreviewFetcher.previewStreamUrls(info(
                video("v", 360, "avc1").put("url", url + 1),
                audio("a").put("url", url + 2)))[0]);
    }

    @Test public void videoWithoutSoundIsNotEnough() throws Exception {
        assertNull(ClipPreviewFetcher.previewStreamUrls(
                info(video("v", 360, "avc1")))[0]);
    }

    @Test public void singleStreamHasNoSeparateAudio() {
        assertEquals(CDN, PreviewPair.video(CDN));
        assertNull(PreviewPair.audio(CDN));
    }
}
