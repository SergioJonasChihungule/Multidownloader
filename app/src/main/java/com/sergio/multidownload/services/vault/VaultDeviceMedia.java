package com.sergio.multidownload.services.vault;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.Log;
import android.util.Size;

import com.sergio.multidownload.data.models.PickItem;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.utils.vault.VaultBitmaps;
import com.sergio.multidownload.utils.vault.VaultNames;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Media do telemovel para o Adicionar: consulta, leitura, capa, duracao. */
public final class VaultDeviceMedia {
    private final Context context;

    public VaultDeviceMedia(Context context) {
        this.context = context;
    }

    /**
     * Videos/imagens do telemovel via MediaStore + pasta final
     * (MultiDownloader/video ou MultiDownloader/status).
     */
    public List<PickItem> queryDeviceItems(boolean images) {
        List<PickItem> items = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Uri collection = images
                ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        String[] projection = images ? new String[] {
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.DATE_MODIFIED,
                MediaStore.Images.Media.DATA}
                : new String[] {
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.DATE_TAKEN,
                MediaStore.Video.Media.DATE_MODIFIED,
                MediaStore.Video.Media.DATA};
        String sort = (images
                ? MediaStore.Images.Media.DATE_MODIFIED
                : MediaStore.Video.Media.DATE_MODIFIED) + " DESC";
        try (Cursor cursor = context.getContentResolver().query(
                collection, projection, null, null, sort)) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    PickItem item = new PickItem();
                    item.image = images;
                    long id = cursor.getLong(0);
                    item.uri = ContentUris.withAppendedId(
                            collection, id);
                    item.name = cursor.isNull(1)
                            ? (images ? "imagem.jpg" : "video.mp4")
                            : cursor.getString(1);
                    item.size = cursor.getLong(2);
                    if (images) {
                        long taken = cursor.getLong(3);
                        item.dateMs = taken > 0 ? taken
                                : cursor.getLong(4) * 1000;
                        item.path = cursor.isNull(5) ? null
                                : cursor.getString(5);
                    } else {
                        item.durationSec = cursor.getLong(3) / 1000;
                        long taken = cursor.getLong(4);
                        item.dateMs = taken > 0 ? taken
                                : cursor.getLong(5) * 1000;
                        item.path = cursor.isNull(6) ? null
                                : cursor.getString(6);
                    }
                    if (item.size <= 0) continue;
                    String key = item.path != null ? item.path
                            : item.name + ":" + item.size;
                    if (!seen.add(key)) continue;
                    items.add(item);
                }
            }
        } catch (Exception ignored) {
        }
        // Guardados ainda nao indexados pelo MediaScanner.
        File dir = images ? StoragePaths.statusDir()
                : StoragePaths.videoDir();
        File[] files = dir.listFiles(f -> f.isFile()
                && (images ? VaultNames.isImageName(f.getName())
                        : VaultNames.isVideoName(f.getName())));
        if (files != null) {
            for (File file : files) {
                if (!seen.add(file.getAbsolutePath())) continue;
                PickItem item = new PickItem();
                item.image = images;
                item.path = file.getAbsolutePath();
                item.name = file.getName();
                item.size = file.length();
                item.dateMs = file.lastModified();
                // Sem probeDuration aqui: um retriever por
                // ficheiro nao indexado fazia o Adicionar ficar
                // a processar; a duracao sonda-se so ao mover.
                items.add(item);
            }
        }
        items.sort((a, b) -> Long.compare(b.dateMs, a.dateMs));
        return items;
    }

    public static String pickKey(PickItem item) {
        return item.uri != null ? item.uri.toString()
                : String.valueOf(item.path);
    }

    public InputStream openItem(PickItem item) throws Exception {
        if (item.path != null && new File(item.path).isFile()
                && new File(item.path).length() > 0) {
            try {
                return new FileInputStream(item.path);
            } catch (Exception unreadable) {
                // Caminho MediaStore ilegivel (permissao/escopo):
                // cai para o content URI em vez de falhar.
                if (item.uri == null) throw unreadable;
            }
        }
        if (item.uri != null) {
            InputStream in = context.getContentResolver()
                    .openInputStream(item.uri);
            if (in != null) return in;
        }
        throw new IOException("sem leitura do original: "
                + item.name);
    }

    public void deleteOriginal(PickItem item) {
        try {
            if (item.path != null) {
                File file = new File(item.path);
                if (file.delete()) {
                    StoragePaths.scanAsync(context, file, null);
                    return;
                }
            }
            if (item.uri != null) {
                context.getContentResolver().delete(
                        item.uri, null, null);
            }
        } catch (Exception ignored) {
        }
    }

    /** Frame do video como JPEG (vai encriptado para o Cofre).
     *  Frame ja amostrada a 512px pelo retriever: nunca o frame
     *  em resolucao total (4K = dezenas de MB) em memoria. */
    public byte[] captureThumb(PickItem item) {
        if (item.image) {
            Bitmap frame = null;
            try {
                if (item.path != null
                        && new File(item.path).isFile()) {
                    frame = VaultBitmaps.decodeSampledFile(item.path, 512);
                } else if (item.uri != null) {
                    frame = context.getContentResolver()
                            .loadThumbnail(item.uri,
                                    new Size(512, 512), null);
                }
                if (frame == null) return null;
                ByteArrayOutputStream out =
                        new ByteArrayOutputStream();
                frame.compress(Bitmap.CompressFormat.JPEG, 82, out);
                return out.toByteArray();
            } catch (Throwable th) {
                Log.w("MultiDownloader", "cofre capa falhou", th);
                return null;
            } finally {
                if (frame != null) frame.recycle();
            }
        }
        MediaMetadataRetriever retriever =
                new MediaMetadataRetriever();
        Bitmap frame = null;
        try {
            if (item.path != null && new File(item.path).isFile()) {
                retriever.setDataSource(item.path);
            } else if (item.uri != null) {
                retriever.setDataSource(context, item.uri);
            } else {
                return null;
            }
            frame = retriever.getScaledFrameAtTime(0,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    512, 512);
            if (frame == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            frame.compress(Bitmap.CompressFormat.JPEG, 82, out);
            return out.toByteArray();
        } catch (Throwable t) {
            Log.w("MultiDownloader", "cofre capa falhou", t);
            return null;
        } finally {
            if (frame != null) frame.recycle();
            try { retriever.release(); } catch (Throwable ignored) { }
        }
    }

    public long probeDuration(String path, Uri uri) {
        MediaMetadataRetriever retriever =
                new MediaMetadataRetriever();
        try {
            if (path != null && new File(path).isFile()) {
                retriever.setDataSource(path);
            } else if (uri != null) {
                retriever.setDataSource(context, uri);
            } else {
                return 0;
            }
            String value = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION);
            return value == null ? 0
                    : Long.parseLong(value) / 1000;
        } catch (Throwable t) {
            return 0;
        } finally {
            try { retriever.release(); } catch (Throwable ignored) { }
        }
    }

    /**
     * Move os selecionados um a um (sequencial, thread de fundo,
     * streaming por blocos): cada item grava o indice, aparece
     * na lista e so depois apaga o original, sem esperar pelos
     * restantes. Qualquer
     * erro — incluindo OutOfMemoryError — e apanhado por item e
     * mostrado em toast, sem fechar a app.
     */
    public long itemBytes(PickItem item) {
        if (item.size > 0) return item.size;
        if (item.path != null) {
            long len = new File(item.path).length();
            if (len > 0) return len;
        }
        return 0;
    }
}
