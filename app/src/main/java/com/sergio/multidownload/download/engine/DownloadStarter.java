package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.download.engine.YtDlpService;

import com.sergio.multidownload.services.CookieHelper;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/** Arranque de downloads (intents para o servico). Extraido de YtDlpService sem mudar comportamento. */
public final class DownloadStarter {
    private DownloadStarter() {}

    public static void start(Context context, String url, String cookies) {
        start(context, url, cookies, false);
    }

    public static void start(Context context, String url, String cookies,
                             boolean audioOnly) {
        start(context, url, cookies, audioOnly, 1080);
    }

    public static void start(Context context, String url, String cookies,
                             boolean audioOnly, int maxHeight) {
        start(context, url, cookies, audioOnly, maxHeight, false);
    }

    public static void start(Context context, String url, String cookies,
                             boolean audioOnly, int maxHeight,
                             boolean mp3) {
        if (cookies == null || cookies.trim().isEmpty()) {
            cookies = CookieHelper.sessionCookies(url);
        }
        Intent intent = new Intent(context, YtDlpService.class);
        intent.putExtra("url", url);
        intent.putExtra("cookies", cookies);
        intent.putExtra("audio", audioOnly);
        intent.putExtra("mp3", mp3);
        intent.putExtra("height", maxHeight);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    /** Como start(audio), mas com título/duração já conhecidos da
     *  pesquisa: aparecem nos Recentes desde o início. O áudio da
     *  pesquisa de música é MP3 (formato principal), com capa,
     *  artista e letra .lrc como nos outros áudios. */
    public static void startKnownAudio(Context context, String url,
                                       String title, long duration,
                                       String thumbUrl) {
        Intent intent = new Intent(context, YtDlpService.class);
        intent.putExtra("url", url);
        // A musica nunca passava cookies: todos os retries iam
        // anonimos e o 403 do visionos nao tinha fallback com
        // sessao. Ler a sessao do navegador interno aqui.
        intent.putExtra("cookies", CookieHelper.sessionCookies(url));
        intent.putExtra("audio", true);
        intent.putExtra("mp3", true);
        intent.putExtra("height", 1080);
        intent.putExtra("known_title", title);
        intent.putExtra("known_duration", duration);
        intent.putExtra("known_thumb", thumbUrl);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    /** Baixar so um trecho (inicio/fim em ms, escolhidos na
     *  linha do tempo): video na qualidade dada ou audio MP3.
     *  Entra na mesma fila/Recentes dos outros downloads. */
    public static void startClip(Context context, String url,
                                 String cookies, boolean audioMp3,
                                 int maxHeight, long clipStartMs,
                                 long clipEndMs) {
        startClip(context, url, cookies, audioMp3, maxHeight,
                clipStartMs, clipEndMs, 0);
    }

    /** knownDuration: decorrido da live no dialogo (s).
     *  Sem ele, o Facebook (duration vazia, sem inicio)
     *  nao tinha ancora para a janela de fragments e a
     *  via directa recusava o trecho antes do 1o byte. */
    public static void startClip(Context context, String url,
                                 String cookies, boolean audioMp3,
                                 int maxHeight, long clipStartMs,
                                 long clipEndMs,
                                 long knownDuration) {
        startClip(context, url, cookies, audioMp3, maxHeight,
                clipStartMs, clipEndMs, knownDuration, false);
    }

    public static void startClip(Context context, String url,
                                 String cookies, boolean audioMp3,
                                 int maxHeight, long clipStartMs,
                                 long clipEndMs,
                                 long knownDuration,
                                 boolean liveClip) {
        if (cookies == null || cookies.trim().isEmpty()) {
            cookies = CookieHelper.sessionCookies(url);
        }
        Intent intent = new Intent(context, YtDlpService.class);
        intent.putExtra("url", url);
        intent.putExtra("cookies", cookies);
        intent.putExtra("audio", audioMp3);
        intent.putExtra("mp3", audioMp3);
        intent.putExtra("height", maxHeight);
        intent.putExtra("clip_start", clipStartMs);
        intent.putExtra("clip_end", clipEndMs);
        intent.putExtra("known_duration", knownDuration);
        intent.putExtra("live_clip", liveClip);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    /** Videos escolhidos de uma playlist, todos no mesmo formato.
     *  Vao num so pedido: o servico poe-nos na fila. */
    public static void startPlaylist(Context context,
            List<JSONObject> videos, boolean audioOnly, boolean mp3,
            int maxHeight) {
        JSONArray items = new JSONArray();
        for (JSONObject video : videos) {
            JSONArray item = new JSONArray();
            item.put(video.optString("id"));
            item.put(video.optString("title"));
            item.put(video.optLong("duration", 0));
            items.put(item);
        }
        Intent intent = new Intent(context, YtDlpService.class);
        intent.setAction("playlist");
        intent.putExtra("items", items.toString());
        intent.putExtra("audio", audioOnly);
        intent.putExtra("mp3", mp3);
        intent.putExtra("height", maxHeight);
        context.startForegroundService(intent);
    }
}
