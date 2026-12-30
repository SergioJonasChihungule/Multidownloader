package com.sergio.multidownload.ui;

import com.sergio.multidownload.utils.vault.VaultBitmaps;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Carrega capas (remotas ou locais) para ImageViews, com cache. */
public final class ThumbLoader {
    private ThumbLoader() {
    }

    // ~24 MB de capas descodificadas (as da pesquisa de videos
    // tem ~0,9 MB cada): rolar/reconstruir listas nao
    // volta a descarregar nem a descodificar a mesma capa.
    private static final LruCache<String, Bitmap> CACHE =
            new LruCache<String, Bitmap>(24 * 1024 * 1024) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return value.getByteCount();
                }
            };
    private static final ExecutorService POOL =
            Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // Mesma capa pedida por varios cartoes ao mesmo tempo:
    // uma so descarga/descodificacao (dados moveis nao se
    // gastam a toa) e TODOS os cartoes a espera recebem-na
    // (antes o segundo ficava sem capa: IN_FLIGHT devolvia
    // logo e so a primeira view era preenchida).
    private static final java.util.Map<String,
            java.util.List<java.lang.ref.WeakReference<ImageView>>>
            WAITERS = new java.util.HashMap<>();

    /** true se este pedido e o primeiro e deve buscar. */
    private static boolean await(String key, ImageView view) {
        synchronized (WAITERS) {
            java.util.List<java.lang.ref.WeakReference<ImageView>>
                    waiting = WAITERS.get(key);
            if (waiting != null) {
                waiting.add(new java.lang.ref.WeakReference<>(view));
                return false;
            }
            waiting = new java.util.ArrayList<>();
            waiting.add(new java.lang.ref.WeakReference<>(view));
            WAITERS.put(key, waiting);
            return true;
        }
    }

    private static void deliver(String key, Bitmap bitmap) {
        java.util.List<java.lang.ref.WeakReference<ImageView>> waiting;
        synchronized (WAITERS) {
            waiting = WAITERS.remove(key);
        }
        if (bitmap == null || waiting == null) return;
        MAIN.post(() -> {
            for (java.lang.ref.WeakReference<ImageView> ref : waiting) {
                ImageView view = ref.get();
                // A view pode ja mostrar outro cartao (lista reciclada).
                if (view != null && key.equals(view.getTag())) {
                    view.setImageBitmap(bitmap);
                }
            }
        });
    }

    public static void load(ImageView view, String url) {
        // Nem todos os videos tem hqdefault: cai para mq.
        load(view, url, url != null && url.contains("hqdefault")
                        ? url.replace("hqdefault", "mqdefault") : null,
                targetPx(view));
    }

    /** fallback: capa a usar se url nao existir, ou null.
     *  target: lado menor pretendido, em px. */
    public static void load(ImageView view, String url,
                            String fallback, int target) {
        if (url == null || url.isEmpty()) return;
        view.setTag(url);
        Bitmap cached = CACHE.get(url);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        if (!await(url, view)) return;
        POOL.execute(() -> {
            Bitmap bitmap = fetch(url, target);
            if (bitmap == null && fallback != null) {
                bitmap = fetch(fallback, target);
            }
            if (bitmap != null) CACHE.put(url, bitmap);
            deliver(url, bitmap);
        });
    }

    /** Capa local (Recentes): mesma cache/amostragem, fora da UI. */
    public static void loadFile(ImageView view, String path) {
        loadFile(view, path, targetPx(view), "file:");
    }

    /** Capa local com o lado menor pretendido, em px. */
    public static void loadFile(ImageView view, String path,
                                int target) {
        loadFile(view, path, target, "file:");
    }

    /** Capa do leitor (ecra inteiro): descodifica em
     *  tamanho grande, com chave propria -- o bitmap do
     *  cartao de 64dp nao pode servir a capa desfocada
     *  nem o grande estragar os cartoes. O ficheiro
     *  guardado e a capa original em alta resolucao. */
    public static void loadFileCover(ImageView view,
                                     String path) {
        android.util.DisplayMetrics metrics =
                view.getResources().getDisplayMetrics();
        int target = Math.min(1440, Math.max(
                metrics.widthPixels, metrics.heightPixels));
        loadFile(view, path, target, "cover:");
    }

    private static void loadFile(ImageView view, String path,
                                 int target, String prefix) {
        if (path == null || path.isEmpty()) return;
        File file = new File(path);
        if (!file.isFile()) return;
        // Chave com o tamanho: o mesmo ficheiro em cartao e
        // em ecra inteiro sao bitmaps diferentes.
        String key = prefix + path + ":"
                + file.lastModified() + ":" + target;
        view.setTag(key);
        Bitmap cached = CACHE.get(key);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        if (!await(key, view)) return;
        POOL.execute(() -> {
            Bitmap bitmap = null;
            try (InputStream in = new FileInputStream(file)) {
                bitmap = VaultBitmaps.decodeSampled(readAll(in), target);
            } catch (Exception ignored) {
            }
            if (bitmap != null) CACHE.put(key, bitmap);
            deliver(key, bitmap);
        });
    }

    /** Miniatura de video local (estados do WhatsApp).
     *  target: largura pretendida, em px. */
    public static void loadVideoFile(ImageView view, String path,
                                     int target) {
        if (path == null || path.isEmpty()) return;
        File file = new File(path);
        if (!file.isFile()) return;
        String key = "video:" + path + ":" + file.lastModified();
        view.setTag(key);
        Bitmap cached = CACHE.get(key);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        if (!await(key, view)) return;
        POOL.execute(() -> {
            Bitmap bitmap = null;
            android.media.MediaMetadataRetriever retriever =
                    new android.media.MediaMetadataRetriever();
            try {
                retriever.setDataSource(path);
                bitmap = retriever.getFrameAtTime(0);
                if (bitmap != null && bitmap.getWidth() > target * 2) {
                    int height = Math.max(1, bitmap.getHeight()
                            * target * 2 / bitmap.getWidth());
                    Bitmap scaled = Bitmap.createScaledBitmap(
                            bitmap, target * 2, height, true);
                    if (scaled != bitmap) bitmap.recycle();
                    bitmap = scaled;
                }
            } catch (Exception ignored) {
            } finally {
                try { retriever.release(); } catch (Exception ignored) { }
            }
            if (bitmap != null) CACHE.put(key, bitmap);
            deliver(key, bitmap);
        });
    }

    private static Bitmap fetch(String url, int targetPx) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0");
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }
            if (conn.getContentLengthLong() > MAX_COVER_BYTES) {
                return null;
            }
            try (InputStream in = conn.getInputStream()) {
                return VaultBitmaps.decodeSampled(readAll(in), targetPx);
            }
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // Capa nunca precisa de dezenas de MB: tecto contra
    // resposta enorme a encher a memoria (readAll sem limite).
    private static final long MAX_COVER_BYTES = 32L * 1024 * 1024;

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[32768];
        int read;
        long total = 0;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > MAX_COVER_BYTES) {
                throw new java.io.IOException("capa demasiado grande");
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    // Cartao de 64dp: alvo em px reais do ecra (ate ~256px em
    // xxxhdpi). inSampleSize e o maior que mantem a imagem >= alvo
    // nas duas dimensoes: nunca reduz abaixo do tamanho do cartao
    // (era isso que deixava a capa desfocada), sem guardar a
    // resolucao integral na memoria.
    private static int targetPx(ImageView view) {
        int width = view.getWidth();
        if (width > 0) return width;
        float density = view.getResources().getDisplayMetrics().density;
        return Math.max(64, Math.round(64 * density));
    }

}
