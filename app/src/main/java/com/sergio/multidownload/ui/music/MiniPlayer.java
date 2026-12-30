package com.sergio.multidownload.ui.music;

import android.app.Activity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.music.Covers;
import com.sergio.multidownload.music.Track;

/** Barra do que esta a tocar, por cima da navegacao. */
final class MiniPlayer {
    private final MusicPlayback playback;
    private final Activity activity;
    private final View bar;
    private final ImageView cover;
    private final TextView title;
    private final TextView detail;
    private final ImageButton play;
    private final ProgressBar progress;
    private String shownId = "";

    MiniPlayer(Activity activity, MusicPlayback playback,
               Runnable onOpen) {
        this.activity = activity;
        this.playback = playback;
        bar = activity.findViewById(R.id.music_mini);
        cover = activity.findViewById(R.id.mini_cover);
        title = activity.findViewById(R.id.mini_title);
        detail = activity.findViewById(R.id.mini_detail);
        play = activity.findViewById(R.id.mini_play);
        progress = activity.findViewById(R.id.mini_progress);
        LibraryAdapter.round(cover, 8 * activity.getResources()
                .getDisplayMetrics().density);
        bar.setOnClickListener(v -> onOpen.run());
        play.setOnClickListener(v -> playback.toggle());
        activity.findViewById(R.id.mini_prev)
                .setOnClickListener(v -> playback.previous());
        activity.findViewById(R.id.mini_next)
                .setOnClickListener(v -> playback.next());
    }

    boolean isVisible() { return bar.getVisibility() == View.VISIBLE; }

    int height() { return bar.getLayoutParams().height; }

    void setVisible(boolean visible) {
        bar.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    void setBottom(int margin) {
        FrameLayout.LayoutParams params =
                (FrameLayout.LayoutParams) bar.getLayoutParams();
        if (params.bottomMargin == margin) return;
        params.bottomMargin = margin;
        bar.setLayoutParams(params);
    }

    void update(Track track) {
        if (track == null) return;
        String id = Covers.stamp(track.id);
        if (!id.equals(shownId)) {
            shownId = id;
            Covers.into(cover, track, height());
            title.setText(track.title);
        }
        String artist = playback.artist();
        detail.setText(playback.isLoading()
                ? activity.getString(R.string.music_preparing)
                : artist.isEmpty() ? activity.getString(
                        R.string.music_unknown_artist) : artist);
        boolean playing = playback.isPlaying();
        play.setImageResource(playing
                ? R.drawable.ic_pause : R.drawable.ic_play);
        play.setContentDescription(activity.getString(playing
                ? R.string.menu_pause : R.string.menu_play));
        updateProgress();
    }

    void updateProgress() {
        long duration = playback.duration();
        progress.setProgress(duration <= 0 ? 0
                : (int) (playback.position() * 1000 / duration));
    }
}
