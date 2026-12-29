package com.sergio.multidownload.data;

import java.io.File;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Diz se um ficheiro ainda existe lendo cada pasta uma so vez:
 *  no armazenamento partilhado, perguntar ficheiro a ficheiro
 *  demora segundos numa biblioteca grande. */
final class FolderNames {
    private final Map<String, Set<String>> folders = new HashMap<>();

    boolean has(String path) {
        int slash = path.lastIndexOf('/');
        if (slash <= 0) return false;
        Set<String> names = folders.computeIfAbsent(
                path.substring(0, slash), FolderNames::list);
        // Fora da lista pode ser so maiusculas diferentes ou uma
        // pasta que nao se deixa listar: o ficheiro e que sabe.
        return names.contains(path.substring(slash + 1))
                || new File(path).isFile();
    }

    private static Set<String> list(String folder) {
        String[] names = new File(folder).list();
        return names == null ? new HashSet<>()
                : new HashSet<>(Arrays.asList(names));
    }
}
