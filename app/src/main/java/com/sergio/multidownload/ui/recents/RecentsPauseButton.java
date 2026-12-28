package com.sergio.multidownload.ui.recents;

import android.app.Activity;
import android.os.Handler;
import android.view.View;

import com.sergio.multidownload.R;
import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.download.engine.YtDlpService;
import com.sergio.multidownload.utils.ProgressUtils;

/** Botao pause/resume do cartao dos Recentes. Extraido de
 *  RecentsController sem mudar comportamento. */
public final class RecentsPauseButton {

    public interface Host {
        boolean selectionMode();
        int dp(int value);
        Handler uiHandler();
        void invalidate();
        void refresh();
    }

    private final Activity activity;
    private final Host host;

    public RecentsPauseButton(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    // Botao pause/resume do cartao: vetor ic_pause a
    // descarregar, ic_play pausado, gone nos outros estados. O clique le o estado
    // fresco (o cartao pode ter sido construido antes).
    public void bind(View card, long itemId, String status) {
        android.widget.ImageButton pause =
                card.findViewById(R.id.item_pause);
        if (pause == null) return;
        boolean downloading = canPause(status);
        boolean paused = !downloading && status.startsWith("Pausado");
        // Em selecao o pause fica escondido: o refresh rapido
        // (300 ms) chama isto sem reinflar e reponha o botao
        // no cartao ativo a meio da selecao.
        pause.setVisibility((downloading || paused)
                && !host.selectionMode() ? View.VISIBLE : View.GONE);
        pause.setImageResource(paused
                ? R.drawable.ic_play : R.drawable.ic_pause);
        pause.setContentDescription(activity.getString(paused
                ? R.string.menu_resume : R.string.menu_pause));
        // Toque de 48dp sem inflar o cartao: botao visual de
        // 32dp na linha do detalhe, area expandida 8dp/lado.
        if (pause.getTag() == null
                && pause.getParent() instanceof View) {
            pause.setTag(Boolean.TRUE);
            View row = (View) pause.getParent();
            pause.post(() -> {
                android.graphics.Rect rect =
                        new android.graphics.Rect();
                pause.getHitRect(rect);
                int extra = host.dp(8);
                rect.left -= extra;
                rect.top -= extra;
                rect.right += extra;
                rect.bottom += extra;
                row.setTouchDelegate(
                        new android.view.TouchDelegate(rect, pause));
            });
        }
        pause.setOnClickListener(v -> {
            String fresh = DownloadStore.statusOf(activity, itemId);
            if (canPause(fresh)) {
                send("pause", itemId);
            } else if (fresh.startsWith("Pausado")) {
                send("resume", itemId);
            }
            host.invalidate();
            host.uiHandler().postDelayed(host::refresh, 350);
        });
    }

    /** A aguardar pela ligacao tambem se pausa: deixa de retomar
     *  sozinho. */
    static boolean canPause(String status) {
        return status.startsWith("A descarregar")
                || ProgressUtils.isWaitingNetwork(status);
    }

    public void send(String action, long itemId) {
        android.content.Intent intent = new android.content.Intent(
                activity, YtDlpService.class);
        intent.setAction(action);
        intent.putExtra("pause_id", itemId);
        if (android.os.Build.VERSION.SDK_INT
                >= android.os.Build.VERSION_CODES.O) {
            activity.startForegroundService(intent);
        } else {
            activity.startService(intent);
        }
    }
}
