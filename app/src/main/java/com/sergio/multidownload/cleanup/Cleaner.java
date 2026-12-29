package com.sergio.multidownload.cleanup;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/** O que a procura encontrou e o que se vai apagando. */
public final class Cleaner {
    /** Resultado de apagar. */
    public static final class Outcome {
        public final List<String> paths = new ArrayList<>();
        public long bytes;
        public int failed;
    }

    private final Map<Kind, List<CleanFile>> lists =
            new EnumMap<>(Kind.class);

    /** null enquanto se procura. */
    public synchronized List<CleanFile> of(Kind kind) {
        return lists.get(kind);
    }

    public synchronized void put(Kind kind, List<CleanFile> files) {
        lists.put(kind, new ArrayList<>(files));
    }

    /** Bloqueia: fora da UI. done: quantos ja foram vistos. */
    public static Outcome delete(Collection<CleanFile> files,
                                 IntConsumer done) {
        Outcome outcome = new Outcome();
        for (CleanFile one : files) {
            if (one.delete()) {
                outcome.paths.add(one.path());
                outcome.bytes += one.size;
            } else {
                outcome.failed++;
            }
            done.accept(outcome.paths.size() + outcome.failed);
        }
        return outcome;
    }

    /** Tira das listas o que ja nao esta no telemovel (o mesmo
     *  ficheiro pode ser grande e duplicado). Bloqueia. */
    public synchronized void dropGone() {
        for (Kind kind : Kind.values()) {
            List<CleanFile> list = of(kind);
            if (list == null) continue;
            if (kind == Kind.DUPLICATES) {
                put(kind, Duplicates.stillExtra(list));
            } else {
                List<CleanFile> left = new ArrayList<>(list);
                left.removeIf(one -> !one.isUnchanged());
                put(kind, left);
            }
        }
    }
}
