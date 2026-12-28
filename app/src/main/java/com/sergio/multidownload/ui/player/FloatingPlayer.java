package com.sergio.multidownload.ui.player;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.graphics.drawable.Icon;
import android.util.Rational;
import android.view.View;

import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.Quiet;

import java.util.Collections;

/** Video em janela flutuante (picture-in-picture), por cima das
 *  outras apps: pelo botao do leitor ou ao sair da app com o video
 *  a tocar. So para os videos dos Recentes, nunca para o Cofre. */
public final class FloatingPlayer {

    public interface Host {
        /** Video dos Recentes aberto e pronto. */
        boolean canFloat();
        boolean isPlaying();
        /** Tambem true se so uma chamada o interrompeu. */
        default boolean wantsToPlay() { return isPlaying(); }
        void togglePlay();
        /** Largura/altura, ja com a rotacao; 0 = por saber. */
        float aspect();
        View surface();
        /** A janela flutuante abriu ou voltou a app. */
        void onFloatingChanged(boolean floating);
    }

    private static final String ACTION_TOGGLE =
            "com.sergio.multidownload.FLOATING_TOGGLE";
    // Limites do Android: de 2,39:1 a 1:2,39.
    private static final float MAX_ASPECT = 2.39f;

    private final Activity activity;
    private final Host host;
    private final BroadcastReceiver toggle = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            host.togglePlay();
        }
    };
    private boolean floating;
    private String shown = "";

    public FloatingPlayer(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    public boolean isSupported() {
        return activity.getPackageManager().hasSystemFeature(
                PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    public boolean isFloating() { return floating; }

    /** Sair da app agora deixa o video na janela flutuante. */
    public boolean floatsOnLeave() {
        return isSupported() && host.canFloat() && host.wantsToPlay();
    }

    /** false se o Android nao deixou (desligado nas Definicoes). */
    public boolean enter() {
        if (!isSupported() || !host.canFloat()) return false;
        try {
            return activity.enterPictureInPictureMode(params());
        } catch (Exception e) {
            Quiet.note(e);
            return false;
        }
    }

    /** Chamar quando muda o video, a pausa ou o leitor fecha: e
     *  daqui que o Android sabe se ao sair da app flutua. */
    public void update() {
        if (!isSupported()) return;
        String now = floatsOnLeave() + ":" + host.isPlaying() + ":"
                + host.aspect() + ":" + source();
        if (now.equals(shown)) return;
        try {
            activity.setPictureInPictureParams(params());
            shown = now;
        } catch (Exception e) {
            Quiet.note(e);
        }
    }

    public void onModeChanged(boolean nowFloating) {
        if (floating == nowFloating) return;
        floating = nowFloating;
        if (floating) {
            activity.registerReceiver(toggle,
                    new IntentFilter(ACTION_TOGGLE),
                    Context.RECEIVER_NOT_EXPORTED);
        } else {
            activity.unregisterReceiver(toggle);
        }
        host.onFloatingChanged(floating);
    }

    public void release() {
        if (!floating) return;
        floating = false;
        activity.unregisterReceiver(toggle);
    }

    private PictureInPictureParams params() {
        boolean playing = host.isPlaying();
        String label = activity.getString(playing
                ? R.string.menu_pause : R.string.menu_play);
        PendingIntent intent = PendingIntent.getBroadcast(activity, 0,
                new Intent(ACTION_TOGGLE)
                        .setPackage(activity.getPackageName()),
                PendingIntent.FLAG_IMMUTABLE);
        PictureInPictureParams.Builder params =
                new PictureInPictureParams.Builder()
                        .setAutoEnterEnabled(floatsOnLeave())
                        .setActions(Collections.singletonList(
                                new RemoteAction(Icon.createWithResource(
                                        activity, playing
                                                ? R.drawable.ic_pause
                                                : R.drawable.ic_play),
                                        label, label, intent)));
        float aspect = clampAspect(host.aspect());
        if (aspect > 0) {
            params.setAspectRatio(new Rational(
                    Math.round(aspect * 1000), 1000));
        }
        Rect source = source();
        if (source != null) params.setSourceRectHint(source);
        return params.build();
    }

    /** De onde a janela sai a encolher, sem salto. */
    private Rect source() {
        Rect source = new Rect();
        return !floating && host.surface().getGlobalVisibleRect(source)
                && !source.isEmpty() ? source : null;
    }

    static float clampAspect(float aspect) {
        if (aspect <= 0) return 0;
        // Margem para o arredondamento nao passar do limite.
        float max = MAX_ASPECT - 0.01f;
        return Math.max(1 / max, Math.min(max, aspect));
    }
}
