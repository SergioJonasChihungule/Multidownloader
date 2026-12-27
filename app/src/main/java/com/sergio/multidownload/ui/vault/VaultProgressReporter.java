package com.sergio.multidownload.ui.vault;

import android.app.Activity;

import com.sergio.multidownload.R;

/**
 * Publica «a encriptar... x/y\u2022 nx% \u00b7 total n%» na UI
 * sem inundar: so quando uma percentagem muda e no maximo
 * ~4x/s (100% e inicio sempre). nx% e do item atual; total
 * e de todos os bytes selecionados.
 */

public final class VaultProgressReporter {
    public static final int PROGRESS_ENCRYPT_SNACKBAR = 0;
    public static final int PROGRESS_DECRYPT_TEXT = 1;
    public static final int PROGRESS_DECRYPT_SNACKBAR = 2;

    public interface Host {
        boolean isCurrent(int generation);
        void showSnackbar(String text);
        void showProgressText(String text);
    }

    private final Activity activity;
    private final Host host;
    private final int totalItems;
    private final long totalBytes;
    private final int gen;
    private final int mode;
    private int currentItem = 1;
    private long baseBytes;
    private long itemBytes;
    private int lastItemPercent = -1;
    private int lastTotalPercent = -1;
    private long lastShownMs;

    public VaultProgressReporter(Activity activity, Host host,
                         int totalItems, long totalBytes, int gen,
                     int mode) {
            this.activity = activity;
            this.host = host;
        this.totalItems = Math.max(1, totalItems);
        this.totalBytes = totalBytes;
        this.gen = gen;
        this.mode = mode;
    }

    public void startItem(int item, long base, long bytes) {
        currentItem = item;
        baseBytes = base;
        itemBytes = bytes;
        publish(0, true);
    }

    public void bytes(long itemDone) {
        publish(itemDone, false);
    }

    public void finishItem() {
        publish(itemBytes, true);
    }

    public void finish() {
        publish(itemBytes, true);
    }

    private int percentOf(long done, long total) {
        if (total <= 0) return 0;
        return (int) Math.min(100,
                Math.max(0, done * 100 / total));
    }

    private void publish(long itemDone, boolean force) {
        int itemPercent = itemBytes > 0
                ? percentOf(itemDone, itemBytes)
                : (totalBytes > 0 ? percentOf(baseBytes
                        + itemDone, totalBytes) : 0);
        int totalPercent = totalBytes > 0
                ? percentOf(baseBytes + itemDone, totalBytes)
                : (currentItem - 1) * 100 / totalItems;
        long now = System.currentTimeMillis();
        if (!force && itemPercent == lastItemPercent
                && totalPercent == lastTotalPercent) return;
        if (!force && totalPercent < 100
                && now - lastShownMs < 250) {
            return;
        }
        lastItemPercent = itemPercent;
        lastTotalPercent = totalPercent;
        lastShownMs = now;
        final int item = currentItem;
        final int itemPct = itemPercent;
        final int totalPct = totalPercent;
        activity.runOnUiThread(() -> {
            if (!host.isCurrent(gen)) return;
            String text = activity.getString(
                    mode == PROGRESS_ENCRYPT_SNACKBAR
                    ? R.string.vault_working_progress
                    : R.string.vault_returning_progress,
                    item, totalItems, itemPct, totalPct);
            if (mode != PROGRESS_DECRYPT_TEXT) {
                host.showSnackbar(text);
            } else {
                    host.showProgressText(text);
                }
        });
    }
}
