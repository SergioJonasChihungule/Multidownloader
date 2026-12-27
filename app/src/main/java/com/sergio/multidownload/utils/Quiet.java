package com.sergio.multidownload.utils;

import java.util.concurrent.ConcurrentHashMap;

/** Falhas toleradas de proposito: a app segue em frente, mas
 *  ficam no logcat (tag MultiDownloader) em vez de sumirem.
 *  So a classe do erro e o sitio, nunca a mensagem: pode
 *  trazer URLs assinados, cookies ou nomes de ficheiros. */
public final class Quiet {
    private static final long REPEAT_MS = 30_000;
    private static final String APP = "com.sergio.multidownload.";
    private static final ConcurrentHashMap<String, Long> LAST =
            new ConcurrentHashMap<>();

    private Quiet() { }

    public static void note(Throwable error) {
        if (error == null) return;
        String text = describe(error);
        // Ciclos de progresso repetem o mesmo erro varias vezes
        // por segundo: um registo por sitio a cada 30 s chega.
        long now = System.currentTimeMillis();
        Long last = LAST.get(text);
        if (last != null && now - last < REPEAT_MS) return;
        LAST.put(text, now);
        android.util.Log.w("MultiDownloader", text);
    }

    static String describe(Throwable error) {
        String where = "?";
        for (StackTraceElement frame : error.getStackTrace()) {
            String name = frame.getClassName();
            if (name.startsWith(APP)) {
                where = name.substring(name.lastIndexOf('.') + 1)
                        + "." + frame.getMethodName()
                        + ":" + frame.getLineNumber();
                break;
            }
        }
        return "tolerado em " + where + ": "
                + error.getClass().getSimpleName();
    }
}
