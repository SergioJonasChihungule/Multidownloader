package com.sergio.multidownload.cleanup;

import com.sergio.multidownload.utils.Quiet;

import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Ficheiros iguais. Para a lista chegar depressa, compara o tamanho
 *  e amostras espalhadas pelo ficheiro; so ao apagar e que se leem
 *  os dois por inteiro (sameContent). */
final class Duplicates {
    /** Abaixo disto nao vale o tempo de ler. */
    static final long SMALLEST = 100_000;
    private static final int READERS = 4;
    private static final int BLOCK = 16 * 1024;
    private static final int SAMPLES = 16;

    private Duplicates() { }

    /** So as copias a mais; cada uma diz qual e a que fica. */
    static List<CleanFile> find(List<CleanFile> files,
                                BooleanSupplier cancelled,
                                IntConsumer percent) {
        ExecutorService readers = Executors.newFixedThreadPool(READERS);
        List<CleanFile> extra = new ArrayList<>();
        try {
            // O inicio chega para separar quase todos.
            List<CleanFile> alike = flat(groups(files, readers, 1,
                    cancelled, done -> percent.accept(done / 2)));
            for (List<CleanFile> equal : groups(alike, readers, SAMPLES,
                    cancelled,
                    done -> percent.accept(50 + done / 2))) {
                extra.addAll(extras(equal));
            }
        } finally {
            readers.shutdown();
        }
        extra.sort(Comparator.<CleanFile>comparingLong(
                one -> -one.size).thenComparing(
                        one -> one.kept.path()));
        return extra;
    }

    private static List<CleanFile> flat(
            Collection<List<CleanFile>> groups) {
        List<CleanFile> all = new ArrayList<>();
        for (List<CleanFile> group : groups) all.addAll(group);
        return all;
    }

    /** Fica a que esta fora das pastas das apps e e mais antiga. */
    private static List<CleanFile> extras(List<CleanFile> equal) {
        List<CleanFile> order = new ArrayList<>(equal);
        order.sort(Comparator.<CleanFile, Boolean>comparing(
                one -> one.path().contains("/Android/"))
                .thenComparingLong(one -> one.modified)
                .thenComparing(CleanFile::path));
        List<CleanFile> extra = new ArrayList<>();
        for (int i = 1; i < order.size(); i++) {
            extra.add(order.get(i).copyOf(order.get(0)));
        }
        return extra;
    }

    /** Grupos de dois ou mais com o mesmo tamanho e amostras. */
    private static Collection<List<CleanFile>> groups(
            List<CleanFile> files, ExecutorService readers, int samples,
            BooleanSupplier cancelled, IntConsumer percent) {
        List<Future<String>> reading = new ArrayList<>();
        for (CleanFile one : files) {
            reading.add(readers.submit(() -> cancelled.getAsBoolean()
                    ? null : digest(one, samples)));
        }
        Map<String, List<CleanFile>> groups = new LinkedHashMap<>();
        for (int i = 0; i < files.size(); i++) {
            String key = null;
            try {
                key = reading.get(i).get();
            } catch (ExecutionException unreadable) {
                Quiet.note(unreadable);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                break;
            }
            percent.accept((i + 1) * 100 / files.size());
            if (key == null) continue;
            groups.computeIfAbsent(files.get(i).size + ":" + key,
                    k -> new ArrayList<>()).add(files.get(i));
        }
        groups.values().removeIf(group -> group.size() < 2);
        return groups.values();
    }

    /** null se nao se conseguir ler. */
    private static String digest(CleanFile one, int samples) {
        try (RandomAccessFile in = new RandomAccessFile(one.file, "r")) {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] block = new byte[BLOCK];
            long last = Math.max(0, one.size - BLOCK);
            for (int i = 0; i < samples; i++) {
                // Do principio ao fim, a intervalos iguais.
                in.seek(samples == 1 ? 0 : last * i / (samples - 1));
                int read = in.read(block);
                if (read > 0) sha.update(block, 0, read);
            }
            return Base64.getEncoder().encodeToString(sha.digest());
        } catch (IOException | GeneralSecurityException unreadable) {
            Quiet.note(unreadable);
            return null;
        }
    }

    /** Le os dois ate ao fim; na duvida, sao diferentes. */
    static boolean sameContent(CleanFile a, CleanFile b) {
        try (InputStream first = Files.newInputStream(a.file.toPath());
             InputStream second = Files.newInputStream(
                     b.file.toPath())) {
            byte[] one = new byte[1024 * 1024];
            byte[] other = new byte[one.length];
            while (true) {
                int read = fill(first, one);
                if (read != fill(second, other)
                        || !Arrays.equals(one, other)) return false;
                if (read < one.length) return true;
            }
        } catch (IOException unreadable) {
            Quiet.note(unreadable);
            return false;
        }
    }

    private static int fill(InputStream in, byte[] buffer)
            throws IOException {
        int total = 0;
        while (total < buffer.length) {
            int read = in.read(buffer, total, buffer.length - total);
            if (read == -1) break;
            total += read;
        }
        // O resto da leitura anterior nao conta.
        Arrays.fill(buffer, total, buffer.length, (byte) 0);
        return total;
    }

    /** Depois de apagar: se a que ficava ja nao existe, passa a
     *  ficar outra das iguais. */
    static List<CleanFile> stillExtra(List<CleanFile> extra) {
        Map<String, CleanFile> kept = new HashMap<>();
        List<CleanFile> left = new ArrayList<>();
        for (CleanFile one : extra) {
            if (!one.isUnchanged()) continue;
            CleanFile keep = kept.computeIfAbsent(one.kept.path(),
                    path -> one.kept.isUnchanged() ? one.kept : one);
            if (keep != one) left.add(one.copyOf(keep));
        }
        return left;
    }
}
