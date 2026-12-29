package com.sergio.multidownload.download.fetch;

import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.engine.StoragePaths;

import com.sergio.multidownload.utils.FileUtils;

import com.sergio.multidownload.utils.FormatUtils;

import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.webkit.CookieManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Resolve links diretos e páginas públicas com vídeo exposto. */
public final class LinkResolver {
    public interface StatusListener {
        void onStatus(String text);
        void onProgress(int percent);
    }

    private static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36";
    private static final Pattern URL_PATTERN =
            Pattern.compile("https?://[^\\s<>\"']+", Pattern.CASE_INSENSITIVE);
    private static final Pattern MEDIA_URL_PATTERN = Pattern.compile(
            "https?://[^\\s<>\"'\\\\]+\\.(?:mp4|webm|mov|m4v|3gp)(?:\\?[^\\s<>\"'\\\\]*)?",
            Pattern.CASE_INSENSITIVE);

    private final Context context;
    private final StatusListener status;

    public LinkResolver(Context context, StatusListener status) {
        this.context = context;
        this.status = status;
    }

    public static class ResolvedVideo {
        public final String mediaUrl;
        public final String title;
        public final String referer;

        ResolvedVideo(String mediaUrl, String title, String referer) {
            this.mediaUrl = mediaUrl;
            this.title = title;
            this.referer = referer;
        }
    }

    /** Resolve um link de página para um URL direto de vídeo, quando exposto. */
    public ResolvedVideo resolve(String url) throws IOException {
        if (isDirectMedia(url)) {
            return new ResolvedVideo(url, fileNameFromUrl(url), null);
        }

        List<String> candidates = new ArrayList<>();
        candidates.add(url);
        String host = hostOf(url);
        if (hostIs(host, "facebook.com") || hostIs(host, "fb.watch")) {
            // Versões que, em páginas públicas, por vezes expõem metadados do vídeo.
            candidates.add(url.replace("www.facebook.com", "m.facebook.com"));
            candidates.add("https://www.facebook.com/plugins/video.php?href="
                    + Uri.encode(url) + "&show_text=false");
        }

        IOException lastError = null;
        for (String candidate : new LinkedHashSet<>(candidates)) {
            try {
                Page page = fetchPage(candidate);
                String media = findMediaUrl(page.html, page.finalUrl);
                if (media != null) {
                    String title = firstNonEmpty(
                            metaContent(page.html, "og:title"),
                            metaContent(page.html, "twitter:title"),
                            "video-" + platformName(url).toLowerCase(Locale.ROOT));
                    return new ResolvedVideo(media, cleanTitle(title), page.finalUrl);
                }
            } catch (IOException e) {
                lastError = e;
            }
        }
        if (lastError != null && candidates.size() == 1) throw lastError;
        throw new IOException("NO_PUBLIC_MEDIA");
    }

    public static class Page {
        final String html;
        final String finalUrl;

        Page(String html, String finalUrl) {
            this.html = html;
            this.finalUrl = finalUrl;
        }
    }

