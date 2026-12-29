package com.sergio.multidownload.cleanup;

import com.sergio.multidownload.utils.Quiet;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/** Ficheiros com o conteudo exatamente igual. Compara primeiro o
 *  tamanho, depois as pontas, e so le por inteiro os que ainda
 *  podem ser iguais. */
final class Duplicates {
    /** Abaixo disto nao vale o tempo de ler. */
    static final long SMALLEST = 100_000;
    private static final int EDGE = 64 * 1024;

    private Duplicates() { }

    /** So as copias a mais; cada uma diz qual e a que fica. */
    static List<CleanFile> find(List<CleanFile> files,
                                BooleanSupplier cancelled) {
        List<CleanFile> big = new ArrayList<>();
        for (CleanFile one : files) {
            if (one.size >= SMALLEST) big.add(one);
        }
        List<CleanFile> extra = new ArrayList<>();
        for (List<CleanFile> sameSize : groups(big, one -> one.size)) {
            for (List<CleanFile> sameEdges : groups(sameSize,
                    one -> digest(one, true, cancelled))) {
                for (List<CleanFile> equal : groups(sameEdges,
                        one -> digest(one, false, cancelled))) {
                    extra.addAll(extras(equal));
                }
            }
        }
        extra.sort(Comparator.<CleanFile>comparingLong(
                one -> -one.size).thenComparing(
                        one -> one.kept.path()));
        return extra;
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

    /** Grupos de dois ou mais; a chave null fica de fora. */
    private static Collection<List<CleanFile>> groups(
            List<CleanFile> files, Function<CleanFile, Object> key) {
        Map<Object, List<CleanFile>> groups = new LinkedHashMap<>();
        for (CleanFile one : files) {
            Object value = key.apply(one);
            if (value == null) continue;
            groups.computeIfAbsent(value, k -> new ArrayList<>())
                    .add(one);
        }
        groups.values().removeIf(group -> group.size() < 2);
        return groups.values();
    }

    /** null se nao se conseguir ler ou se for para parar. */
    private static String digest(CleanFile one, boolean edges,
                                 BooleanSupplier cancelled) {
        try (RandomAccessFile in = new RandomAccessFile(one.file, "r")) {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[edges ? EDGE : 1024 * 1024];
            int read = 0;
            while (!cancelled.getAsBoolean()
                    && (read = in.read(buffer)) != -1) {
                sha.update(buffer, 0, read);
                if (!edges) continue;
                if (in.getFilePointer() >= one.size) break;
                in.seek(Math.max(in.getFilePointer(), one.size - EDGE));
            }
            return cancelled.getAsBoolean() ? null
                    : Base64.getEncoder().encodeToString(sha.digest());
        } catch (IOException | GeneralSecurityException unreadable) {
            Quiet.note(unreadable);
            return null;
        }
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
