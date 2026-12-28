package com.sergio.multidownload.download.engine;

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
            line(out, "Rede", network(context));
            line(out, "Sessão iniciada no site",
                    CookieHelper.sessionCookies(job.url) != null
                            ? "sim" : "não");
            line(out, "yt-dlp",
                    YoutubeDL.getInstance().version(context));
            line(out, "Etapas", job.phases());
            Exception first = job.firstError;
            if (first != null && first != last) {
                error(out, "Primeiro erro", first, job.url);
            }
            error(out, "Erro final", last, job.url);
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
                new StringBuilder("MultiDownloader: erro de download\n");
        line(out, "App", appVersion(context));
        line(out, "Telemóvel", Build.MANUFACTURER + " " + Build.MODEL
                + ", Android " + Build.VERSION.RELEASE);
        line(out, "Quando", new SimpleDateFormat("dd/MM/yyyy HH:mm",
                Locale.ROOT).format(new Date(item.optLong(
                        "finished_at", item.optLong("time")))));
        line(out, "Link", ReportText.link(url));
        line(out, "Pedido", request(item));
        line(out, "Aviso", ReportText.error(
                item.optString("detail"), url));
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
                ? item.optBoolean("mp3") ? "áudio MP3" : "áudio M4A"
                : "vídeo " + item.optInt("height") + "p";
        long start = item.optLong("clip_start");
        long end = item.optLong("clip_end");
        return end <= start ? format : format + ", trecho "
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
            if (depth > 0) text.append("\ncausa: ");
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
        if (now == null) return "sem ligação";
        String type = now.hasTransport(
                NetworkCapabilities.TRANSPORT_WIFI) ? "Wi-Fi"
                : now.hasTransport(
                        NetworkCapabilities.TRANSPORT_CELLULAR)
                ? "dados móveis" : "outra";
        return now.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                ? type + " com VPN" : type;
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
