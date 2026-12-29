package com.sergio.multidownload.cleanup;

import java.io.File;

/** Ficheiro que se pode apagar, tal como estava ao ser encontrado. */
public final class CleanFile {
    public final File file;
    public final long size;
    public final long modified;
    /** Copia igual que fica no telemovel; null fora dos duplicados. */
    public final CleanFile kept;

    CleanFile(File file, long size, long modified, CleanFile kept) {
        this.file = file;
        this.size = size;
        this.modified = modified;
        this.kept = kept;
    }

    CleanFile copyOf(CleanFile original) {
        return new CleanFile(file, size, modified, original);
    }

    public String path() { return file.getPath(); }

    /** Sem o prefixo que o Android poe aos que vao para o lixo. */
    public String name() {
        return file.getName().replaceFirst(
                "^\\.(trashed|pending)-\\d+-(?=.)", "");
    }

    boolean isUnchanged() {
        return file.isFile() && file.length() == size
                && file.lastModified() == modified;
    }

    /** Apaga, se ainda for o mesmo ficheiro e, num duplicado, se a
     *  outra copia continuar no telemovel e for mesmo igual. Nunca o que e do Cofre. */
    public boolean delete() {
        if (VaultGuard.protects(file) || !isUnchanged()) return false;
        if (kept != null && (!kept.isUnchanged()
                || !Duplicates.sameContent(this, kept))) return false;
        return file.delete();
    }
}
