package com.sergio.multidownload.download.fetch;

import com.sergio.multidownload.services.CookieHelper;
import com.sergio.multidownload.services.YtDlpRuntime;
import com.sergio.multidownload.services.YtDlpWarm;
import android.content.Context;

/** Adianta a duracao e os tamanhos mal aparece um link (copiado,
 *  escrito ou prestes a ser tocado): quando o dialogo abre ja ca
 *  estao, ou vem a caminho. */
public final class LinkPrefetch {
    private LinkPrefetch() {}

    private static String last;

    public static void prepare(Context context, String url) {
        if (VideoLinks.check(url) != VideoLinks.Kind.VIDEO
                || LinkResolver.isDirectMedia(url)) return;
        synchronized (LinkPrefetch.class) {
            if (url.equals(last)) return;
            last = url;
        }
        Context app = context.getApplicationContext();
        if (YouTubeQuick.videoId(url) != null) {
            // Umas dezenas de KB: vale tambem em dados moveis.
            new Thread(() -> {
                YouTubeQuick quick = YouTubeQuick.get(url);
                if (quick != null) quick.complete(url);
            }, "link-prefetch").start();
            YtDlpWarm.prepare(app);
        } else if (YtDlpRuntime.isMetered(app)) {
            // Dados moveis: so o que nao gasta rede.
            YtDlpWarm.prepare(app);
        } else {
            SizeFetcher.fetchSizes(app, url,
                    CookieHelper.sessionCookies(url),
                    (qualities, videoBytes, audio, mp3, complete) -> { });
        }
    }
}
