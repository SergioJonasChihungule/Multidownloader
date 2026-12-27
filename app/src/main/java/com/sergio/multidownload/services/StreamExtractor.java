package com.sergio.multidownload.services;


/** URL de stream de audio via yt-dlp. Extraido de
 *  MusicController sem mudar comportamento. */
public final class StreamExtractor {

    private StreamExtractor() { }

    // URL de stream: cliente visionos primeiro (sem o desafio JS
    // de 10-16 s do cliente por omissao, que o prefetch de 10
    // musicas pagava 10 vezes a competir com os downloads); se
    // falhar, cliente por omissao como antes.
    public static String extractStream(
            android.content.Context context, String url, String processId,
                                 boolean noCheckFormats)
            throws Exception {
        YtDlpRuntime.ensureInit(context);
        try {
            return extractStreamWith(url, processId, noCheckFormats,
                    true);
        } catch (Exception fastFailed) {
            return extractStreamWith(url, processId, noCheckFormats,
                    false);
        }
    }

    private static String extractStreamWith(String url, String processId,
                                     boolean noCheckFormats,
                                     boolean fast) throws Exception {
        com.yausername.youtubedl_android.YoutubeDLRequest request =
                new com.yausername.youtubedl_android
                        .YoutubeDLRequest(url);
        request.addOption("-f", "ba[ext=m4a]/ba/b");
        request.addOption("-g");
        request.addOption("--no-playlist");
        request.addOption("--no-warnings");
        if (noCheckFormats) request.addOption("--no-check-formats");
        if (fast) {
            request.addOption("--extractor-args",
                    "youtube:player_client=visionos");
        }
        return com.yausername.youtubedl_android.YoutubeDL
                .getInstance().execute(request, processId, null)
                .getOut().trim().split("\n")[0];
    }
}
