package com.sergio.multidownload.download.fetch;

import static com.sergio.multidownload.download.fetch.VideoLinks.Kind.NOT_VIDEO;
import static com.sergio.multidownload.download.fetch.VideoLinks.Kind.UNKNOWN;
import static com.sergio.multidownload.download.fetch.VideoLinks.Kind.VIDEO;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class VideoLinksTest {

    private static void all(VideoLinks.Kind kind, String... urls) {
        for (String url : urls) {
            assertEquals(url, kind, VideoLinks.check(url));
        }
    }

    @Test public void videos() {
        all(VIDEO,
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=3",
                "https://m.youtube.com/watch?app=desktop&v=dQw4w9WgXcQ",
                "https://youtu.be/dQw4w9WgXcQ?si=abc",
                "https://youtube.com/shorts/abc?feature=share",
                "https://www.youtube.com/live/abc",
                "https://www.youtube.com/@canal/live",
                "https://www.facebook.com/watch/?v=123456789",
                "https://www.facebook.com/reel/123456789",
                "https://www.facebook.com/share/v/1AbCd/",
                "https://www.facebook.com/share/r/1AbCd/",
                "https://www.facebook.com/pagina/videos/titulo/123456/",
                "https://fb.watch/abc/",
                "https://www.instagram.com/reel/abc/?igsh=x",
                "https://www.instagram.com/ana/reel/abc/",
                "https://www.tiktok.com/@ana/video/123?lang=pt",
                "https://vm.tiktok.com/ZMabc/",
                "https://x.com/ana/status/123/video/1",
                "https://vimeo.com/76979871",
                "https://www.dailymotion.com/video/x8abc",
                "https://www.twitch.tv/videos/123456",
                "https://clips.twitch.tv/Abc",
                "https://soundcloud.com/artista/musica",
                "https://site.example/ficheiro.mp4?x=1",
                "https://site.example/direto.m3u8");
    }

    @Test public void notVideos() {
        all(NOT_VIDEO, null,
                "https://www.youtube.com/",
                "https://www.youtube.com/@canal",
                "https://www.youtube.com/results?search_query=v",
                "https://www.youtube.com/playlist",
                "https://www.youtube.com/playlist?list=RDabc",
                "https://www.facebook.com",
                "https://www.facebook.com/ana.silva",
                "https://www.facebook.com/profile.php?id=1",
                "https://www.facebook.com/photo/?fbid=123456",
                "https://www.facebook.com/watch/",
                "https://www.instagram.com/ana/",
                "https://www.instagram.com/reels/",
                "https://www.tiktok.com/@ana",
                "https://www.tiktok.com/@ana/photo/123",
                "https://x.com/ana",
                "https://x.com/ana/status/123/photo/1",
                "https://soundcloud.com/artista",
                "https://www.google.com/",
                "https://site.example/relatorio.pdf",
                "https://site.example/foto.JPG?w=1");
    }

    @Test public void playlists() {
        all(VideoLinks.Kind.PLAYLIST,
                "https://www.youtube.com/playlist?list=PL1",
                "https://youtube.com/playlist?si=x&list=PL1",
                "https://music.youtube.com/playlist?list=OLAK5uy_a");
        // Um video aberto dentro de uma playlist e um video.
        all(VIDEO, "https://www.youtube.com/watch?v=a&list=PL1");
    }

    @Test public void findsPlaylistOfVideo() {
        String page = "https://www.youtube.com/playlist?list=PL1";
        assertEquals(page, PlaylistLinks.playlistOf(
                "https://m.youtube.com/watch?v=a&list=PL1&index=2"));
        assertEquals(page, PlaylistLinks.playlistOf(
                "https://youtu.be/a?list=PL1"));
        // Misturas automaticas nao tem fim.
        assertNull(PlaylistLinks.playlistOf(
                "https://www.youtube.com/watch?v=a&list=RDa"));
        assertEquals("https://www.youtube.com/playlist?list=RDCLAKa",
                PlaylistLinks.playlistOf("https://music.youtube.com"
                        + "/playlist?list=RDCLAKa"));
        assertNull(PlaylistLinks.playlistOf(
                "https://www.youtube.com/watch?v=a"));
        assertNull(PlaylistLinks.playlistOf(
                "https://site.example/?list=PL1"));
        assertNull(PlaylistLinks.playlistOf(null));
    }

    @Test public void onlyKnownAfterOpening() {
        all(UNKNOWN,
                "https://x.com/ana/status/123",
                "https://www.instagram.com/p/abc/",
                "https://www.facebook.com/ana/posts/123456",
                "https://www.facebook.com/share/1AbCd/",
                "https://www.twitch.tv/canal",
                "https://site.example/noticia/video-do-dia");
    }

    @Test public void readsYtDlpErrors() {
        assertTrue(VideoLinks.saysNoVideo(
                "ERROR: Unsupported URL: https://site.example/a"));
        assertTrue(VideoLinks.saysNoVideo("ERROR: [twitter] 1: "
                + "No video could be found in this tweet"));
        assertTrue(VideoLinks.saysNoVideo("ERROR: [Instagram] a: "
                + "There is no video in this post"));
        // Pagina de entrada, rede e bloqueios: nao se sabe.
        assertFalse(VideoLinks.saysNoVideo("ERROR: Unsupported "
                + "URL: https://www.facebook.com/login/?next=x"));
        assertFalse(VideoLinks.saysNoVideo(
                "ERROR: Unable to download webpage: timed out"));
        assertFalse(VideoLinks.saysNoVideo(null));
    }
}
