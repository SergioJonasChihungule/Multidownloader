package com.sergio.multidownload.services.vault;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

import com.sergio.multidownload.R;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.utils.vault.VaultFileUtils;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Partilha de itens do Cofre e limpeza dos temporarios. */
public final class VaultShareService {
    private final Context context;
    private final Function<File, Uri> uriFor;

    public VaultShareService(Context context,
                             Function<File, Uri> uriFor) {
        this.context = context;
        this.uriFor = uriFor;
    }

    /** Chooser com os temporarios desencriptados (provider da
     *  cache interna, permissao de leitura so para o destino). */
    public boolean launchShare(List<File> files, String type) {
        try {
            ArrayList<Uri> uris = new ArrayList<>();
            for (File file : files) {
                uris.add(uriFor.apply(file));
            }
            Intent intent = new Intent(uris.size() == 1
                    ? Intent.ACTION_SEND
                    : Intent.ACTION_SEND_MULTIPLE);
            intent.setType(type == null ? "*/*" : type);
            if (uris.size() == 1) {
                intent.putExtra(Intent.EXTRA_STREAM, uris.get(0));
            } else {
                intent.putParcelableArrayListExtra(
                        Intent.EXTRA_STREAM, uris);
            }
            intent.addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
            ClipData clip = null;
            for (Uri uri : uris) {
                if (clip == null) {
                    clip = ClipData.newUri(
                            context.getContentResolver(),
                            "partilhar", uri);
                } else {
                    clip.addItem(new ClipData.Item(uri));
                }
            }
            intent.setClipData(clip);
            context.startActivity(Intent.createChooser(intent,
                    context.getString(R.string.menu_share)));
            return true;
        } catch (Exception e) {
            Log.w("MultiDownloader", "partilhar cofre falhou", e);
            return false;
        }
    }

    // Temporario desencriptado da partilha: a app destino le
    // de forma assincrona e o chooser faz onPause (o Cofre
    // tranca), por isso nao se apaga ao sair nem no deleteTemp
    // normal. Apaga-se passado este prazo; se o processo
    // morrer antes, a limpeza dos share-* antigos apaga-o na
    // proxima partilha/trancar. E cache interna: o sistema
    // tambem a pode limpar.
    public static final long SHARE_TEMP_KEEP_MS =
            10L * 60 * 1000;

    public void scheduleShareTempDeletion(File dir) {
        new Thread(() -> {
            try {
                Thread.sleep(SHARE_TEMP_KEEP_MS);
            } catch (InterruptedException ignored) {
            }
            VaultFileUtils.deleteRecursively(dir);
        }).start();
    }

    public void cleanupStaleShareTemps() {
        File tempRoot = new File(context.getCacheDir(),
                "vault_temp");
        File[] files = tempRoot.listFiles();
        if (files == null) return;
        long cutoff = System.currentTimeMillis()
                - SHARE_TEMP_KEEP_MS;
        for (File file : files) {
            if (file.isDirectory()
                    && file.getName().startsWith("share-")
                    && file.lastModified() < cutoff) {
                VaultFileUtils.deleteRecursively(file);
            }
        }
    }

    public void deleteTemp() {
        // Actual (cache interna) + antigo partilhado da v1.0.13.
        // Os share-* recentes ficam: a app destino da partilha
        // ainda pode estar a ler o temporario desencriptado
        // (o chooser tranca o Cofre via onPause). Os antigos
        // saem na limpeza por idade.
        cleanupStaleShareTemps();
        for (File tempDir : new File[] {
                new File(context.getCacheDir(), "vault_temp"),
                StoragePaths.vaultTempDir()}) {
            try {
                File[] files = tempDir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        if (f.isDirectory() && f.getName()
                                .startsWith("share-")) {
                            continue;
                        }
                        f.delete();
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }
}
