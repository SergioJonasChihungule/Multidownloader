package com.sergio.multidownload.ui.player;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.media.ExifInterface;
import android.os.Handler;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;

import java.io.File;

/** Imagens do leitor do Cofre: descodificar fora da UI,
 *  crossfade suave sobre a anterior, pinch zoom e deslizar
 *  entre imagens. Extraido de VaultPlayerController sem
 *  mudar comportamento. */
public final class ImageViewer {

    public interface Host {
        void openPanel(String title, int index, int count,
                       boolean image);
        void setDecryptLoading(boolean loading);
        boolean decryptLoading();
        void releasePlayer();
        void prepareImageSurface();
        boolean isVisible();
        boolean imageMode();
        boolean locked();
        boolean controlsVisible();
        void setControlsVisible(boolean visible);
        void toggleControls();
        void showUnlockButton();
        void scheduleHide();
        void onNavigate(int delta);
        int index();
        int count();
        void toastFailed();
    }

    private final Activity activity;
    private final Handler handler;
    private final Host host;
    private View panel;
    private ImageView imageView;
    /** Imagem anterior por baixo durante o crossfade. */
    private ImageView imageBehind;
    private View loadingView;
    private ImageButton imagePrev;
    private ImageButton imageNext;
    private Bitmap imageBitmap;
    private Bitmap behindBitmap;
    private int loadToken;
    private int transitionToken;

    public ImageViewer(Activity activity, Handler handler,
                       Host host) {
        this.activity = activity;
        this.handler = handler;
        this.host = host;
    }

    public void bind(View panel, ImageView imageView,
                     ImageView imageBehind, View loadingView,
                     ImageButton imagePrev,
                     ImageButton imageNext) {
        this.panel = panel;
        this.imageView = imageView;
        this.imageBehind = imageBehind;
        this.loadingView = loadingView;
        this.imagePrev = imagePrev;
        this.imageNext = imageNext;
    }

    public boolean hasImage() { return imageBitmap != null; }

    /** Descodificacao pendente ja nao vale. */
    public void invalidateLoad() { loadToken++; }

    public void invalidateAll() {
        loadToken++;
        transitionToken++;
    }

    public void show(File file, String title, int index, int count) {
        host.openPanel(title, index, count, true);
        host.setDecryptLoading(false);
        host.releasePlayer();
        host.prepareImageSurface();
        imageView.setVisibility(View.VISIBLE);
        // Sem imagem anterior (primeira): spinner ate descodificar.
        // Com anterior: ela fica visivel, sem spinner nem flash.
        loadingView.setVisibility(imageBitmap == null
                ? View.VISIBLE : View.GONE);
        if (imageBitmap == null) loadingView.bringToFront();
        // Descodificar fora da UI thread: nao bloqueia a
        // transicao (era o "picado"). O token descarta o
        // resultado se entretanto navegar/fechar/trancar; o
        // temporario pode ser apagado pelo VaultController
        // nesse caso e a descodificacao simplesmente falha.
        final int token = ++loadToken;
        new Thread(() -> {
            Bitmap bitmap = decodeImage(file);
            handler.post(() -> {
                if (token != loadToken || !host.isVisible()
                        || !host.imageMode()) {
                    if (bitmap != null && bitmap != imageBitmap
                            && bitmap != behindBitmap
                            && !bitmap.isRecycled()) {
                        bitmap.recycle();
                    }
                    return;
                }
                applyImage(bitmap);
            });
        }).start();
    }

