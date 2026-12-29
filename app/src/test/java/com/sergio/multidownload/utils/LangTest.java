package com.sergio.multidownload.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class LangTest {

    @After
    public void backToPortuguese() { Lang.setEnglish(false); }

    private static String english(String stored) {
        Lang.setEnglish(true);
        return Lang.show(stored);
    }

    @Test
    public void portugueseStaysAsStored() {
        String stored = "A descarregar... 45% · 45,20 MB / 96,76 MB";
        assertEquals(stored, Lang.show(stored));
        assertEquals("Vídeo · 7,45 MB · 3:59",
                Lang.show("Vídeo · 7.45 MB · 3:59"));
    }

    @Test
    public void statesInEnglish() {
        assertEquals("Downloading... 45% · 45.20 MB / 96.76 MB"
                        + " · 0.91 MB/s · ~1min 20s left",
                english("A descarregar... 45% · 45,20 MB / 96,76 MB"
                        + " · 0,91 MB/s · faltam ~1min 20s"));
        assertEquals("Paused · Waiting for Wi-Fi... 12%",
                english("Pausado · Aguardando pela ligação Wi-Fi... 12%"));
        assertEquals("Paused... 12% · 4.00 MB",
                english("Pausado... 12% · 4,00 MB"));
        assertEquals("Preparing: connecting to the segments · 5s",
                english("A preparar: a ligar aos segmentos · 5s"));
        assertEquals("Audio · clip 0-10–0-25 · getting size... · 0:15",
                english("Áudio · trecho 0-10–0-25"
                        + " · a obter tamanho... · 0:15"));
        assertEquals("Trying without cookies...",
                english("A tentar sem cookies..."));
        assertEquals("Pending", english("Pendente"));
    }

    @Test
    public void pathsAreNotTranslated() {
        assertEquals("Couldn't save the file to "
                        + "/storage/emulated/0/MultiDownloader/vídeo. "
                        + "Check the free space and try again.",
                english("Não consegui guardar o ficheiro em "
                        + "/storage/emulated/0/MultiDownloader/vídeo. "
                        + "Verifica o espaço livre e tenta outra vez."));
    }

    @Test
    public void searchResultsInEnglish() {
        Lang.setEnglish(true);
        assertEquals("1 view", VideoText.views(1));
        assertEquals("1.2K views", VideoText.views(1_290));
        assertEquals("1.7B views", VideoText.views(1_700_000_000L));
        assertEquals("12K watching", VideoText.watching(12_345));
        assertEquals("1 hour ago", VideoText.age(1_000, 4_600));
        assertEquals("2 days ago", VideoText.age(1_000, 173_800));
        assertEquals("Downloading 42%",
                VideoText.buttonLabel("A descarregar... 42%", 42));
        assertEquals("7.45 MB", FormatUtils.formatSize(7_450_000));
    }

    /** Cada estado ou fase que o codigo mostra tem traducao. */
    @Test
    public void everyStateHasEnglish() throws Exception {
        Pattern shown = Pattern.compile("(?:phase|notifyPreparingPhase"
                + "|notifyProgress)\\(\\s*job,\\s*\"([^\"]+)\"");
        int found = 0;
        for (Path file : sources()) {
            Matcher matcher = shown.matcher(new String(Files.readAllBytes(file), "UTF-8"));
            while (matcher.find()) {
                found++;
                assertNotEquals(file.toString(), matcher.group(1),
                        english(matcher.group(1)));
            }
        }
        assertTrue(found > 20);
    }

    /** Os erros para quem usa a app (com acentos) tambem: cada frase
     *  da tabela tem de existir tal e qual no codigo. */
    @Test
    public void everySentenceStillExists() throws Exception {
        StringBuilder code = new StringBuilder();
        for (Path file : sources()) {
            if (file.endsWith("StoredText.java")) continue;
            code.append(new String(Files.readAllBytes(file), "UTF-8")
                    .replaceAll("\"\\s*\\+\\s*\"", ""));
        }
        for (String[] pair : StoredText.SENTENCES) {
            // Junta-se « Wi-Fi» a esta.
            if (pair[0].endsWith("Wi-Fi")) continue;
            assertTrue(pair[0], code.indexOf(pair[0]) >= 0);
            assertFalse(pair[1], pair[1].matches(".*[À-ÿ].*"));
        }
    }

    private static List<Path> sources() throws Exception {
        try (Stream<Path> files = Files.walk(
                Paths.get("src/main/java"))) {
            return files.filter(f -> f.toString().endsWith(".java"))
                    .collect(Collectors.toList());
        }
    }
}
