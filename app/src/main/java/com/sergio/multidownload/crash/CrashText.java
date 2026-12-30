package com.sergio.multidownload.crash;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Pattern;

/** Nome, hora e pilha de cada erro guardado. */
public final class CrashText {
    private static final Pattern NAME = Pattern.compile(
            "erro_\\d{4}-\\d\\d-\\d\\d_\\d\\d-\\d\\d-\\d\\d"
                    + "(?: \\(\\d+\\))?\\.txt");

    private CrashText() { }

    static String fileName(long time) {
        return "erro_" + format("yyyy-MM-dd_HH-mm-ss", time) + ".txt";
    }

    static boolean isFileName(String name) {
        return NAME.matcher(name).matches();
    }

    /** Hora do telemovel, com o fuso. */
    static String when(long time) {
        return format("dd/MM/yyyy HH:mm:ss.SSS (zzz)", time);
    }

    /** «30/12/2026 02:24:28», a partir do nome do ficheiro. */
    public static String label(String name) {
        return name.substring(13, 15) + "/" + name.substring(10, 12)
                + "/" + name.substring(5, 9) + " "
                + name.substring(16, 24).replace('-', ':');
    }

    /** Pilha completa, com todas as causas. */
    static String stack(Throwable error) {
        StringWriter out = new StringWriter();
        error.printStackTrace(new PrintWriter(out, true));
        return out.toString();
    }

    private static String format(String pattern, long time) {
        return new SimpleDateFormat(pattern, Locale.ROOT)
                .format(new Date(time));
    }
}
