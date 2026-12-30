package com.sergio.multidownload.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.yausername.youtubedl_android.YoutubeDLException;
import java.util.Arrays;
import org.junit.Test;

public class YtDlpWarmTest {
    private static String run(String shell, long timeoutMs)
            throws Exception {
        return YtDlpWarm.exchange(
                new ProcessBuilder("sh", "-c", shell).start(),
                Arrays.asList("--cookies", "a b"), timeoutMs);
    }

    @Test public void devolveASaidaDoPedido() throws Exception {
        assertEquals("[\"--cookies\",\"a b\"]\n",
                run("read -r line; echo \"$line\"", 10000));
    }

    @Test public void erroDoYtDlpChegaATodo() throws Exception {
        try {
            run("read -r line; echo 'ERROR: Forbidden' >&2; exit 1",
                    10000);
            fail();
        } catch (YoutubeDLException expected) {
            assertTrue(expected.getMessage().contains("Forbidden"));
        }
    }

    @Test public void processoQueNaoServeUsaAViaNormal()
            throws Exception {
        assertNull(run("read -r line; exit " + YtDlpWarm.UNUSABLE,
                10000));
        assertNull(run("read -r line; kill -9 $$", 10000));
    }

    @Test public void presoNaoFicaParaSempre() throws Exception {
        try {
            run("read -r line; exec sleep 30", 300);
            fail();
        } catch (YoutubeDLException expected) {
            // Terminado ao fim do prazo.
        }
    }
}
