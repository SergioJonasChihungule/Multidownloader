package com.sergio.multidownload.ui.music;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.view.Menu;
import android.view.View;
import android.widget.ImageButton;
import android.widget.PopupMenu;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.media3.common.Player;

import com.sergio.multidownload.utils.Lang;
import com.sergio.multidownload.R;
import com.sergio.multidownload.music.CoverColor;
import com.sergio.multidownload.music.Covers;
import com.sergio.multidownload.music.LyricsLoader;
import com.sergio.multidownload.music.MusicService;
import com.sergio.multidownload.music.MusicSettings;
import com.sergio.multidownload.music.MusicStore;
import com.sergio.multidownload.music.SleepTimer;
import com.sergio.multidownload.music.Track;
import com.sergio.multidownload.ui.MainActivity;
import com.sergio.multidownload.utils.FormatUtils;

import java.util.List;
import java.util.Locale;

/** Ecra «A tocar»: capa, letra ou fila em cima e os controlos
 *  sempre em baixo. */
final class NowPlayingController {
    private static final int COVER = 0;
    private static final int LYRICS = 1;
    private static final int QUEUE = 2;
    private static final int[] TIMER_MINUTES = {15, 30, 45, 60};
    private static final int[] FADES = {0, 2, 4, 6, 10};
    private static final float[] SPEEDS =
            {0.5f, 0.75f, 0.9f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f};
    private static final int MENU_FADE = 100;
    private static final int MENU_LEVEL = 101;
    private static final int MENU_STOP = 102;

    private final MainActivity activity;
    private final MusicPlayback playback;
    private final MusicStore store;
    private final MusicSettings settings;
    private final MusicActions actions;
    private final Runnable onVisibility;
    private final View panel;
    private final FlowingBackground flow;
    private final TextView state;
    private final TextView title;
    private final TextView artist;
    private final TextView position;
    private final TextView duration;
    private final SeekBar seek;
    private final ImageButton play;
    private final ImageButton heart;
    private final ImageButton shuffle;
    private final ImageButton repeat;
    private final View loading;
    private final CoverView cover;
    private final LyricsView lyrics;
    private final View queueBox;
    private final TextView queueCount;
    private final DragListView queueList;
    private final QueueAdapter queue;
    private final TextView showLyrics;
    private final TextView showQueue;
    private final TextView timer;
    private final TextView speed;
    private int mode = COVER;
    private boolean fromOutside;
    private String shownId = "";
    private String lyricsId = "";
    private boolean lyricsMissing;
    private boolean seeking;

    NowPlayingController(MainActivity activity, MusicPlayback playback,
                         MusicStore store, MusicSettings settings,
                         MusicActions actions, Runnable onVisibility) {
        this.activity = activity;
        this.playback = playback;
        this.store = store;
        this.settings = settings;
        this.actions = actions;
        this.onVisibility = onVisibility;
        panel = activity.findViewById(R.id.np_panel);
        flow = new FlowingBackground(activity.getColor(R.color.bg));
        panel.setBackground(flow);
        state = activity.findViewById(R.id.np_state);
        title = activity.findViewById(R.id.np_title);
        artist = activity.findViewById(R.id.np_artist);
        position = activity.findViewById(R.id.np_position);
        duration = activity.findViewById(R.id.np_duration);
        seek = activity.findViewById(R.id.np_seek);
        play = activity.findViewById(R.id.np_play);
        heart = activity.findViewById(R.id.np_heart);
        shuffle = activity.findViewById(R.id.np_shuffle);
        repeat = activity.findViewById(R.id.np_repeat);
        loading = activity.findViewById(R.id.np_loading);
        cover = activity.findViewById(R.id.np_cover);
        lyrics = activity.findViewById(R.id.np_lyrics);
        queueBox = activity.findViewById(R.id.np_queue);
        queueCount = activity.findViewById(R.id.np_queue_count);
        queueList = activity.findViewById(R.id.np_queue_list);
        showLyrics = activity.findViewById(R.id.np_show_lyrics);
        showQueue = activity.findViewById(R.id.np_show_queue);
        timer = activity.findViewById(R.id.np_timer);
        speed = activity.findViewById(R.id.np_speed);
        queue = new QueueAdapter(activity, queueList, playback::remove);
        title.setSelected(true); // texto comprido passa a andar
        bindControls();
        bindStage();
    }

