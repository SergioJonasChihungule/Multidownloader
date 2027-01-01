package com.sergio.multidownload.lyrics;

import com.sergio.multidownload.download.fetch.LinkResolver;

/** De que sites vale a pena procurar letra. Os videos das redes
 *  sociais nao sao musicas publicadas: o titulo e o autor sao os da
 *  publicacao e so dariam a letra de outra coisa. */
public final class LyricsSource {
    private static final String[] SOCIAL = {
            "facebook.com", "fb.watch", "fb.com", "instagram.com",
            "tiktok.com", "x.com", "twitter.com", "threads.net",
            "threads.com", "snapchat.com", "pinterest.com", "pin.it",
            "reddit.com", "kwai.com", "whatsapp.com",
    };

    private LyricsSource() { }

    public static boolean mayHaveLyrics(String url) {
        String host = LinkResolver.hostOf(url);
        for (String social : SOCIAL) {
            if (LinkResolver.hostIs(host, social)) return false;
        }
        return true;
    }
}
