package com.sergio.multidownload.cleanup;

import java.io.File;

/** Cache da propria app: quase toda do navegador interno. */
public final class AppCache {
    private static final long HOUR = 60L * 60 * 1000;
    private static final String BROWSER = "WebView";

    private AppCache() { }

    public static long size(File cache, long now) {
        // A do navegador conta toda: esvazia-se de uma vez.
        return visit(cache, now, true, false)
                + visit(new File(cache, BROWSER), Long.MAX_VALUE,
                        false, false);
    }

    /** Tudo menos a do navegador, que esta em uso: essa esvazia-se
     *  com WebView.clearCache. */
    public static void clear(File cache, long now) {
        visit(cache, now, true, true);
    }

    private static long visit(File folder, long now, boolean top,
                              boolean delete) {
        File[] files = folder.listFiles();
        if (files == null) return 0;
        long total = 0;
        for (File file : files) {
            if (top && isInUse(file.getName())) continue;
            if (file.isDirectory()) {
                total += visit(file, now, false, delete);
            } else if (now - file.lastModified() > HOUR) {
                long size = file.length();
                if (!delete || file.delete()) total += size;
            }
        }
        return total;
    }

    /** Sessoes dos downloads na fila, legenda a mostrar e videos do
     *  Cofre abertos: quem os cria e que os apaga. */
    private static boolean isInUse(String name) {
        return name.equals(BROWSER) || name.equals("vault_temp")
                || name.equals("legenda")
                || name.startsWith("cookies-")
                || name.startsWith("vd-");
    }
}
