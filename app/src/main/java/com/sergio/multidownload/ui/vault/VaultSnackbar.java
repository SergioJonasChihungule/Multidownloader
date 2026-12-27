package com.sergio.multidownload.ui.vault;

import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

/** Snackbar proprio do Cofre: progresso e resultado. */
public final class VaultSnackbar {
    private View root;
    private TextView label;
    private ProgressBar progress;
    private int token;

    public void bind(View root, TextView label,
                     ProgressBar progress) {
        this.root = root;
        this.label = label;
        this.progress = progress;
    }

    /** Snackbar proprio: progresso do Mover (fica ate
     *  terminar) e resultado no fim, depois some sozinho. */
    public void show(String text, boolean busy) {
        if (root == null || label == null) return;
        token++;
        label.setText(text);
        if (progress != null) {
            progress.setVisibility(busy
                    ? View.VISIBLE : View.GONE);
        }
        root.setVisibility(View.VISIBLE);
        root.bringToFront();
    }

    public void finish(String text) {
        if (root == null) return;
        show(text, false);
        final int current = token;
        root.postDelayed(() -> {
            if (current == token) {
                root.setVisibility(View.GONE);
            }
        }, 3500);
    }

    public void hide() {
        token++;
        if (root != null) {
            root.setVisibility(View.GONE);
        }
    }
}