    public Page fetchPage(String url) throws IOException {
        HttpURLConnection connection = open(url, null);
        int code = connection.getResponseCode();
        if (code < 200 || code >= 400) {
            throw new IOException("HTTP " + code + " ao abrir a página.");
        }
        String contentType = connection.getContentType();
        if (contentType != null && contentType.startsWith("video/")) {
            // O link já aponta para o ficheiro, mesmo sem extensão.
            return new Page("<meta property=\"og:video\" content=\"" + url + "\">", url);
        }
        StringBuilder html = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                connection.getInputStream(), StandardCharsets.UTF_8))) {
            char[] buffer = new char[8192];
            int read;
            while ((read = reader.read(buffer)) != -1 && html.length() < 2_500_000) {
                html.append(buffer, 0, read);
            }
        } finally {
            connection.disconnect();
        }
        return new Page(html.toString(), connection.getURL().toString());
    }

    public String findMediaUrl(String html, String baseUrl) {
        String[] metaKeys = {
                "og:video:secure_url", "og:video:url", "og:video",
                "twitter:player:stream", "twitter:player"
        };
        for (String key : metaKeys) {
            String value = metaContent(html, key);
            if (value != null && (isDirectMedia(value) || value.contains(".mp4"))) {
                return absoluteUrl(baseUrl, unescape(value));
            }
        }
        // Dados embebidos (ex.: página pública do Facebook): preferir HD.
        String[] embeddedKeys = {
                "playable_url_quality_hd", "browser_native_hd_url", "hd_src",
                "playable_url", "browser_native_sd_url", "sd_src"
        };
        for (String key : embeddedKeys) {
            Matcher embedded = Pattern.compile(
                    "\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]+)\"",
                    Pattern.CASE_INSENSITIVE).matcher(html);
            while (embedded.find()) {
                String value = unescape(embedded.group(1));
                if (value != null && value.startsWith("http")) {
                    return absoluteUrl(baseUrl, value);
                }
            }
        }
        // JSON-LD / dados embebidos: "contentUrl":"https://...mp4"
        Matcher json = Pattern.compile(
                "\"contentUrl\"\\s*:\\s*\"([^\"]+)\"", Pattern.CASE_INSENSITIVE).matcher(html);
        while (json.find()) {
            String value = unescape(json.group(1));
            if (isDirectMedia(value)) return absoluteUrl(baseUrl, value);
        }
        // <video src="..."> ou <source src="...">
        Matcher tag = Pattern.compile(
                "<(?:video|source)[^>]+src\\s*=\\s*[\"']([^\"']+)[\"']",
                Pattern.CASE_INSENSITIVE).matcher(html);
        while (tag.find()) {
            String value = unescape(tag.group(1));
            if (isDirectMedia(value)) return absoluteUrl(baseUrl, value);
        }
        // Último recurso: qualquer URL .mp4/.webm presente na página pública.
        Matcher media = MEDIA_URL_PATTERN.matcher(unescape(html));
        String best = null;
        while (media.find()) {
            String value = media.group();
            if (best == null || value.length() > best.length()) best = value;
        }
        return best == null ? null : absoluteUrl(baseUrl, best);
    }

    public String metaContent(String html, String key) {
        Pattern[] patterns = {
                Pattern.compile("<meta[^>]+(?:property|name)\\s*=\\s*[\"']"
                        + Pattern.quote(key) + "[\"'][^>]+content\\s*=\\s*[\"']([^\"']*)[\"']",
                        Pattern.CASE_INSENSITIVE),
                Pattern.compile("<meta[^>]+content\\s*=\\s*[\"']([^\"']*)[\"'][^>]+"
                        + "(?:property|name)\\s*=\\s*[\"']" + Pattern.quote(key) + "[\"']",
                        Pattern.CASE_INSENSITIVE)
        };
        for (Pattern pattern : patterns) {
            Matcher matcher = pattern.matcher(html);
            if (matcher.find()) return unescape(matcher.group(1)).trim();
        }
        return null;
    }

    public String downloadToGallery(ResolvedVideo video) throws IOException {
        HttpURLConnection connection = open(video.mediaUrl, video.referer);
        // Muitos CDN (Google Video incluído) só servem o ficheiro completo
        // com um pedido Range; sem ele devolvem um segmento ou um erro.
        connection.setRequestProperty("Range", "bytes=0-");
        int code = connection.getResponseCode();
        if (code < 200 || code >= 400) {
            throw new IOException("HTTP " + code + " ao descarregar o vídeo.");
        }
        String contentType = connection.getContentType();
        if (contentType != null) {
            String type = contentType.toLowerCase(Locale.ROOT);
            if (type.startsWith("text/") || type.contains("html") || type.contains("json")) {
                connection.disconnect();
                throw new IOException("NOT_VIDEO");
            }
        }
        String extension = FileUtils.videoExtension(video.mediaUrl, contentType);
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
        String fileName = FileUtils.sanitizeVideoName(video.title, 0) + "-" + stamp + "." + extension;
        long total = connection.getContentLengthLong();
        String contentRange = connection.getHeaderField("Content-Range");
        if (contentRange != null && contentRange.contains("/")) {
            try {
                total = Long.parseLong(contentRange
                        .substring(contentRange.lastIndexOf('/') + 1).trim());
            } catch (NumberFormatException ignored) {
                // mantém o total anterior
            }
        }
        // O parâmetro clen do Google Video diz o tamanho completo esperado.
        Matcher clen = Pattern.compile("[?&]clen=(\\d+)").matcher(video.mediaUrl);
        if (clen.find()) {
            try {
                total = Math.max(total, Long.parseLong(clen.group(1)));
            } catch (NumberFormatException ignored) {
                // mantém o total anterior
            }
        }

        // Temporario em MultiDownloader/.private/temp; so no
        // fim, validado, e que renomeia para o destino final
        // /storage/emulated/0/MultiDownloader/vídeo + scan.
        File dir = StoragePaths.ensure(StoragePaths.videoDir());
        File tmpDir = StoragePaths.ensurePrivateSubdir(
                StoragePaths.tempDir());
        File destFile = StoragePaths.uniqueFile(tmpDir,
                "." + fileName + ".part");
        String finalName = StoragePaths.uniqueFile(dir,
                fileName).getName();
        fileName = finalName;
        Uri itemUri = null;
        File fallbackFile = destFile;

        long downloaded = 0;
        byte[] head = new byte[16];
        int headLength = 0;
        // Input primeiro, output depois, ambos fechados pelo
        // try-with-resources antes de scan/move/apagar.
        try (InputStream input = connection.getInputStream();
             OutputStream out = new FileOutputStream(destFile)) {
            byte[] buffer = new byte[64 * 1024];
            int lastPercent = -1;
            boolean firstChunk = true;
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (firstChunk) {
                    firstChunk = false;
                    // Uma página de login/erro em HTML não é um vídeo.
                    int i = 0;
                    while (i < read && (buffer[i] == ' ' || buffer[i] == '\n'
                            || buffer[i] == '\r' || buffer[i] == '\t')) i++;
                    if (i < read && (buffer[i] == '<' || buffer[i] == '{')) {
                        throw new IOException("NOT_VIDEO");
                    }
                }
                if (headLength < head.length) {
                    int copy = Math.min(read, head.length - headLength);
                    System.arraycopy(buffer, 0, head, headLength, copy);
                    headLength += copy;
                }
                out.write(buffer, 0, read);
                downloaded += read;
                if (total > 0) {
                    int percent = (int) Math.min(100, downloaded * 100 / total);
                    if (percent != lastPercent) {
                        lastPercent = percent;
                        status.onProgress(percent);
                        status.onStatus(context.getString(
                                R.string.home_downloading, video.title)
                                + " (" + percent + "% \u00b7 "
                                + FormatUtils.formatSize(
                                        Math.min(downloaded, total))
                                + " / " + FormatUtils.formatSize(total)
                                + ")");
                    }
                } else if (downloaded / 1000000 != lastPercent) {
                    // Sem total exacto: so os dados ja carregados.
                    lastPercent = (int) (downloaded / 1000000);
                    status.onStatus(context.getString(
                                R.string.home_downloading, video.title)
                            + " (" + FormatUtils.formatSize(downloaded)
                            + ")");
                }
            }
            if (downloaded == 0) throw new IOException("O servidor devolveu um ficheiro vazio.");
            // Um segmento ou erro disfarçado não pode passar por vídeo:
            // exige tamanho plausível, completo e com assinatura MP4/WebM.
            if (downloaded < 50_000) {
                throw new IOException("Ficheiro demasiado pequeno ("
                        + downloaded + " bytes); provavelmente um segmento.");
            }
            if (total > 0 && downloaded < total * 0.95) {
                throw new IOException("Download incompleto: " + downloaded
                        + " de " + total + " bytes.");
            }
            if ("mp4".equals(extension) || "m4v".equals(extension)
                    || "mov".equals(extension)) {
                boolean ftyp = headLength >= 8
                        && head[4] == 'f' && head[5] == 't'
                        && head[6] == 'y' && head[7] == 'p';
                if (!ftyp) {
                    throw new IOException("O ficheiro recebido não é um MP4 válido.");
                }
            }
        } catch (IOException e) {
            if (itemUri != null) context.getContentResolver().delete(itemUri, null, null);
            if (fallbackFile != null) fallbackFile.delete();
            throw e;
        } finally {
            connection.disconnect();
        }

        if (!hasPlayableDuration(Uri.fromFile(destFile))) {
            destFile.delete();
            throw new IOException("O vídeo guardado não tinha duração "
                    + "válida e foi removido.");
        }
        File finalFile = StoragePaths.uniqueFile(dir, finalName);
        if (!destFile.renameTo(finalFile)) {
            // Mesmo sistema de ficheiros: rename deve dar; se
            // nao der, copiar e apagar o temporario.
            try {
                finalFile = StoragePaths.copyToRoot(context,
                        destFile, dir, finalName,
                        mimeFor(extension));
            } finally {
                destFile.delete();
            }
            return finalFile.getName() + " ("
                    + FormatUtils.formatSize(downloaded) + ")";
        }
        StoragePaths.scan(context, finalFile, mimeFor(extension));
        fileName = finalFile.getName();
        return fileName + " (" + FormatUtils.formatSize(downloaded)
                + ")";
    }

    public boolean hasPlayableDuration(Uri uri) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, uri);
            String duration = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION);
            return duration != null && Long.parseLong(duration) > 0;
        } catch (Exception e) {
            return false;
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
                // nada a fazer
                Quiet.note(ignored);
            }
        }
    }

    public HttpURLConnection open(String url, String referer) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(20_000);
        connection.setReadTimeout(60_000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", USER_AGENT);
        connection.setRequestProperty("Accept-Language", "pt-PT,pt;q=0.9,en;q=0.7");
        if (referer != null) connection.setRequestProperty("Referer", referer);
        try {
            String cookie = url.startsWith("https://")
                    ? CookieManager.getInstance().getCookie(url) : null;
            if (cookie != null && !cookie.isEmpty()) {
                connection.setRequestProperty("Cookie", cookie);
            }
        } catch (Exception ignored) {
            // Sem cookies, o pedido segue na mesma.
            Quiet.note(ignored);
        }
        return connection;
    }

    // -------------------------------------------------------------- Helpers



    public static String extractUrl(String text) {
        if (text == null) return null;
        Matcher matcher = URL_PATTERN.matcher(text.trim());
        if (!matcher.find()) return null;
        String url = matcher.group();
        while (url.endsWith(".") || url.endsWith(",") || url.endsWith(")")
                || url.endsWith("]") || url.endsWith("!") || url.endsWith("?")) {
            // Mantém '?' de query strings reais; só remove pontuação final solta.
            if (url.endsWith("?") && url.contains("=")) break;
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    public static boolean isDirectMedia(String url) {
        if (url == null) return false;
        String path = url.split("[?#]")[0].toLowerCase(Locale.ROOT);
        return path.endsWith(".mp4") || path.endsWith(".webm") || path.endsWith(".mov")
                || path.endsWith(".m4v") || path.endsWith(".3gp");
    }

    // Dominio exacto ou subdominio: contains() aceitava
    // "facebook.com.evil.example" como Facebook.
    public static boolean hostIs(String host, String domain) {
        return host.equals(domain) || host.endsWith("." + domain);
    }

    public static String platformName(String url) {
        String host = hostOf(url);
        if (hostIs(host, "facebook.com") || hostIs(host, "fb.watch")
                || hostIs(host, "fb.com")) return "Facebook";
        if (hostIs(host, "instagram.com")) return "Instagram";
        if (hostIs(host, "tiktok.com")) return "TikTok";
        if (hostIs(host, "youtube.com") || hostIs(host, "youtu.be")) return "YouTube";
        if (hostIs(host, "twitter.com") || hostIs(host, "x.com")) return "X";
        if (hostIs(host, "vimeo.com")) return "Vimeo";
        if (hostIs(host, "dailymotion.com")) return "Dailymotion";
        if (hostIs(host, "twitch.tv")) return "Twitch";
        return host.isEmpty() ? "link" : host;
    }

    public static String hostOf(String url) {
        try {
            String host = new URI(url).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return "";
        }
    }

    public static String absoluteUrl(String base, String value) {
        try {
            return new URI(base).resolve(value).toString();
        } catch (Exception e) {
            return value;
        }
    }

    public static String unescape(String value) {
        if (value == null) return null;
        String result = value.replace("\\/", "/")
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'");
        Matcher unicode = Pattern.compile("\\\\u([0-9a-fA-F]{4})").matcher(result);
        StringBuffer decoded = new StringBuffer();
        while (unicode.find()) {
            char c = (char) Integer.parseInt(unicode.group(1), 16);
            unicode.appendReplacement(decoded, Matcher.quoteReplacement(String.valueOf(c)));
        }
        unicode.appendTail(decoded);
        return decoded.toString();
    }

    public static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) return value.trim();
        }
        return "video";
    }

    public static String cleanTitle(String title) {
        String cleaned = title.replaceAll("\\s+", " ").trim();
        return cleaned.length() > 70 ? cleaned.substring(0, 70).trim() : cleaned;
    }


    public static String fileNameFromUrl(String url) {
        String path = url.split("[?#]")[0];
        int slash = path.lastIndexOf('/');
        String name = slash >= 0 ? path.substring(slash + 1) : path;
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        return name.isEmpty() ? "video" : name;
    }


    public static String mimeFor(String extension) {
        switch (extension) {
            case "webm": return "video/webm";
            case "mov": return "video/quicktime";
            case "3gp": return "video/3gpp";
            default: return "video/mp4";
        }
    }
}