    /** Poe a imagem nova com crossfade sobre a anterior (que
     *  fica opaca por baixo: nunca se ve o fundo preto). */
    private void applyImage(Bitmap bitmap) {
        loadingView.setVisibility(View.GONE);
        if (bitmap == null) {
            clear();
            host.toastFailed();
            host.setControlsVisible(true);
            return;
        }
        Bitmap old = imageBitmap;
        clearBehind();
        if (old != null && old != bitmap) {
            behindBitmap = old;
            imageBehind.setImageBitmap(old);
            imageBehind.setImageMatrix(
                    new Matrix(imageView.getImageMatrix()));
            imageBehind.setAlpha(1f);
            imageBehind.setVisibility(View.VISIBLE);
        }
        imageBitmap = bitmap;
        imageView.setImageBitmap(bitmap);
        imageView.setVisibility(View.VISIBLE);
        fitImage();
        if (imageView.getWidth() <= 0) panel.post(this::fitImage);
        int token = ++transitionToken;
        imageView.animate().cancel();
        imageView.setAlpha(0f);
        imageView.animate().alpha(1f)
                .setDuration(old != null ? 240 : 180)
                .withEndAction(() -> finishImageTransition(token))
                .start();
        if (old != null && !host.controlsVisible()) {
            // A deslizar com controlos escondidos: ficam
            // escondidos, sem piscar a cada imagem.
            imagePrev.setVisibility(View.GONE);
            imageNext.setVisibility(View.GONE);
        } else {
            host.setControlsVisible(true);
        }
    }

    private void finishImageTransition(int token) {
        if (token != transitionToken) return;
        imageView.setAlpha(1f);
        clearBehind();
    }

    private void clearBehind() {
        if (imageBehind != null) {
            imageBehind.setVisibility(View.GONE);
            imageBehind.setImageBitmap(null);
        }
        if (behindBitmap != null && behindBitmap != imageBitmap
                && !behindBitmap.isRecycled()) {
            behindBitmap.recycle();
        }
        behindBitmap = null;
    }

