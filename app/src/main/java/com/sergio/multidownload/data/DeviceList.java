package com.sergio.multidownload.data;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.sergio.multidownload.utils.Quiet;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Lista de ficheiros multimedia do telemovel (musicas ou videos),
 *  mostrada o mais cedo possivel: primeiro a guardada da ultima
 *  vez, depois a do indice do Android e por fim os ficheiros da
 *  pasta da app que ele ainda nao viu, os unicos que e preciso
 *  abrir um a um. */
public abstract class DeviceList<T> {
    private static final int VERSION = 1;
    private static final int READERS = 4;
    /** Ficheiros abertos entre cada atualizacao do ecra. */
    private static final int BATCH = 24;

    private final ExecutorService pool =
            Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Runnable> waiting = new CopyOnWriteArrayList<>();
    private volatile List<T> items = Collections.emptyList();
    private volatile Map<String, T> byPath = Collections.emptyMap();
    private volatile boolean loaded;

    /** Muda de objeto sempre que o conteudo muda, e so entao. */
    public final List<T> items() { return items; }

    public final boolean isLoaded() { return loaded; }

    /** O deste caminho, ou null se nao estiver na lista. */
    public final T find(String path) { return byPath.get(path); }

    /** onUpdate corre na thread principal, uma ou mais vezes: a
     *  lista vai chegando por partes. */
    public final void refresh(Context context, Runnable onUpdate) {
        Context app = context.getApplicationContext();
        waiting.add(onUpdate);
        pool.execute(() -> {
            try {
                update(app, new File(app.getNoBackupFilesDir(),
                        snapshotName()));
            } catch (RuntimeException unexpected) {
                Quiet.note(unexpected);
            }
            waiting.remove(onUpdate);
            post(onUpdate);
        });
    }

    // ------------------------------------------ musicas ou videos

    protected abstract String snapshotName();
    protected abstract String pathOf(T item);
    protected abstract boolean same(T a, T b);
    /** Os do indice do Android, existam ou nao; null se falhar. */
    protected abstract List<T> indexed(Context context);
    /** Pasta da app, onde pode haver ficheiros fora do indice. */
    protected abstract File ownFolder();
    protected abstract boolean accepts(String name);
    /** Abre o ficheiro para lhe ler os dados: demora. */
    protected abstract T read(File file);
    /** item ainda serve para este ficheiro, sem o reabrir. */
    protected abstract boolean isCurrent(T item, File file);
    protected abstract void write(T item, DataOutputStream out)
            throws IOException;
    protected abstract T read(DataInputStream in) throws IOException;

    // ----------------------------------------------------- procura

    final void update(Context context, File snapshot) {
        FolderNames folders = new FolderNames();
        if (!loaded) {
            List<T> saved = existing(load(snapshot), folders);
            if (!saved.isEmpty()) publish(saved);
        }
        List<T> before = items;
        List<T> index = indexed(context);
        if (index == null) {
            // O indice nao respondeu: antes a lista que ja havia do
            // que uma vazia.
            if (loaded) return;
            index = Collections.emptyList();
        }
        Map<String, T> found = new LinkedHashMap<>();
        for (T item : existing(index, folders)) {
            found.putIfAbsent(pathOf(item), item);
        }
        addOwn(found);
        publish(new ArrayList<>(found.values()));
        if (items != before || !snapshot.isFile()) {
            save(snapshot, items);
        }
    }

    private List<T> existing(List<T> list, FolderNames folders) {
        List<T> found = new ArrayList<>();
        for (T item : list) {
            if (folders.has(pathOf(item))) found.add(item);
        }
        return found;
    }

    /** Ficheiros da pasta da app que o indice ainda nao tem. */
    private void addOwn(Map<String, T> found) {
        String[] names = ownFolder().list();
        if (names == null) return;
        List<File> unread = new ArrayList<>();
        for (String name : names) {
            File file = new File(ownFolder(), name);
            if (!accepts(name) || found.containsKey(file.getPath())
                    || !file.isFile()) continue;
            T known = find(file.getPath());
            if (known != null) found.put(file.getPath(), known);
            if (known == null || !isCurrent(known, file)) {
                unread.add(file);
            }
        }
        if (unread.isEmpty()) return;
        ExecutorService readers = Executors.newFixedThreadPool(
                Math.min(READERS, unread.size()));
        try {
            for (int i = 0; i < unread.size(); i += BATCH) {
                // O que ja se sabe aparece enquanto se leem estes.
                if (!found.isEmpty()) {
                    publish(new ArrayList<>(found.values()));
                }
                List<Future<T>> reading = new ArrayList<>();
                for (File file : unread.subList(i,
                        Math.min(i + BATCH, unread.size()))) {
                    reading.add(readers.submit(() -> read(file)));
                }
                for (Future<T> one : reading) {
                    T item = one.get();
                    found.put(pathOf(item), item);
                }
            }
        } catch (Exception failed) {
            Quiet.note(failed);
        } finally {
            readers.shutdown();
        }
    }

    private void publish(List<T> next) {
        if (loaded && sameContent(next, items)) return;
        Map<String, T> index = new HashMap<>();
        for (T item : next) index.put(pathOf(item), item);
        byPath = index;
        // loaded antes de items: quem comparar items() com a que
        // mostrou nunca fica preso no aviso de que esta a procurar.
        loaded = true;
        items = Collections.unmodifiableList(next);
        for (Runnable one : waiting) post(one);
    }

    private boolean sameContent(List<T> a, List<T> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (!same(a.get(i), b.get(i))) return false;
        }
        return true;
    }

    void post(Runnable update) { main.post(update); }

    // ------------------------------------- guardada da ultima vez

    private List<T> load(File file) {
        List<T> saved = new ArrayList<>();
        if (!file.isFile()) return saved;
        try (DataInputStream in = new DataInputStream(
                new BufferedInputStream(new FileInputStream(file),
                        65536))) {
            if (in.readInt() != VERSION) return saved;
            int count = in.readInt();
            for (int i = 0; i < count; i++) saved.add(read(in));
        } catch (IOException damaged) {
            Quiet.note(damaged);
        }
        return saved;
    }

    private void save(File file, List<T> list) {
        File temp = new File(file.getPath() + ".tmp");
        try {
            try (DataOutputStream out = new DataOutputStream(
                    new BufferedOutputStream(
                            new FileOutputStream(temp), 65536))) {
                out.writeInt(VERSION);
                out.writeInt(list.size());
                for (T item : list) write(item, out);
            }
            if (!temp.renameTo(file)) temp.delete();
        } catch (IOException full) {
            Quiet.note(full);
            temp.delete();
        }
    }
}
