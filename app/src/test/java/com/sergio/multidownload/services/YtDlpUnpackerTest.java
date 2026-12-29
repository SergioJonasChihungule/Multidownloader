package com.sergio.multidownload.services;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class YtDlpUnpackerTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static byte[] zip(String... names) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("#!/usr/bin/env python3\n"
                .getBytes(StandardCharsets.UTF_8));
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (String name : names) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(name.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private File binary(byte[] content) throws Exception {
        File file = new File(folder.getRoot(), "yt-dlp");
        Files.write(file.toPath(), content);
        return file;
    }

    @Test public void zipPassaAPastaComOMesmoNome() throws Exception {
        File binary = binary(zip("yt_dlp/__init__.py", "__main__.py"));
        YtDlpUnpacker.unpack(binary);
        assertTrue(binary.isDirectory());
        assertEquals("yt_dlp/__init__.py", new String(Files.readAllBytes(
                new File(binary, "yt_dlp/__init__.py").toPath()),
                StandardCharsets.UTF_8));
        assertArrayEquals(new String[] {"yt-dlp"},
                folder.getRoot().list());
        // Outra vez, ja pasta: nada muda.
        YtDlpUnpacker.unpack(binary);
        assertTrue(new File(binary, "__main__.py").isFile());
    }

    @Test public void semMainFicaOZip() throws Exception {
        byte[] content = zip("yt_dlp/__init__.py");
        File binary = binary(content);
        try {
            YtDlpUnpacker.unpack(binary);
        } catch (java.io.IOException expected) {
            // O zip continua a servir.
        }
        assertArrayEquals(content, Files.readAllBytes(binary.toPath()));
        assertArrayEquals(new String[] {"yt-dlp"},
                folder.getRoot().list());
    }

    @Test public void entradaForaDaPastaNaoSeEscreve() throws Exception {
        File binary = binary(zip("__main__.py", "../fora.py"));
        try {
            YtDlpUnpacker.unpack(binary);
        } catch (java.io.IOException expected) {
            // Recusado.
        }
        assertTrue(binary.isFile());
        assertFalse(new File(folder.getRoot(), "fora.py").exists());
    }

    @Test public void trocaInterrompidaRepoeOZip() throws Exception {
        Files.write(new File(folder.getRoot(), "yt-dlp.zip").toPath(),
                zip("__main__.py"));
        File binary = new File(folder.getRoot(), "yt-dlp");
        YtDlpUnpacker.unpack(binary);
        assertTrue(new File(binary, "__main__.py").isFile());
    }
}
