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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;

/** Separa o que se pode apagar. Recebe os caminhos com add() (do
 *  indice do Android) ou de walk(), e so vai ao disco confirmar os
 *  que interessam. Ficam de fora o Cofre, as pastas ocultas e
 *  as de dados das outras apps. */
public final class PhoneScan {
    static final long LARGE = 100_000_000;
    private static final long DAY = 24L * 60 * 60 * 1000;
    private static final Pattern UNFINISHED = Pattern.compile(
            ".*\\.(tmp|temp|part|partial|crdownload|opdownload)");
    private static final Pattern INSTALLER = Pattern.compile(
            ".*\\.(apk|apks|apkm|xapk)");
    /** Copias de seguranca das conversas do WhatsApp. */
    private static final Pattern CHAT_BACKUP = Pattern.compile(
            ".*\\.crypt\\d*");

    private final String root;
    private final long now;
    private final BooleanSupplier cancelled;
    private final Map<Kind, List<CleanFile>> found =
            new EnumMap<>(Kind.class);
    private final List<String> suspects = new ArrayList<>();
    /** Ficheiros normais por tamanho, onde procurar duplicados. */
    private final Map<Long, List<String>> bySize = new HashMap<>();
    /** Pastas ja vistas no disco: true se sao do Cofre. */
    private final Map<File, Boolean> vaultFolders = new HashMap<>();

    public PhoneScan(File root, long now, BooleanSupplier cancelled) {
        this.root = root.getPath() + "/";
        this.now = now;
        this.cancelled = cancelled;
        for (Kind kind : Kind.values()) {
            found.put(kind, new ArrayList<>());
        }
    }

    boolean isCancelled() { return cancelled.getAsBoolean(); }

    /** Um ficheiro do telemovel. Nao vai ao disco. */
    public void add(String path, long size) {
        int slash = path.lastIndexOf('/');
        if (!path.startsWith(root) || slash < root.length() - 1
                || isSkipped(path.substring(root.length() - 1,
                        slash + 1))) return;
        String name = path.substring(slash + 1);
        Kind kind = kindOf(name, size, Long.MAX_VALUE);
        if (kind != null) suspects.add(path);
        if ((kind == null || kind == Kind.LARGE)
                && size >= Duplicates.SMALLEST
                && !name.startsWith(".") && !isKept(name)) {
            bySize.computeIfAbsent(size, k -> new ArrayList<>(1))
                    .add(path);
        }
    }

    /** folder: «/», «/DCIM/Camera/»... */
    private static boolean isSkipped(String folder) {
        return folder.contains("/.") || folder.startsWith("/Android/data/")
                || folder.startsWith("/Android/obb/");
    }

    /** Percorre as pastas: demora minutos com muitos ficheiros. So
     *  para quando o indice do Android falha. */
    public void walk() {
        ArrayDeque<File> folders = new ArrayDeque<>();
        folders.add(new File(root));
        while (!folders.isEmpty() && !isCancelled()) {
            File folder = folders.poll();
            String[] names = folder.list();
            if (names == null) continue;
            for (String name : names) {
                File file = new File(folder, name);
                BasicFileAttributes about = read(file);
                if (about == null) continue;
                if (about.isDirectory()) {
                    if (!isSkipped(file.getPath().substring(
                            root.length() - 1) + "/")) folders.add(file);
                } else {
                    add(file.getPath(), about.size());
                }
            }
        }
    }

    /** Confirma no disco o que se vai mostrar. Tudo menos os
     *  duplicados. */
    public void sort() {
        for (String path : suspects) {
            if (isCancelled()) return;
            CleanFile one = onDisk(path);
            if (one == null) continue;
            Kind kind = kindOf(one.file.getName(), one.size,
                    now - one.modified);
            if (kind != null) found.get(kind).add(one);
        }
        for (List<CleanFile> list : found.values()) {
            list.sort(Comparator.comparingLong(one -> -one.size));
        }
    }

    /** percent: de 0 a 100. */
    public void findDuplicates(IntConsumer percent) {
        List<CleanFile> files = new ArrayList<>();
        for (List<String> same : bySize.values()) {
            if (same.size() < 2) continue;
            for (String path : same) {
                if (isCancelled()) return;
                CleanFile one = onDisk(path);
                if (one != null) files.add(one);
            }
        }
        found.put(Kind.DUPLICATES,
                Duplicates.find(files, cancelled, percent));
    }

    public List<CleanFile> of(Kind kind) { return found.get(kind); }

    /** null se ja nao existe, nao e um ficheiro ou e do Cofre. */
    private CleanFile onDisk(String path) {
        File file = new File(path);
        BasicFileAttributes about = read(file);
        if (about == null || !about.isRegularFile()
                || vaultFolders.computeIfAbsent(file.getParentFile(),
                        VaultGuard::protectsFolder)) return null;
        return new CleanFile(file, about.size(),
                about.lastModifiedTime().toMillis(), null);
    }

    /** Um so acesso por ficheiro, sem seguir atalhos. */
    private static BasicFileAttributes read(File file) {
        try {
            return Files.readAttributes(file.toPath(),
                    BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
        } catch (IOException | RuntimeException unreadable) {
            return null;
        }
    }

    /** null: nada a sugerir sobre este ficheiro. */
    static Kind kindOf(String name, long size, long age) {
        if (isKept(name)) return null;
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.startsWith(".trashed-")) return Kind.TRASH;
        if (lower.startsWith(".pending-")
                || UNFINISHED.matcher(lower).matches()) {
            // Recente: pode ser um download em curso noutra app.
            return age > DAY ? Kind.TEMPORARY : null;
        }
        if (lower.startsWith(".")) return null;
        if (INSTALLER.matcher(lower).matches()) return Kind.INSTALLERS;
        return size >= LARGE ? Kind.LARGE : null;
    }

    private static boolean isKept(String name) {
        return VaultGuard.isVaultFile(name) || CHAT_BACKUP.matcher(
                name.toLowerCase(Locale.ROOT)).matches();
    }
}