    private void bindControls() {
        activity.findViewById(R.id.np_close)
                .setOnClickListener(v -> close());
        activity.findViewById(R.id.np_menu)
                .setOnClickListener(this::showMenu);
        activity.findViewById(R.id.np_prev)
                .setOnClickListener(v -> playback.previous());
        activity.findViewById(R.id.np_next)
                .setOnClickListener(v -> playback.next());
        activity.findViewById(R.id.np_equalizer).setOnClickListener(
                v -> EqualizerDialog.show(activity, settings));
        play.setOnClickListener(v -> playback.toggle());
        shuffle.setOnClickListener(v -> playback.toggleShuffle());
        repeat.setOnClickListener(v -> playback.cycleRepeat());
        heart.setOnClickListener(v -> {
            Track track = playback.current();
            if (track != null) store.toggleFavourite(track);
        });
        showLyrics.setOnClickListener(v ->
                setMode(mode == LYRICS ? COVER : LYRICS));
        showQueue.setOnClickListener(v ->
                setMode(mode == QUEUE ? COVER : QUEUE));
        timer.setOnClickListener(v -> showTimer());
        speed.setOnClickListener(v -> showSpeed());
        seek.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(
                            SeekBar bar, int progress, boolean user) {
                        if (user) position.setText(time(
                                playback.duration() * progress / 1000));
                    }
                    @Override public void onStartTrackingTouch(
                            SeekBar bar) {
                        seeking = true;
                    }
                    @Override public void onStopTrackingTouch(
                            SeekBar bar) {
                        seeking = false;
                        playback.seekTo(playback.duration()
                                * bar.getProgress() / 1000);
                    }
                });
    }

    private void bindStage() {
        cover.setOnClickListener(v -> setMode(LYRICS));
        cover.setListener(new CoverView.Listener() {
            @Override public void onSwipe(int direction) {
                if (direction > 0) {
                    playback.next();
                } else {
                    playback.previous();
                }
            }
            @Override public void onPullDown() { close(); }
        });
        lyrics.setOnSeek(playback::seekTo);
        queueList.setAdapter(queue);
        queueList.setOnItemClickListener((list, view, index, id) -> {
            if (index == playback.index()) {
                playback.toggle();
            } else {
                playback.skipTo(index);
            }
        });
        queueList.setListener(new DragListView.Listener() {
            @Override public void onDrag(int from, int to) {
                queue.swap(from, to);
            }
            @Override public void onDrop(int from, int to) {
                playback.move(from, to);
                update();
            }
        });
        activity.findViewById(R.id.np_queue_save).setOnClickListener(
                v -> actions.createList(playback.queue()));
    }

    // --------------------------------------------------- mostrar

    boolean isVisible() { return panel.getVisibility() == View.VISIBLE; }

    void setInsets(int top, int bottom) {
        panel.setPadding(0, top, 0, bottom);
    }

    void open() {
        if (isVisible()) return;
        panel.setVisibility(View.VISIBLE);
        panel.setTranslationY(activity.dp(160));
        panel.setAlpha(0);
        panel.animate().translationY(0).alpha(1).setDuration(180);
        update();
        onVisibility.run();
    }

    void close() {
        if (!isVisible()) return;
        panel.animate().cancel();
        panel.setVisibility(View.GONE);
        setMode(COVER);
        fromOutside = false;
        onVisibility.run();
    }

    /** Aberto a partir de outra app: voltar regressa a ela. */
    void openFromOutside() {
        open();
        fromOutside = true;
    }

    /** Letra ou fila aberta volta a capa; depois fecha. */
    void onBack() {
        if (mode != COVER) {
            setMode(COVER);
        } else {
            boolean goBack = fromOutside;
            close();
            if (goBack) activity.moveTaskToBack(true);
        }
    }

    private void setMode(int next) {
        mode = next;
        cover.setVisibility(mode == COVER ? View.VISIBLE : View.GONE);
        lyrics.setVisibility(mode == LYRICS ? View.VISIBLE : View.GONE);
        queueBox.setVisibility(mode == QUEUE ? View.VISIBLE : View.GONE);
        tint(showLyrics, mode == LYRICS);
        tint(showQueue, mode == QUEUE);
        if (mode == LYRICS) {
            // Sem rede ha pouco? Abrir a letra volta a tentar.
            if (lyricsMissing) lyricsId = "";
            loadLyrics();
            lyrics.setPosition(playback.position());
        }
        if (mode == QUEUE) {
            updateQueue();
            queueList.setSelection(Math.max(0, playback.index() - 1));
        }
    }

    void update() {
        Track track = playback.current();
        if (!isVisible()) return;
        if (track == null) {
            close();
            return;
        }
        if (!Covers.stamp(track.id).equals(shownId)) showTrack(track);
        String name = playback.artist();
        artist.setText(name.isEmpty() ? activity.getString(
                R.string.music_unknown_artist) : name);
        boolean playing = playback.isPlaying();
        boolean preparing = playback.isLoading();
        state.setText(preparing ? R.string.music_preparing
                : playing ? R.string.music_now_playing
                : R.string.music_paused);
        loading.setVisibility(preparing ? View.VISIBLE : View.GONE);
        play.setImageResource(playing
                ? R.drawable.ic_pause : R.drawable.ic_play);
        play.setContentDescription(activity.getString(playing
                ? R.string.menu_pause : R.string.menu_play));
        updateHeart(track);
        boolean shuffled = playback.isShuffled();
        tint(shuffle, shuffled);
        shuffle.setContentDescription(activity.getString(shuffled
                ? R.string.music_shuffle_on
                : R.string.music_shuffle_off));
        int repeating = playback.repeatMode();
        repeat.setImageResource(repeating == Player.REPEAT_MODE_ONE
                ? R.drawable.ic_repeat_one
                : R.drawable.ic_player_repeat);
        repeat.setContentDescription(activity.getString(
                repeating == Player.REPEAT_MODE_ONE
                        ? R.string.music_repeat_one
                        : repeating == Player.REPEAT_MODE_ALL
                                ? R.string.music_repeat_all
                                : R.string.music_repeat_off));
        tint(repeat, repeating != Player.REPEAT_MODE_OFF);
        if (mode == QUEUE) updateQueue();
        if (mode == LYRICS) loadLyrics();
        updateProgress();
    }

    private void showTrack(Track track) {
        String id = Covers.stamp(track.id);
        shownId = id;
        title.setText(track.title);
        if (!id.equals(lyricsId)) {
            // A resposta da musica anterior ja nao conta.
            lyricsId = "";
            lyricsMissing = false;
            cover.setLabel(null);
        }
        Covers.get(track, 900, bitmap -> {
            if (!id.equals(shownId)) return;
            cover.setBitmap(bitmap);
            int base = activity.getColor(R.color.bg);
            int text = activity.getColor(R.color.text_secondary);
            int[] colors = bitmap == null
                    ? new int[]{activity.getColor(R.color.nav_selected)}
                    : Covers.palette(bitmap, 3);
            // Tao fortes quanto o texto do tema deixar.
            for (int i = 0; i < colors.length; i++) {
                colors[i] = CoverColor.readable(
                        base, colors[i], text, 4.5);
            }
            flow.setColors(colors);
        });
    }

    void updateHeart() {
        Track track = playback.current();
        if (track != null) updateHeart(track);
    }

    private void updateHeart(Track track) {
        boolean favourite = store.isFavourite(track.id);
        heart.setImageResource(favourite
                ? R.drawable.ic_heart_filled : R.drawable.ic_heart);
        heart.setImageTintList(ColorStateList.valueOf(
                activity.getColor(favourite ? R.color.error
                        : R.color.text_primary)));
        heart.setContentDescription(activity.getString(favourite
                ? R.string.music_unfavourite
                : R.string.music_favourite));
    }

    private void updateQueue() {
        if (queueList.isDragging()) return;
        List<Track> tracks = playback.queue();
        queue.show(tracks, playback.index());
        queueCount.setText(activity.getResources().getQuantityString(
                R.plurals.music_count, tracks.size(), tracks.size()));
    }

    /** Chamado varias vezes por segundo com o ecra aberto. */
    void updateProgress() {
        if (!isVisible()) return;
        long total = playback.duration();
        long now = playback.position();
        if (!seeking) {
            seek.setProgress(total <= 0 ? 0
                    : (int) (now * 1000 / total));
            write(position, time(now));
        }
        seek.setSecondaryProgress(total <= 0 ? 0
                : (int) (playback.buffered() * 1000 / total));
        write(duration, time(total));
        if (mode == LYRICS) {
            lyrics.setPosition(now);
        } else if (total > 0 && !playback.isLoading()) {
            // Para a etiqueta da capa. So com a duracao e o artista
            // ja lidos: sem eles podia vir a letra de outra musica.
            loadLyrics();
        }
        float rate = playback.speed();
        write(speed, rate == 1f
                ? activity.getString(R.string.music_speed)
                : speedLabel(rate));
        tint(speed, rate != 1f);
        write(timer, SleepTimer.isEndOfTrack()
                ? activity.getString(R.string.music_timer_end)
                : SleepTimer.isActive()
                        ? time(SleepTimer.remainingMs() + 999)
                        : activity.getString(R.string.music_timer));
        tint(timer, SleepTimer.isActive());
    }

    /** Sem texto novo, nao se volta a medir o ecra. */
    private static void write(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }

    private void loadLyrics() {
        Track track = playback.current();
        String id = track == null ? "" : Covers.stamp(track.id);
        if (track == null || id.equals(lyricsId)) return;
        lyricsId = id;
        lyricsMissing = false;
        lyrics.showMessage(R.string.music_lyrics_loading);
        Track named = track.artist.isEmpty()
                ? new Track(track.id, track.title, playback.artist(),
                        track.album, track.durationMs, track.added)
                : track;
        LyricsLoader.load(activity, named, playback.duration(),
                found -> {
                    if (!id.equals(lyricsId)) return;
                    lyricsMissing = found == null;
                    cover.setLabel(found != null && found.synced
                            ? activity.getString(
                                    R.string.music_lyrics_synced)
                            : null);
                    if (found == null) {
                        lyrics.showMessage(R.string.music_lyrics_none);
                    } else {
                        lyrics.show(found);
                        lyrics.setPosition(playback.position());
                    }
                });
    }

    private void tint(TextView view, boolean on) {
        int color = activity.getColor(on ? R.color.nav_selected
                : R.color.text_secondary);
        if (view.getCurrentTextColor() == color
                && view.getCompoundDrawableTintList() != null
                && view.getCompoundDrawableTintList()
                        .getDefaultColor() == color) return;
        view.setTextColor(color);
        view.setCompoundDrawableTintList(ColorStateList.valueOf(color));
    }

    private void tint(ImageButton view, boolean on) {
        view.setImageTintList(ColorStateList.valueOf(activity.getColor(
                on ? R.color.nav_selected : R.color.text_secondary)));
    }

    private static String time(long ms) {
        return FormatUtils.formatDuration(ms / 1000);
    }

    // --------------------------------------------------- opcoes

    private void showMenu(View anchor) {
        Track track = playback.current();
        if (track == null) return;
        PopupMenu popup = new PopupMenu(activity, anchor);
        Menu menu = popup.getMenu();
        actions.addListItem(menu);
        actions.addFileItems(menu, track);
        menu.add(0, MENU_FADE, 2, R.string.music_fade);
        menu.add(0, MENU_LEVEL, 2, R.string.music_same_volume)
                .setCheckable(true)
                .setChecked(settings.sameVolume());
        menu.add(0, MENU_STOP, 2, R.string.music_stop);
        popup.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == MENU_FADE) {
                showFade();
            } else if (item.getItemId() == MENU_LEVEL) {
                settings.setSameVolume(!settings.sameVolume());
                MusicService.refreshSettings();
            } else if (item.getItemId() == MENU_STOP) {
                playback.stop();
            } else {
                actions.onFileItem(item.getItemId(), track);
            }
            return true;
        });
        popup.show();
    }

    private void showTimer() {
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.music_timer_title)
                .setItems(R.array.music_timer_options, (d, which) -> {
                    if (which < TIMER_MINUTES.length) {
                        SleepTimer.start(TIMER_MINUTES[which]);
                    } else {
                        SleepTimer.startEndOfTrack();
                    }
                    updateProgress();
                })
                .setNegativeButton(R.string.cancel, null);
        if (SleepTimer.isActive()) {
            dialog.setPositiveButton(R.string.music_timer_off,
                    (d, w) -> {
                        SleepTimer.cancel();
                        updateProgress();
                    });
        }
        dialog.show();
    }

    private void showSpeed() {
        String[] labels = new String[SPEEDS.length];
        int chosen = -1;
        for (int i = 0; i < SPEEDS.length; i++) {
            labels[i] = speedLabel(SPEEDS[i]);
            if (Math.abs(SPEEDS[i] - playback.speed()) < 0.01f) chosen = i;
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.music_speed)
                .setSingleChoiceItems(labels, chosen, (d, which) -> {
                    playback.setSpeed(SPEEDS[which]);
                    d.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private static String speedLabel(float value) {
        return Lang.decimal(String.format(Locale.ROOT, "%.2f", value)
                .replaceAll("0+$", "").replaceAll("\\.$", "")) + "×";
    }

    private void showFade() {
        int chosen = 0;
        for (int i = 0; i < FADES.length; i++) {
            if (FADES[i] == settings.fadeSeconds()) chosen = i;
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.music_fade)
                .setSingleChoiceItems(R.array.music_fade_options,
                        chosen, (d, which) -> {
                            settings.setFadeSeconds(FADES[which]);
                            MusicService.refreshSettings();
                            d.dismiss();
                        })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
