package com.sergio.multidownload.music;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.function.ToIntFunction;

/** Ordem da fila. O aleatorio troca mesmo os lugares, para a
 *  fila no ecra ser sempre a ordem em que as musicas vao tocar;
 *  desligar repoe a ordem original (ord). */
public final class QueueOrder {
    private QueueOrder() { }

    /** A atual fica em primeiro, o resto baralhado. */
    public static <T> List<T> shuffle(List<T> items, int current,
                                      Random random) {
        List<T> rest = new ArrayList<>(items);
        if (rest.isEmpty()) return rest;
        T first = rest.remove(Math.max(0,
                Math.min(current, rest.size() - 1)));
        Collections.shuffle(rest, random);
        rest.add(0, first);
        return rest;
    }

    public static <T> List<T> restore(List<T> items,
                                      ToIntFunction<T> ord) {
        List<T> sorted = new ArrayList<>(items);
        sorted.sort(Comparator.comparingInt(ord));
        return sorted;
    }
}
