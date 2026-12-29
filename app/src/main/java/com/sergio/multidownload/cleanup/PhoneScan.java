package com.sergio.multidownload.cleanup;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Percorre o armazenamento uma vez e separa o que se pode apagar.
 *  Nao entra na pasta do Cofre, nas pastas ocultas nem nas
 *  de dados das outras apps. */
public final class PhoneScan {
    static final long LARGE = 100_000_000;
    private static final long DAY = 24L * 60 * 60 * 1000;

    private final File root;
    private final long now;
    private final BooleanSupplier cancelled;
    private final Map<Kind, List<CleanFile>> found =
            new EnumMap<>(Kind.class);
    /** Ficheiros normais, onde procurar duplicados. */
    private final List<CleanFile> ordinary = new ArrayList<>();

    public PhoneScan(File root, long now, BooleanSupplier cancelled) {
        this.root = root;
        this.now = now;
        this.cancelled = cancelled;
        for (Kind kind : Kind.values()) {
            found.put(kind, new ArrayList<>());
        }
    }

    /** Tudo menos os duplicados. Bloqueia: fora da UI. */
    public void walk() {
        ArrayDeque<File> folders = new ArrayDeque<>();
        folders.add(root);
        while (!folders.isEmpty() && !cancelled.getAsBoolean()) {
            File folder = folders.poll();
            String[] names = folder.list();
            if (names == null || VaultGuard.isVaultFolder(folder)) {
                continue;
            }
            for (String name : names) {
                File file = new File(folder, name);
                BasicFileAttributes about;
                try {
                    // Um so acesso por ficheiro; atalhos ficam fora.
                    about = Files.readAttributes(file.toPath(),
                            BasicFileAttributes.class,
                            LinkOption.NOFOLLOW_LINKS);
                } catch (IOException | RuntimeException unreadable) {
                    continue;
                }
                if (about.isDirectory()) {
                    if (!name.startsWith(".") && !isAppData(folder, name)) {
                        folders.add(file);
                    }
                } else if (about.isRegularFile()) {
                    sort(new CleanFile(file, about.size(),
                            about.lastModifiedTime().toMillis(), null));
                }
            }
        }
        for (List<CleanFile> list : found.values()) {
            list.sort(Comparator.comparingLong(one -> -one.size));
        }
    }

    /** Depois de walk(). Le ficheiros inteiros: demora. */
    public void findDuplicates() {
        found.put(Kind.DUPLICATES,
                Duplicates.find(ordinary, cancelled));
    }

    public List<CleanFile> of(Kind kind) { return found.get(kind); }

    private boolean isAppData(File folder, String name) {
        return folder.getName().equals("Android")
                && root.equals(folder.getParentFile())
                && (name.equals("data") || name.equals("obb"));
    }

    private void sort(CleanFile one) {
        Kind kind = kindOf(one.file.getName(), one.size,
                now - one.modified);
        if (kind != null) found.get(kind).add(one);
        String name = one.file.getName();
        if ((kind == null || kind == Kind.LARGE)
                && !name.startsWith(".") && !isKept(name)) {
            ordinary.add(one);
        }
    }

    /** null: nada a sugerir sobre este ficheiro. */
    static Kind kindOf(String name, long size, long age) {
        if (isKept(name)) return null;
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.startsWith(".trashed-")) return Kind.TRASH;
        if (lower.startsWith(".pending-") || lower.matches(
                ".*\\.(tmp|temp|part|partial|crdownload|opdownload)")) {
            // Recente: pode ser um download em curso noutra app.
            return age > DAY ? Kind.TEMPORARY : null;
        }
        if (lower.startsWith(".")) return null;
        if (lower.matches(".*\\.(apk|apks|apkm|xapk)")) {
            return Kind.INSTALLERS;
        }
        return size >= LARGE ? Kind.LARGE : null;
    }

    /** Do Cofre ou copia de seguranca das conversas do WhatsApp. */
    private static boolean isKept(String name) {
        return VaultGuard.isVaultFile(name)
                || name.matches("(?i).*\\.crypt\\d*");
    }
}
