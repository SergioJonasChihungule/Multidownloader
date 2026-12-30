package com.sergio.multidownload.crash;

import android.app.ActivityManager;
import android.app.ActivityManager.RunningAppProcessInfo;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;

import com.sergio.multidownload.utils.Lang;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.utils.ReportText;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** Fechos em que a app nao pode escrever nada (bloqueou, erro num
 *  motor nativo, falta de memoria): o Android guarda o motivo e a
 *  app le-o no arranque seguinte. */
final class ExitReasons {
    private static final String LAST = "last_exit";
    private static final int MAX_TRACE = 1024 * 1024;
    private ExitReasons() { }

    static void save(Context context) throws IOException {
        SharedPreferences settings = context.getSharedPreferences(
                "crash_log", Context.MODE_PRIVATE);
        long last = settings.getLong(LAST, -1);
        if (last < 0) {
            // Primeira vez: o que ja la vai e de versoes antigas.
            settings.edit().putLong(LAST, System.currentTimeMillis())
                    .apply();
            return;
        }
        List<ApplicationExitInfo> exits = context
                .getSystemService(ActivityManager.class)
                .getHistoricalProcessExitReasons(
                        context.getPackageName(), 0, 0);
        // Vem do mais recente para o mais antigo.
        for (int i = exits.size() - 1; i >= 0; i--) {
            ApplicationExitInfo exit = exits.get(i);
            if (exit.getTimestamp() <= last) continue;
            if (context.getPackageName().equals(exit.getProcessName())
                    && isError(exit.getReason(), exit.getImportance())
                    && !(exit.getReason()
                            == ApplicationExitInfo.REASON_CRASH
                            && isSaved(context, exit.getPid()))) {
                CrashLog.write(context, exit.getTimestamp(),
                        text(context, exit));
            }
            settings.edit().putLong(LAST, exit.getTimestamp()).apply();
        }
    }

    /** O Android fecha apps em segundo plano para poupar memoria: so
     *  e um erro se a app estava a vista ou a trabalhar. */
    static boolean isError(int reason, int importance) {
        switch (reason) {
            case ApplicationExitInfo.REASON_CRASH:
            case ApplicationExitInfo.REASON_CRASH_NATIVE:
            case ApplicationExitInfo.REASON_ANR:
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE:
                return true;
            case ApplicationExitInfo.REASON_LOW_MEMORY:
            case ApplicationExitInfo.REASON_SIGNALED:
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE:
                return importance <= RunningAppProcessInfo
                        .IMPORTANCE_FOREGROUND_SERVICE;
            default:
                return false;
        }
    }

    /** A app ja o escreveu no momento? O Android so regista o fecho
     *  depois de se fechar o aviso dele, por isso vale o PID. */
    private static boolean isSaved(Context context, int pid)
            throws IOException {
        for (File file : CrashLog.files(context)) {
            try (InputStream in = Files.newInputStream(file.toPath())) {
                if (new String(in.readNBytes(4096),
                        StandardCharsets.UTF_8)
                        .contains(", PID " + pid + "\n")) return true;
            }
        }
        return false;
    }

    private static String name(int reason) {
        switch (reason) {
            case ApplicationExitInfo.REASON_CRASH:
                return Lang.pick("erro na app", "app error");
            case ApplicationExitInfo.REASON_CRASH_NATIVE:
                return Lang.pick("erro num motor nativo", "native crash");
            case ApplicationExitInfo.REASON_ANR:
                return Lang.pick("a app deixou de responder",
                        "the app stopped responding");
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE:
                return Lang.pick("a app não conseguiu arrancar",
                        "the app failed to start");
            case ApplicationExitInfo.REASON_LOW_MEMORY:
                return Lang.pick("falta de memória no telemóvel",
                        "the phone ran out of memory");
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE:
                return Lang.pick("gastava demasiados recursos",
                        "used too many resources");
            default:
                return Lang.pick("fechada pelo sistema",
                        "closed by the system");
        }
    }

    private static String text(Context context, ApplicationExitInfo exit) {
        StringBuilder out = new StringBuilder(Lang.pick(
                "MultiDownloader: a app fechou sozinha\n\n",
                "MultiDownloader: the app closed on its own\n\n"));
        CrashLog.line(out, Lang.pick("Quando", "When"),
                () -> CrashText.when(exit.getTimestamp()));
        CrashLog.line(out, Lang.pick("Motivo", "Reason"), () ->
                name(exit.getReason()) + " (" + exit.getReason()
                        + ", " + exit.getStatus() + ")");
        CrashLog.line(out, Lang.pick("Descrição", "Description"),
                exit::getDescription);
        CrashLog.line(out, Lang.pick("Ecrã e versão", "Screen and version"),
                () -> exit.getProcessStateSummary() == null ? ""
                        : new String(exit.getProcessStateSummary(),
                                StandardCharsets.UTF_8));
        CrashLog.line(out, "PID", () -> exit.getPid()
                + Lang.pick(", importância ", ", importance ")
                + exit.getImportance());
        CrashLog.line(out, Lang.pick("Memória da app", "App memory"), () ->
                exit.getRss() <= 0 ? ""
                        : CrashLog.size(exit.getRss() * 1024));
        CrashLog.phone(out, context);
        String trace = trace(exit);
        if (!trace.isEmpty()) out.append('\n').append(trace);
        return ReportText.clean(out.toString(), null) + "\n";
    }

    private static String trace(ApplicationExitInfo exit) {
        try (InputStream in = exit.getTraceInputStream()) {
            if (in == null) return "";
            boolean isNative = exit.getReason()
                    == ApplicationExitInfo.REASON_CRASH_NATIVE;
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[16 * 1024];
            int read;
            // O registo nativo cortado a meio nao se le.
            while ((isNative || data.size() < MAX_TRACE)
                    && (read = in.read(buffer)) != -1) {
                data.write(buffer, 0, read);
            }
            return isNative ? Tombstone.text(data.toByteArray())
                    : new String(data.toByteArray(),
                            StandardCharsets.UTF_8);
        } catch (Exception e) {
            Quiet.note(e);
            return "";
        }
    }
}
