package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.utils.Lang;
import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.services.CookieHelper;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.utils.ReportText;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Build;

import com.yausername.youtubedl_android.YoutubeDL;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Relatorio de um download falhado, para «Copiar detalhes» nos
 *  Recentes. O que se passou grava-se no momento da falha, num
 *  ficheiro privado por download: o registo dos Recentes e
 *  reescrito a cada avanco e nao deve carregar com isto. */
public final class ErrorReport {
    /** Nome da copia: tem o link do video, mas o Inicio nao o deve
     *  sugerir. */
    public static final String CLIP_LABEL = "Erro do MultiDownloader";

    private ErrorReport() { }

    public static void save(Context context, DownloadJob job,
                            Exception last) {
        try {
            StringBuilder out = new StringBuilder();
            line(out, Lang.pick("Rede", "Network"), network(context));
            line(out, Lang.pick("Sessão iniciada no site", "Signed in to the site"),
                    CookieHelper.sessionCookies(job.url) != null
                            ? Lang.pick("sim", "yes") : Lang.pick("não", "no"));
            line(out, "yt-dlp",
                    YoutubeDL.getInstance().version(context));
            line(out, Lang.pick("Etapas", "Steps"), job.phases());
            Exception first = job.firstError;
            if (first != null && first != last) {
                error(out, Lang.pick("Primeiro erro", "First error"), first, job.url);
            }
            error(out, Lang.pick("Erro final", "Final error"), last, job.url);
            File file = file(context, job.downloadId);
            File dir = file.getParentFile();
            if (!dir.isDirectory()) dir.mkdirs();
            dropOld(context, dir);
            Files.write(file.toPath(), out.toString()
                    .getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    /** Texto a copiar. Falhas sem ficheiro (app fechada a meio,
     *  versoes antigas) levam so o que os Recentes sabem. */
    public static String read(Context context, JSONObject item) {
        String url = item.optString("url");
        StringBuilder out =
                new StringBuilder(Lang.pick("MultiDownloader: erro de download\n", "MultiDownloader: download error\n"));
        line(out, "App", appVersion(context));
        line(out, Lang.pick("Telemóvel", "Phone"), Build.MANUFACTURER + " " + Build.MODEL
                + ", Android " + Build.VERSION.RELEASE);
        line(out, Lang.pick("Quando", "When"), new SimpleDateFormat("dd/MM/yyyy HH:mm",
                Locale.ROOT).format(new Date(item.optLong(
                        "finished_at", item.optLong("time")))));
        line(out, "Link", ReportText.link(url));
        line(out, Lang.pick("Pedido", "Request"), request(item));
        line(out, Lang.pick("Aviso", "Message"), ReportText.error(
                Lang.show(item.optString("detail")), url));
        try {
            File file = file(context, item.optLong("id"));
            if (file.isFile()) {
                out.append(new String(Files.readAllBytes(
                        file.toPath()), StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        return out.toString().trim();
    }

    private static String request(JSONObject item) {
        String format = item.optBoolean("audio")
                ? item.optBoolean("mp3") ? Lang.pick("áudio MP3", "MP3 audio") : Lang.pick("áudio M4A", "M4A audio")
                : Lang.pick("vídeo ", "video ") + item.optInt("height") + "p";
        long start = item.optLong("clip_start");
        long end = item.optLong("clip_end");
        return end <= start ? format : format + Lang.pick(", trecho ", ", clip ")
                + FormatUtils.clipTimeLabel(start) + "–"
                + FormatUtils.clipTimeLabel(end);
    }

    private static void line(StringBuilder out, String name,
                             String value) {
        if (value == null || value.isEmpty()) return;
        out.append(name).append(": ").append(value).append('\n');
    }

    private static void error(StringBuilder out, String name,
                              Exception e, String url) {
        StringBuilder text = new StringBuilder();
        Throwable cause = e;
        for (int depth = 0; cause != null && depth < 4; depth++) {
            if (depth > 0) text.append(Lang.pick("\ncausa: ", "\ncause: "));
            text.append(cause);
            cause = cause.getCause();
        }
        out.append('\n').append(name).append(":\n")
                .append(ReportText.error(text.toString(), url))
                .append('\n');
    }

    private static String appVersion(Context context) {
        try {
            android.content.pm.PackageInfo info =
                    context.getPackageManager().getPackageInfo(
                            context.getPackageName(), 0);
            return info.versionName + " (" + info.getLongVersionCode()
                    + ")";
        } catch (Exception e) {
            return "";
        }
    }

    private static String network(Context context) {
        ConnectivityManager manager = (ConnectivityManager) context
                .getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkCapabilities now = manager == null ? null
                : manager.getNetworkCapabilities(
                        manager.getActiveNetwork());
        if (now == null) return Lang.pick("sem ligação", "no connection");
        String type = now.hasTransport(
                NetworkCapabilities.TRANSPORT_WIFI) ? "Wi-Fi"
                : now.hasTransport(
                        NetworkCapabilities.TRANSPORT_CELLULAR)
                ? Lang.pick("dados móveis", "mobile data") : Lang.pick("outra", "other");
        return now.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                ? type + Lang.pick(" com VPN", " with VPN") : type;
    }

    /** Relatorios de downloads que ja sairam dos Recentes. */
    private static void dropOld(Context context, File dir) {
        Set<String> kept = new HashSet<>();
        JSONArray list = DownloadStore.read(context);
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null) kept.add(item.optLong("id") + ".txt");
        }
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (!kept.contains(file.getName())) file.delete();
        }
    }

    private static File file(Context context, long id) {
        return new File(new File(context.getFilesDir(),
                "error_reports"), id + ".txt");
    }
}
