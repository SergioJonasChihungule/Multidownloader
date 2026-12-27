package com.sergio.multidownload.ui.vault;

import android.app.Activity;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;

import com.sergio.multidownload.data.models.PickItem;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.utils.vault.VaultBitmaps;
import com.sergio.multidownload.utils.vault.VaultCrypto;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Capas do Cofre e do picker: cache em memoria, uma so
 * desencriptacao/carga por capa e celulas recicladas a
 * espera da mesma capa. PIN/chave/geracao vem do host
 * (clonados no momento do uso, como antes).
 */
public final class VaultThumbLoader {
    public interface Host {
        boolean pinPresent();
        char[] clonePin();
        byte[] cloneKeyOrNull();
        int generation();
    }

    private final Activity activity;
    private final Host host;

    public VaultThumbLoader(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    /** Ao trancar: so capas do Cofre saem; as do picker ficam. */
    public void clearVaultThumbs() {
        for (String key : thumbCache.snapshot().keySet()) {
            if (!key.startsWith("pick:")) thumbCache.remove(key);
        }
        synchronized (thumbInFlight) {
            thumbInFlight.removeIf(k -> !k.startsWith("pick:"));
            thumbWaiters.keySet().removeIf(
                    k -> !k.startsWith("pick:"));
        }
    }

    public void remove(String id) {
        thumbCache.remove(id);
    }

    // Capas desencriptadas em memoria (limpas ao trancar) e
    // carregamento limitado a 2 threads: nada de uma thread +
    // PBKDF2 por capa a saturar o CPU depois de abrir o Cofre.
    private final LruCache<String, Bitmap> thumbCache =
            new LruCache<String, Bitmap>(8 * 1024 * 1024) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return value.getByteCount();
                }
            };
    private final ExecutorService thumbExecutor =
            Executors.newFixedThreadPool(4);
    private final Set<String> thumbInFlight = new HashSet<>();
    // Celulas recicladas a espera da mesma capa: uma so
    // desencriptacao serve todas (grelha a rolar nao duplica).
    private final Map<String, List<java.lang.ref.WeakReference<ImageView>>>
            thumbWaiters = new LinkedHashMap<>();

    /**
     * Capa encriptada com cache em memoria: desencripta uma vez
     * por abertura do Cofre (2 threads no maximo), capas antigas
     * migram para v2 (sem PBKDF2 proprio) e a cache e limpa ao
     * trancar.
     */
    public void loadVaultThumb(ImageView view, JSONObject item) {
        boolean image = "image".equals(item.optString("type"));
        VaultCover.coverPlaceholder(activity, view, image);
        if (!host.pinPresent()) return;
        String id = item.optString("id", "");
        if (id.isEmpty()) return;
        view.setTag(id);
        Bitmap cached = thumbCache.get(id);
        if (cached != null) {
            view.setImageTintList(null);
            view.setImageBitmap(cached);
            return;
        }
        File thumb = new File(StoragePaths.privateDir(), id + ".thumb");
        if (!thumb.isFile()) return;
        synchronized (thumbInFlight) {
            List<java.lang.ref.WeakReference<ImageView>> waiters =
                    thumbWaiters.get(id);
            if (waiters == null) {
                waiters = new ArrayList<>();
                thumbWaiters.put(id, waiters);
            }
            waiters.add(new java.lang.ref.WeakReference<>(view));
            if (!thumbInFlight.add(id)) return; // ja a caminho
        }
        final int gen = host.generation();
        char[] pinCopy = host.clonePin();
        byte[] keyCopy = host.cloneKeyOrNull();
        // Celula da grelha ~1/4 do ecra; lista 64dp. Amostrar a
        // ~96dp chega para os dois sem guardar resolucao total.
        int target = Math.max(64, Math.round(96
                * view.getResources().getDisplayMetrics().density));
        thumbExecutor.execute(() -> {
            Bitmap bitmap = null;
            try {
                if (gen != host.generation()) {
                    throw new IllegalStateException("trancado");
                }
                boolean[] oldFormat = new boolean[1];
                byte[] jpeg = VaultCrypto.decryptBytes(thumb, pinCopy, keyCopy,
                        oldFormat);
                bitmap = VaultBitmaps.decodeSampled(jpeg, target);
                if (oldFormat[0] && keyCopy != null
                        && gen == host.generation()) {
                    File tmp = new File(StoragePaths.privateDir(), id + ".thumb.tmp");
                    try (InputStream in =
                                 new ByteArrayInputStream(jpeg)) {
                        VaultCrypto.encryptStreamKey(in, tmp, keyCopy);
                    }
                    if (!tmp.renameTo(thumb)) tmp.delete();
                }
            } catch (Throwable ignored) {
            } finally {
                Arrays.fill(pinCopy, '\0');
                if (keyCopy != null) Arrays.fill(keyCopy, (byte) 0);
            }
            List<java.lang.ref.WeakReference<ImageView>> waiters;
            synchronized (thumbInFlight) {
                thumbInFlight.remove(id);
                waiters = thumbWaiters.remove(id);
            }
            if (bitmap == null || gen != host.generation()) return;
            thumbCache.put(id, bitmap);
            Bitmap result = bitmap;
            activity.runOnUiThread(() -> {
                if (gen != host.generation() || waiters == null) return;
                for (java.lang.ref.WeakReference<ImageView> ref
                        : waiters) {
                    ImageView waiting = ref.get();
                    if (waiting != null
                            && id.equals(waiting.getTag())) {
                        waiting.setImageTintList(null);
                        waiting.setImageBitmap(result);
                    }
                }
            });
        });
    }

    public void loadPickThumb(ImageView view, PickItem item) {
        VaultCover.coverPlaceholder(activity, view, item.image);
        String key = item.uri != null ? item.uri.toString()
                : item.path;
        if (key == null) return;
        view.setTag(key);
        String cacheKey = "pick:" + key;
        Bitmap cached = thumbCache.get(cacheKey);
        if (cached != null) {
            view.setImageTintList(null);
            view.setImageBitmap(cached);
            return;
        }
        synchronized (thumbInFlight) {
            // Varias celulas a espera da mesma capa: uma so
            // carga serve todas (antes a segunda ficava com o
            // placeholder para sempre).
            List<java.lang.ref.WeakReference<ImageView>> waiters =
                    thumbWaiters.get(cacheKey);
            if (waiters == null) {
                waiters = new ArrayList<>();
                thumbWaiters.put(cacheKey, waiters);
            }
            waiters.add(new java.lang.ref.WeakReference<>(view));
            if (!thumbInFlight.add(cacheKey)) return;
        }
        final int gen = host.generation();
        thumbExecutor.execute(() -> {
            // Celula ja reciclada para outro item: nao gastar
            // tempo a carregar capa que ninguem espera.
            synchronized (thumbInFlight) {
                List<java.lang.ref.WeakReference<ImageView>> w =
                        thumbWaiters.get(cacheKey);
                boolean wanted = false;
                if (w != null) {
                    for (java.lang.ref.WeakReference<ImageView> r
                            : w) {
                        ImageView v = r.get();
                        if (v != null && key.equals(v.getTag())) {
                            wanted = true;
                            break;
                        }
                    }
                }
                if (!wanted) {
                    thumbInFlight.remove(cacheKey);
                    thumbWaiters.remove(cacheKey);
                    return;
                }
            }
            Bitmap bitmap = null;
            try {
                if (item.uri != null) {
                    bitmap = activity.getContentResolver()
                            .loadThumbnail(item.uri,
                                    new Size(192, 192), null);
                } else if (item.path != null && item.image) {
                    bitmap = VaultBitmaps.decodeSampledFile(item.path, 256);
                } else if (item.path != null) {
                    MediaMetadataRetriever retriever =
                            new MediaMetadataRetriever();
                    try {
                        retriever.setDataSource(item.path);
                        bitmap = retriever.getScaledFrameAtTime(0,
                                MediaMetadataRetriever
                                        .OPTION_CLOSEST_SYNC,
                                256, 256);
                    } finally {
                        retriever.release();
                    }
                }
            } catch (Throwable ignored) {
            }
            List<java.lang.ref.WeakReference<ImageView>> waiters;
            synchronized (thumbInFlight) {
                thumbInFlight.remove(cacheKey);
                waiters = thumbWaiters.remove(cacheKey);
            }
            if (bitmap == null) return;
            if (gen == host.generation()) {
                thumbCache.put(cacheKey, bitmap);
            }
            Bitmap result = bitmap;
            activity.runOnUiThread(() -> {
                if (waiters == null) return;
                for (java.lang.ref.WeakReference<ImageView> ref
                        : waiters) {
                    ImageView waiting = ref.get();
                    if (waiting != null
                            && key.equals(waiting.getTag())) {
                        waiting.setImageTintList(null);
                        waiting.setImageBitmap(result);
                    }
                }
            });
        });
    }
}
