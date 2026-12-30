package com.sergio.multidownload.crash;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;

import com.sergio.multidownload.download.engine.ErrorReport;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.Lang;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.utils.ReportText;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

/** Quando a app fecha por um erro, guarda-o com a hora e todos os
 *  detalhes em MultiDownloader/log/error, um ficheiro por erro.
 *  Sem acesso aos ficheiros do telemovel fica dentro da app e passa
 *  para essa pasta assim que houver acesso. */
public final class CrashLog {
    /** So os mais recentes: um erro repetido nao enche a pasta. */
    private static final int MAX_FILES = 100;

    private static volatile String screen = "";
    private static volatile boolean visible;

    private CrashLog() { }

    /** Uma vez, no arranque da app. */
    public static void install(Application app) {
        Thread.UncaughtExceptionHandler system =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                write(app, System.currentTimeMillis(),
                        crashText(app, thread, error));
            } catch (Throwable ignored) {
                // Nada pode impedir o Android de fechar a app.
            }
            if (system != null) system.uncaughtException(thread, error);
        });
        app.registerActivityLifecycleCallbacks(new Screens());
        Thread reader = new Thread(() -> {
            try {
                movePending(app);
                ExitReasons.save(app);
                dropOld(app);
            } catch (Exception e) {
                Quiet.note(e);
            }
        }, "crash-log");
        reader.setPriority(Thread.MIN_PRIORITY);
        reader.start();
    }

    public static File folder() {
        return new File(StoragePaths.root(), "log/error");
    }

    /** Dentro da app, a espera de acesso aos ficheiros. */
    public static File pendingFolder(Context context) {
        return new File(context.getFilesDir(), "crashes");
    }

    /** Os erros guardados, do mais recente para o mais antigo. */
    public static List<File> files(Context context) {
        List<File> all = new ArrayList<>();
        for (File dir : new File[]{folder(), pendingFolder(context)}) {
            File[] found = dir.listFiles((d, name) ->
                    CrashText.isFileName(name));
            if (found != null) all.addAll(List.of(found));
        }
        // O nome comeca pela data.
        all.sort((a, b) -> b.getName().compareTo(a.getName()));
        return all;
    }

    static synchronized File write(Context context, long time,
                                   String text) throws IOException {
        if (StoragePaths.hasAccess()) {
            try {
                return writeTo(folder(), time, text);
            } catch (IOException e) {
                Quiet.note(e);
            }
        }
        return writeTo(pendingFolder(context), time, text);
    }

    private static File writeTo(File dir, long time, String text)
            throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("mkdirs");
        }
        File file = StoragePaths.uniqueFile(dir,
                CrashText.fileName(time));
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            // O processo morre a seguir.
            out.getFD().sync();
        } catch (IOException e) {
            file.delete();
            throw e;
        }
        return file;
    }

    /** Passa para a pasta partilhada o que ficou dentro da app. */
    public static synchronized void movePending(Context context) {
        if (!StoragePaths.hasAccess()) return;
        File[] waiting = pendingFolder(context).listFiles();
        if (waiting == null || waiting.length == 0) return;
        File dir = folder();
        dir.mkdirs();
        for (File file : waiting) {
            File target = StoragePaths.uniqueFile(dir, file.getName());
            try {
                Files.copy(file.toPath(), target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING);
                file.delete();
            } catch (IOException e) {
                target.delete();
                Quiet.note(e);
            }
        }
    }

    private static void dropOld(Context context) {
        List<File> all = files(context);
        for (int i = MAX_FILES; i < all.size(); i++) {
            all.get(i).delete();
        }
    }

    private static String crashText(Context context, Thread thread,
                                    Throwable error) {
        StringBuilder out = new StringBuilder(Lang.pick(
                "MultiDownloader: a app fechou por um erro\n\n",
                "MultiDownloader: the app closed because of an error\n\n"));
        line(out, Lang.pick("Quando", "When"),
                () -> CrashText.when(System.currentTimeMillis()));
        line(out, Lang.pick("Erro", "Error"), error::toString);
        line(out, Lang.pick("Ecrã", "Screen"), CrashLog::where);
        line(out, "App", () -> ErrorReport.appVersion(context));
        line(out, Lang.pick("Aberta há", "Open for"), () ->
                (SystemClock.elapsedRealtime()
                        - Process.getStartElapsedRealtime()) / 1000 + " s");
        line(out, "Thread", () -> thread.getName()
                + ", PID " + Process.myPid());
        phone(out, context);
        line(out, Lang.pick("Memória da app", "App memory"), () -> {
            Runtime now = Runtime.getRuntime();
            return size(now.totalMemory() - now.freeMemory())
                    + Lang.pick(" de ", " of ") + size(now.maxMemory());
        });
        line(out, Lang.pick("Memória livre no telemóvel",
                "Free phone memory"), () -> {
            ActivityManager.MemoryInfo info =
                    new ActivityManager.MemoryInfo();
            context.getSystemService(ActivityManager.class)
                    .getMemoryInfo(info);
            return size(info.availMem) + Lang.pick(" de ", " of ")
                    + size(info.totalMem);
        });
        line(out, Lang.pick("Espaço livre", "Free space"), () ->
                size(context.getFilesDir().getUsableSpace()));
        line(out, Lang.pick("Rede", "Network"),
                () -> ErrorReport.network(context));
        out.append('\n').append(CrashText.stack(error));
        return ReportText.clean(out.toString(), null) + "\n";
    }

    static void phone(StringBuilder out, Context context) {
        line(out, Lang.pick("Telemóvel", "Phone"), () ->
                Build.MANUFACTURER + " " + Build.MODEL + ", Android "
                        + Build.VERSION.RELEASE + " (API "
                        + Build.VERSION.SDK_INT + "), " + Build.DISPLAY);
        line(out, Lang.pick("Idioma", "Language"), () -> context
                .getResources().getConfiguration().getLocales()
                .toLanguageTags());
        line(out, Lang.pick("Acesso aos ficheiros", "File access"),
                () -> StoragePaths.hasAccess() ? Lang.pick("sim", "yes")
                        : Lang.pick("não", "no"));
    }

    /** Um dado que falhe nao pode levar o resto do relatorio. */
    static void line(StringBuilder out, String name,
                     Callable<String> value) {
        String text;
        try {
            text = value.call();
        } catch (Throwable e) {
            text = "? (" + e.getClass().getSimpleName() + ")";
        }
        if (text == null || text.isEmpty()) return;
        out.append(name).append(": ").append(text).append('\n');
    }

    static String size(long bytes) {
        return FormatUtils.formatSize(bytes);
    }

    private static String where() {
        if (screen.isEmpty()) {
            return Lang.pick("nenhum (segundo plano)", "none (background)");
        }
        return visible ? screen : screen + Lang.pick(
                " (em segundo plano)", " (in the background)");
    }

    /** Sabe que ecra estava aberto. Fica tambem no Android, que o
     *  devolve se a app fechar sem poder escrever nada. */
    private static final class Screens
            implements Application.ActivityLifecycleCallbacks {
        private void note(Activity activity, boolean shown) {
            screen = activity.getClass().getSimpleName();
            visible = shown;
            try {
                String text = where() + " · "
                        + ErrorReport.appVersion(activity);
                byte[] state = text.getBytes(StandardCharsets.UTF_8);
                // O Android recusa mais de 128 bytes.
                if (state.length <= 128) {
                    activity.getSystemService(ActivityManager.class)
                            .setProcessStateSummary(state);
                }
            } catch (RuntimeException e) {
                Quiet.note(e);
            }
        }

        @Override public void onActivityResumed(Activity activity) {
            note(activity, true);
        }

        @Override public void onActivityStopped(Activity activity) {
            // Ao trocar de ecra, o novo ja esta a frente.
            if (activity.getClass().getSimpleName().equals(screen)) {
                note(activity, false);
            }
        }

        @Override public void onActivityCreated(Activity activity,
                                                Bundle state) {
            // Um erro a abrir o ecra acontece antes de ele aparecer.
            screen = activity.getClass().getSimpleName();
            visible = true;
        }

        @Override public void onActivityStarted(Activity activity) { }
        @Override public void onActivityPaused(Activity activity) { }
        @Override public void onActivitySaveInstanceState(
                Activity activity, Bundle state) { }
        @Override public void onActivityDestroyed(Activity activity) { }
    }
}
