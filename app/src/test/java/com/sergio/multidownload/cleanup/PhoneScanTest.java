package com.sergio.multidownload.cleanup;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

public class PhoneScanTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final long HOUR = 60L * 60 * 1000;
    private static final long OLD = NOW - 100 * HOUR;

    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private File root;

    @Before
    public void setUp() throws IOException {
        root = folder.getRoot().getCanonicalFile();
    }

    private File write(String path, int size, int seed, long modified)
            throws IOException {
        byte[] data = new byte[size];
        Arrays.fill(data, (byte) seed);
        File file = new File(root, path);
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), data);
        assertTrue(file.setLastModified(modified));
        return file;
    }

    private File large(String path) throws IOException {
        File file = new File(root, path);
        file.getParentFile().mkdirs();
        try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
            out.setLength(PhoneScan.LARGE);
            out.write(path.getBytes("UTF-8"));
        }
        assertTrue(file.setLastModified(OLD));
        return file;
    }

    private PhoneScan scan() {
        PhoneScan scan = new PhoneScan(root, NOW, () -> false);
        scan.walk();
        scan.sort();
        scan.findDuplicates(percent -> { });
        return scan;
    }

    private String paths(List<CleanFile> files) {
        TreeSet<String> paths = new TreeSet<>();
        for (CleanFile one : files) {
            paths.add(one.path().substring(root.getPath().length() + 1));
        }
        return paths.toString();
    }

    @Test
    public void neverShowsVaultFiles() throws IOException {
        String vault = "MultiDownloader/.private/";
        write(vault + "a.vault", 200_000, 1, OLD);
        write(vault + "b.vault", 200_000, 1, OLD);
        write(vault + "vault.key", 200_000, 1, OLD);
        write(vault + "temp/video.mp4.part", 200_000, 1, OLD);
        write(vault + "downloads/dl-1/x.apk", 200_000, 1, OLD);
        large(vault + "c.vault");
        large("MultiDownload/.private/d.mp4");
        // Copias do Cofre noutras pastas.
        write("Copia/vault.key", 10, 1, OLD);
        write("Copia/sem-extensao.tmp", 200_000, 1, OLD);
        large("Copia/grande.mp4");
        large("Download/solto.vault");
        write("Download/e.thumb", 200_000, 1, OLD);
        write("Download/f.thumb", 200_000, 1, OLD);
        PhoneScan scan = scan();
        for (Kind kind : Kind.values()) {
            assertEquals(kind.name(), "[]", paths(scan.of(kind)));
        }
    }

    @Test
    public void vaultFilesCannotBeDeleted() throws IOException {
        String[] vault = {"MultiDownloader/.private/x.vault",
                "MultiDownloader/.private/temp/vault/y.mp4",
                "MultiDownload/.private/index.enc",
                "Copia/vault.key", "Copia/sub/z.mp4",
                "Download/w.vault"};
        for (String path : vault) write(path, 10, 1, OLD);
        for (String path : vault) {
            CleanFile one = new CleanFile(new File(root, path), 10,
                    OLD, null);
            assertFalse(path, one.delete());
            assertTrue(path, one.file.exists());
        }
        // Por um atalho tambem nao.
        File link = new File(root, "atalho");
        Files.createSymbolicLink(link.toPath(), new File(root,
                "MultiDownloader/.private/temp/vault").toPath());
        assertFalse(new CleanFile(new File(link, "y.mp4"), 10, OLD,
                null).delete());
    }

    @Test
    public void sortsFilesByKind() throws IOException {
        write("DCIM/.trashed-1799999999-foto.jpg", 10, 1, OLD);
        write("Download/a.apk", 10, 1, OLD);
        write("Download/b.crdownload", 10, 1, OLD);
        write("Download/agora.crdownload", 10, 1, NOW - HOUR);
        write("Download/nota.txt", 10, 1, OLD);
        write(".oculta/c.apk", 10, 1, OLD);
        write("Android/data/app/d.apk", 10, 1, OLD);
        write("Android/media/app/e.apk", 10, 1, OLD);
        large("Movies/filme.mkv");
        large("Android/media/com.whatsapp/msgstore.db.crypt14");
        PhoneScan scan = scan();
        assertEquals("[DCIM/.trashed-1799999999-foto.jpg]",
                paths(scan.of(Kind.TRASH)));
        assertEquals("foto.jpg", scan.of(Kind.TRASH).get(0).name());
        assertEquals("[Android/media/app/e.apk, Download/a.apk]",
                paths(scan.of(Kind.INSTALLERS)));
        assertEquals("[Download/b.crdownload]",
                paths(scan.of(Kind.TEMPORARY)));
        assertEquals("[Movies/filme.mkv]", paths(scan.of(Kind.LARGE)));
        assertNull(PhoneScan.kindOf(".nomedia", 0, 100 * HOUR));
    }

    @Test
    public void keepsOneOfTheDuplicates() throws IOException {
        write("Android/media/w/x.jpg", 200_000, 1, OLD - HOUR);
        write("DCIM/x.jpg", 200_000, 1, OLD);
        write("Download/x (1).jpg", 200_000, 1, OLD + HOUR);
        write("Download/pequeno1.jpg", 100, 1, OLD);
        write("Download/pequeno2.jpg", 100, 1, OLD);
        // Mesmo tamanho e mesmo inicio, meio diferente.
        File other = write("DCIM/outra.jpg", 200_000, 1, OLD);
        try (RandomAccessFile out = new RandomAccessFile(other, "rw")) {
            out.seek(100_000);
            out.write(9);
        }
        List<CleanFile> extra = scan().of(Kind.DUPLICATES);
        assertEquals("[Android/media/w/x.jpg, Download/x (1).jpg]",
                paths(extra));
        for (CleanFile one : extra) {
            assertEquals(new File(root, "DCIM/x.jpg"), one.kept.file);
        }
    }

    @Test
    public void lastCopyIsNeverDeleted() throws IOException {
        File first = write("DCIM/x.jpg", 200_000, 1, OLD);
        write("Download/x.jpg", 200_000, 1, OLD + HOUR);
        write("Download/y.jpg", 200_000, 1, OLD + 2 * HOUR);
        Cleaner cleaner = new Cleaner();
        List<CleanFile> extra = scan().of(Kind.DUPLICATES);
        cleaner.put(Kind.DUPLICATES, extra);
        assertTrue(first.delete());
        assertEquals(2, Cleaner.delete(extra, n -> { }).failed);
        cleaner.dropGone();
        List<CleanFile> left = cleaner.of(Kind.DUPLICATES);
        assertEquals("[Download/y.jpg]", paths(left));
        Cleaner.Outcome outcome = Cleaner.delete(left, n -> { });
        assertEquals(200_000, outcome.bytes);
        assertEquals(0, outcome.failed);
        assertTrue(new File(root, "Download/x.jpg").exists());
    }

    @Test
    public void changedFileIsNotDeleted() throws IOException {
        File file = write("Download/a.apk", 10, 1, OLD);
        List<CleanFile> found = scan().of(Kind.INSTALLERS);
        assertTrue(file.setLastModified(NOW));
        assertEquals(1, Cleaner.delete(found, n -> { }).failed);
        assertTrue(file.exists());
    }

    @Test
    public void appCacheKeepsWhatIsInUse() throws IOException {
        write("vault_temp/v.mp4", 10, 1, OLD);
        write("cookies-1.txt", 10, 1, OLD);
        write("solto.tmp", 10, 1, OLD);
        write("novo.tmp", 10, 1, NOW);
        write("WebView/Default/x", 10, 1, NOW);
        assertEquals(20, AppCache.size(root, NOW));
        AppCache.clear(root, NOW);
        assertFalse(new File(root, "solto.tmp").exists());
        assertTrue(new File(root, "novo.tmp").exists());
        assertTrue(new File(root, "vault_temp/v.mp4").exists());
        assertTrue(new File(root, "cookies-1.txt").exists());
        assertEquals(10, AppCache.size(root, NOW));
    }

    /** Uma diferenca fora das amostras so se ve ao apagar. */
    @Test
    public void readsWholeFileBeforeDeletingDuplicate()
            throws IOException {
        write("DCIM/x.bin", 3_000_000, 1, OLD);
        File other = write("Download/x.bin", 3_000_000, 1, OLD);
        try (RandomAccessFile out = new RandomAccessFile(other, "rw")) {
            out.seek(100_000);
            out.write(9);
        }
        assertTrue(other.setLastModified(OLD + HOUR));
        List<CleanFile> extra = scan().of(Kind.DUPLICATES);
        assertEquals("[Download/x.bin]", paths(extra));
        assertEquals(1, Cleaner.delete(extra, n -> { }).failed);
        assertTrue(other.exists());
    }

    /** Os caminhos do indice passam pelos mesmos filtros, e o que ja
     *  nao esta no disco nao aparece. */
    @Test
    public void indexRowsAreCheckedOnDisk() throws IOException {
        PhoneScan scan = new PhoneScan(root, NOW, () -> false);
        String[] rows = {"MultiDownloader/.private/a.apk",
                "Copia/b.apk", "Android/data/x/c.apk", "Download/d.apk"};
        write("Copia/vault.key", 10, 1, OLD);
        for (String row : rows) {
            scan.add(write(row, 10, 1, OLD).getPath(), 10);
        }
        scan.add(new File(root, "Download/sumiu.apk").getPath(), 10);
        scan.sort();
        assertEquals("[Download/d.apk]",
                paths(scan.of(Kind.INSTALLERS)));
    }
}