    private Bitmap decodeImage(File file) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        int sample = 1;
        int maxDim = 3072;
        while (Math.max(bounds.outWidth, bounds.outHeight)
                / sample > maxDim) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        Bitmap bitmap = BitmapFactory.decodeFile(
                file.getAbsolutePath(), options);
        if (bitmap == null) return null;
        try {
            ExifInterface exif = new ExifInterface(
                    file.getAbsolutePath());
            int orientation = exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL);
            int degrees = orientation
                    == ExifInterface.ORIENTATION_ROTATE_90 ? 90
                    : orientation
                            == ExifInterface.ORIENTATION_ROTATE_180
                            ? 180
                            : orientation == ExifInterface
                                    .ORIENTATION_ROTATE_270
                                    ? 270 : 0;
            if (degrees != 0) {
                Matrix matrix = new Matrix();
                matrix.postRotate(degrees);
                Bitmap rotated = Bitmap.createBitmap(bitmap, 0, 0,
                        bitmap.getWidth(), bitmap.getHeight(),
                        matrix, true);
                if (rotated != bitmap) bitmap.recycle();
                bitmap = rotated;
            }
        } catch (Exception ignored) {
        }
        return bitmap;
    }

    public void clear() {
        transitionToken++;
        if (imageView != null) {
            imageView.animate().cancel();
            imageView.setAlpha(1f);
            imageView.setImageBitmap(null);
        }
        clearBehind();
        if (imageBitmap != null && !imageBitmap.isRecycled()) {
            imageBitmap.recycle();
        }
        imageBitmap = null;
    }

    private float baseScale() {
        if (imageBitmap == null || imageView.getWidth() <= 0) {
            return 1f;
        }
        return Math.min(
                (float) imageView.getWidth()
                        / imageBitmap.getWidth(),
                (float) imageView.getHeight()
                        / imageBitmap.getHeight());
    }

    public void fitImage() {
        if (imageBitmap == null || imageView.getWidth() <= 0
                || imageView.getHeight() <= 0) {
            return;
        }
        float scale = baseScale();
        Matrix matrix = new Matrix();
        matrix.setScale(scale, scale);
        matrix.postTranslate(
                (imageView.getWidth()
                        - imageBitmap.getWidth() * scale) / 2f,
                (imageView.getHeight()
                        - imageBitmap.getHeight() * scale) / 2f);
        imageView.setImageMatrix(matrix);
    }

    private float currentScale() {
        float[] values = new float[9];
        imageView.getImageMatrix().getValues(values);
        return values[Matrix.MSCALE_X];
    }

    private void clampImage() {
        if (imageBitmap == null) return;
        Matrix matrix = new Matrix(imageView.getImageMatrix());
        RectF rect = new RectF(0, 0, imageBitmap.getWidth(),
                imageBitmap.getHeight());
        matrix.mapRect(rect);
        float dx = 0;
        float dy = 0;
        float vw = imageView.getWidth();
        float vh = imageView.getHeight();
        if (rect.width() <= vw) {
            dx = (vw - rect.width()) / 2f - rect.left;
        } else if (rect.left > 0) {
            dx = -rect.left;
        } else if (rect.right < vw) {
            dx = vw - rect.right;
        }
        if (rect.height() <= vh) {
            dy = (vh - rect.height()) / 2f - rect.top;
        } else if (rect.top > 0) {
            dy = -rect.top;
        } else if (rect.bottom < vh) {
            dy = vh - rect.bottom;
        }
        matrix.postTranslate(dx, dy);
        imageView.setImageMatrix(matrix);
    }

    public void bindGestures() {
        ScaleGestureDetector scaleDetector =
                new ScaleGestureDetector(activity,
                        new ScaleGestureDetector
                                .SimpleOnScaleGestureListener() {
                            @Override
                            public boolean onScale(
                                    ScaleGestureDetector detector) {
                                if (host.locked() || imageBitmap == null) {
                                    return true;
                                }
                                float base = baseScale();
                                float current = currentScale();
                                float factor = detector
                                        .getScaleFactor();
                                float target = PlayerFormat.clamp(current * factor,
                                        base, base * 5f);
                                factor = target / current;
                                Matrix matrix = new Matrix(
                                        imageView.getImageMatrix());
                                matrix.postScale(factor, factor,
                                        detector.getFocusX(),
                                        detector.getFocusY());
                                imageView.setImageMatrix(matrix);
                                clampImage();
                                return true;
                            }
                        });
        GestureDetector detector = new GestureDetector(activity,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onSingleTapConfirmed(
                            MotionEvent e) {
                        host.toggleControls();
                        return true;
                    }

                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        if (host.locked() || imageBitmap == null) {
                            if (host.locked()) host.showUnlockButton();
                            return true;
                        }
                        float base = baseScale();
                        if (currentScale() > base * 1.05f) {
                            fitImage();
                        } else {
                            Matrix matrix = new Matrix(
                                    imageView.getImageMatrix());
                            matrix.postScale(2.5f, 2.5f,
                                    e.getX(), e.getY());
                            imageView.setImageMatrix(matrix);
                            clampImage();
                        }
                        host.scheduleHide();
                        return true;
                    }
                });
        imageView.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private float downY;
            private float lastX;
            private float lastY;
            private boolean pinching;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (host.decryptLoading()) return true;
                scaleDetector.onTouchEvent(e);
                detector.onTouchEvent(e);
                float density = activity.getResources()
                        .getDisplayMetrics().density;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = lastX = e.getX();
                        downY = lastY = e.getY();
                        pinching = false;
                        return true;
                    case MotionEvent.ACTION_POINTER_DOWN:
                        pinching = true;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!host.locked() && !pinching
                                && e.getPointerCount() == 1
                                && imageBitmap != null
                                && currentScale()
                                        > baseScale() * 1.05f) {
                            Matrix matrix = new Matrix(
                                    imageView.getImageMatrix());
                            matrix.postTranslate(
                                    e.getX() - lastX,
                                    e.getY() - lastY);
                            imageView.setImageMatrix(matrix);
                            clampImage();
                        }
                        lastX = e.getX();
                        lastY = e.getY();
                        return true;
                    case MotionEvent.ACTION_UP: {
                        float dx = e.getX() - downX;
                        float dy = e.getY() - downY;
                        if (!host.locked() && !pinching
                                && imageBitmap != null
                                && currentScale()
                                        <= baseScale() * 1.05f
                                && Math.abs(dx) > 70 * density
                                && Math.abs(dx)
                                        > Math.abs(dy) * 1.5f) {
                            // Deslizar entre imagens.
                            if (dx < 0 && host.index() < host.count() - 1) {
                                host.onNavigate(1);
                            } else if (dx > 0 && host.index() > 0) {
                                host.onNavigate(-1);
                            }
                        } else {
                            host.scheduleHide();
                        }
                        pinching = false;
                        return true;
                    }
                    case MotionEvent.ACTION_CANCEL:
                        pinching = false;
                        return true;
                    default:
                        return true;
                }
            }
        });
    }
}
