package com.sergio.multidownload.utils.vault;

import android.content.Context;

import com.sergio.multidownload.R;

import java.io.IOException;

/** Motivo claro de uma falha do Cofre, para o utilizador. */
public final class VaultErrors {

    private VaultErrors() { }

    /** Motivo claro da falha (espaco, leitura, memoria). */
    public static String failureReason(Context context, Throwable t) {
        String msg = String.valueOf(t.getMessage());
        if (t instanceof OutOfMemoryError) {
            return context.getString(R.string.vault_no_memory);
        }
        if (msg.contains("ENOSPC") || msg.contains("No space")) {
            return context.getString(R.string.vault_no_space);
        }
        if (t instanceof IOException) {
            return context.getString(R.string.vault_io_failed);
        }
        return context.getString(R.string.vault_add_failed);
    }
}
