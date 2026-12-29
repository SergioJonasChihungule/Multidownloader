package com.sergio.multidownload.ui.identify;

import com.sergio.multidownload.R;
import com.sergio.multidownload.recognize.Song;
import com.sergio.multidownload.recognize.SongListener;
import com.sergio.multidownload.ui.ThumbLoader;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;

/** Identificar musica: ouve um trecho pelo microfone e mostra o titulo
 *  e o artista. */
public final class IdentifyController {
    public static final int PERMISSION_REQUEST = 8;

    public interface Host {
        /** Vai comecar a ouvir: a app nao pode tocar por cima. */
        void onListening();
        void playSong(Song song);
    }

    private final Activity activity;
    private final Host host;
    private Dialog dialog;
    private SongListener listener;
    private View pulse;
    private View microphone;
    private ImageView cover;
    private TextView title;
    private TextView artist;
    private TextView album;
    private TextView again;
    private TextView action;
    private TextView close;

    public IdentifyController(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    public void open() {
        if (dialog != null) return;
        View view = LayoutInflater.from(activity)
                .inflate(R.layout.dialog_identify, null);
        pulse = view.findViewById(R.id.identify_pulse);
        microphone = view.findViewById(R.id.identify_microphone);
        cover = view.findViewById(R.id.identify_cover);
        cover.setClipToOutline(true);
        title = view.findViewById(R.id.identify_title);
        artist = view.findViewById(R.id.identify_artist);
        album = view.findViewById(R.id.identify_album);
        again = view.findViewById(R.id.identify_again);
        action = view.findViewById(R.id.identify_action);
        close = view.findViewById(R.id.identify_close);
        again.setOnClickListener(v -> begin());
        close.setOnClickListener(v -> close());
        dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(view);
        dialog.setOnDismissListener(d -> {
            stopListening();
            dialog = null;
        });
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(
                    new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        begin();
        dialog.show();
        if (window != null) {
            window.setLayout((int) (activity.getResources()
                            .getDisplayMetrics().widthPixels * 0.9),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    public void close() {
        if (dialog != null) dialog.dismiss();
    }

    /** Fora do ecra o Android corta o microfone. */
    public void onStop() {
        if (listener != null) close();
    }

    public void onPermissionResult() {
        if (dialog == null) return;
        if (allowed()) {
            listen();
        } else {
            showNoPermission();
        }
    }

    private boolean allowed() {
        return activity.checkSelfPermission(
                Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void begin() {
        if (allowed()) {
            listen();
            return;
        }
        showMessage(R.string.identify_permission,
                R.string.identify_permission_detail);
        action.setVisibility(View.GONE);
        activity.requestPermissions(new String[]{
                Manifest.permission.RECORD_AUDIO}, PERMISSION_REQUEST);
    }

    private void showNoPermission() {
        showMessage(R.string.identify_permission,
                R.string.identify_permission_detail);
        // Recusada de vez, o Android ja nao volta a perguntar.
        boolean canAsk = activity.shouldShowRequestPermissionRationale(
                Manifest.permission.RECORD_AUDIO);
        setAction(canAsk ? R.string.identify_allow
                : R.string.identify_settings, canAsk ? this::begin
                : () -> {
                    close();
                    activity.startActivity(new Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package",
                                    activity.getPackageName(), null)));
                });
    }

    private void listen() {
        stopListening();
        host.onListening();
        showMessage(R.string.identify_listening,
                R.string.identify_listening_detail);
        action.setVisibility(View.GONE);
        close.setText(R.string.cancel);
        pulse.setVisibility(View.VISIBLE);
        listener = new SongListener(new SongListener.Listener() {
            @Override public void onLevel(float level) {
                float scale = 1f + 0.5f * level;
                pulse.animate().scaleX(scale).scaleY(scale)
                        .setDuration(120).start();
            }
            @Override public void onFound(Song song) {
                listener = null;
                showSong(song);
            }
            @Override public void onFailed(SongListener.Failure failure) {
                listener = null;
                showFailure(failure);
            }
        });
        listener.start();
    }

    private void stopListening() {
        if (listener != null) listener.stop();
        listener = null;
    }

    private void showSong(Song song) {
        pulse.setVisibility(View.INVISIBLE);
        cover.setImageDrawable(null);
        if (!song.cover.isEmpty()) {
            microphone.setVisibility(View.GONE);
            cover.setVisibility(View.VISIBLE);
            ThumbLoader.load(cover, song.cover, null, 480);
        }
        title.setText(song.title);
        artist.setText(song.artist);
        album.setText(song.album);
        album.setVisibility(song.album.isEmpty()
                ? View.GONE : View.VISIBLE);
        again.setVisibility(View.VISIBLE);
        close.setText(R.string.identify_close);
        setAction(R.string.identify_search, () -> {
            close();
            host.playSong(song);
        });
    }

    private void showFailure(SongListener.Failure failure) {
        showMessage(title(failure), detail(failure));
        setAction(R.string.identify_retry, this::begin);
    }

    static int title(SongListener.Failure failure) {
        switch (failure) {
            case SILENCE: return R.string.identify_silence;
            case MICROPHONE: return R.string.identify_microphone;
            case NETWORK: return R.string.identify_network;
            case BUSY: return R.string.identify_busy;
            default: return R.string.identify_not_found;
        }
    }

    static int detail(SongListener.Failure failure) {
        switch (failure) {
            case SILENCE: return R.string.identify_silence_detail;
            case MICROPHONE: return R.string.identify_microphone_detail;
            case NETWORK: return R.string.identify_network_detail;
            case BUSY: return R.string.identify_busy_detail;
            default: return R.string.identify_not_found_detail;
        }
    }

    private void showMessage(int text, int detail) {
        cover.setVisibility(View.GONE);
        album.setVisibility(View.GONE);
        again.setVisibility(View.GONE);
        pulse.setVisibility(View.INVISIBLE);
        microphone.setVisibility(View.VISIBLE);
        title.setText(text);
        artist.setText(detail);
        close.setText(R.string.identify_close);
    }

    private void setAction(int text, Runnable run) {
        action.setText(text);
        action.setOnClickListener(v -> run.run());
        action.setVisibility(View.VISIBLE);
    }
}
