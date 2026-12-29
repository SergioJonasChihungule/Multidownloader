package com.sergio.multidownload.ui.video;

import com.sergio.multidownload.utils.Lang;
import com.sergio.multidownload.R;
import com.sergio.multidownload.ui.MainActivity;
import com.sergio.multidownload.ui.player.PlayerFormat;
import com.sergio.multidownload.video.SubtitleFiles;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Menus do leitor da aba Video. */
final class PlayerOptions {

    interface Host {
        String path();
        int timerMinutes();
        /** 0 = desligado; -1 = no fim deste video. */
        void setTimer(int minutes);
        int aspectMode();
        void setAspectMode(int mode);
        int subtitleSize();
        void setSubtitleSize(int sp);
        void onSpeedChanged();
        void onLoopChanged();
        void capture();
        /** O reprodutor de musica so toca ficheiros. */
        boolean canListen();
        void listenOnly();
        void showDetails();
        void share();
    }

    private static final int[] TIMERS = {15, 30, 45, 60, -1};
    private static final float[] SPEEDS = {0.25f, 0.5f, 0.75f, 1f,
            1.25f, 1.5f, 1.75f, 2f, 3f, 4f};
    private static final int[] SIZES = {16, 20, 26, 32};

    private final MainActivity activity;
    private final PlayerSheet sheet;
    private final VideoPlayback playback;
    private final Host host;

    PlayerOptions(MainActivity activity, PlayerSheet sheet,
                  VideoPlayback playback, Host host) {
        this.activity = activity;
        this.sheet = sheet;
        this.playback = playback;
        this.host = host;
    }

    void showMain() {
        List<PlayerSheet.Item> items = new ArrayList<>();
        items.add(new PlayerSheet.Item(R.drawable.ic_player_subtitles,
                text(R.string.video_subtitles), chosen(
                        playback.subtitles(), text(R.string.video_subtitles_off)), false,
                () -> showSubtitles(this::showMain)));
        items.add(new PlayerSheet.Item(R.drawable.ic_music_note,
                text(R.string.video_audio), chosen(
                        playback.audioTracks(), text(R.string.video_audio_none)), false,
                () -> showAudio(this::showMain)));
        items.add(new PlayerSheet.Item(R.drawable.ic_player_speed,
                text(R.string.vault_player_speed),
                speedLabel(playback.speed()), false,
                () -> showSpeed(this::showMain)));
        items.add(new PlayerSheet.Item(R.drawable.ic_player_aspect,
                text(R.string.video_aspect), activity.getResources()
                        .getStringArray(R.array.video_aspects)[
                                host.aspectMode()], false,
                this::showAspect));
        items.add(new PlayerSheet.Item(R.drawable.ic_player_loop,
                text(R.string.video_loop), loopLabel(), false,
                this::toggleLoop));
        items.add(new PlayerSheet.Item(R.drawable.ic_timer,
                text(R.string.music_timer),
                timerLabel(host.timerMinutes()), false,
                this::showTimer));
        items.add(new PlayerSheet.Item(R.drawable.ic_image,
                text(R.string.video_capture),
                text(R.string.video_capture_detail), false,
                host::capture));
        if (host.canListen()) {
            items.add(new PlayerSheet.Item(R.drawable.ic_player_headset,
                    text(R.string.video_listen),
                    text(R.string.video_listen_detail), false,
                    host::listenOnly));
        }
        items.add(new PlayerSheet.Item(R.drawable.ic_share,
                text(R.string.menu_share), null, false, host::share));
        items.add(new PlayerSheet.Item(R.drawable.ic_info,
                text(R.string.video_details), null, false,
                host::showDetails));
        sheet.show(text(R.string.video_options), items, null);
    }

    private String text(int res) { return activity.getString(res); }

    // ----------------------------------------- legendas e audio

    void showSubtitles(Runnable back) {
        List<PlayerSheet.Item> items = new ArrayList<>();
        List<VideoPlayback.Choice> tracks = playback.subtitles();
        items.add(PlayerSheet.Item.choice(
                text(R.string.video_subtitles_off),
                selected(tracks) == null, playback::hideSubtitles));
        addTracks(items, tracks);
        items.add(new PlayerSheet.Item(R.drawable.ic_add,
                text(R.string.video_subtitles_file), null, false,
                () -> findFiles(() -> showSubtitles(back))));
        items.add(new PlayerSheet.Item(R.drawable.ic_player_subtitles,
                text(R.string.video_subtitles_size),
                sizeNames()[sizeIndex()], false,
                () -> showSizes(() -> showSubtitles(back))));
        sheet.show(text(R.string.video_subtitles), items, back);
    }

    private void showAudio(Runnable back) {
        List<PlayerSheet.Item> items = new ArrayList<>();
        addTracks(items, playback.audioTracks());
        if (items.isEmpty()) {
            activity.toast(text(R.string.video_audio_none));
            return;
        }
        sheet.show(text(R.string.video_audio), items, back);
    }

    private void addTracks(List<PlayerSheet.Item> items,
                           List<VideoPlayback.Choice> tracks) {
        for (int i = 0; i < tracks.size(); i++) {
            VideoPlayback.Choice track = tracks.get(i);
            items.add(PlayerSheet.Item.choice(nameOf(track, i),
                    track.selected, () -> playback.select(track)));
        }
    }

    private String nameOf(VideoPlayback.Choice track, int index) {
        return track.label.isEmpty() ? activity.getString(
                R.string.video_track, index + 1) : track.label;
    }

    private String chosen(List<VideoPlayback.Choice> tracks,
                          String none) {
        VideoPlayback.Choice track = selected(tracks);
        return track == null ? none
                : nameOf(track, tracks.indexOf(track));
    }

    private static VideoPlayback.Choice selected(
            List<VideoPlayback.Choice> tracks) {
        for (VideoPlayback.Choice track : tracks) {
            if (track.selected) return track;
        }
        return null;
    }

    private void findFiles(Runnable back) {
        String path = host.path();
        new Thread(() -> {
            List<File> files = SubtitleFiles.all(activity, path);
            activity.uiHandler.post(() -> {
                // Entretanto pode ter mudado de video ou saido.
                if (path.equals(host.path())) showFiles(files, back);
            });
        }).start();
    }

    private void showFiles(List<File> files, Runnable back) {
        if (files.isEmpty()) {
            activity.toast(text(R.string.video_subtitles_none));
            return;
        }
        List<PlayerSheet.Item> items = new ArrayList<>();
        for (File file : files) {
            items.add(new PlayerSheet.Item(
                    R.drawable.ic_player_subtitles, file.getName(),
                    file.getParent(), false,
                    () -> playback.addSubtitle(file)));
        }
        sheet.show(text(R.string.video_subtitles_file), items, back);
    }

    private String[] sizeNames() {
        return activity.getResources().getStringArray(
                R.array.video_subtitle_sizes);
    }

    private int sizeIndex() {
        for (int i = 0; i < SIZES.length; i++) {
            if (SIZES[i] == host.subtitleSize()) return i;
        }
        return 1;
    }

    private void showSizes(Runnable back) {
        List<PlayerSheet.Item> items = new ArrayList<>();
        String[] names = sizeNames();
        for (int i = 0; i < SIZES.length; i++) {
            int size = SIZES[i];
            items.add(PlayerSheet.Item.choice(names[i],
                    i == sizeIndex(), () -> host.setSubtitleSize(size)));
        }
        sheet.show(text(R.string.video_subtitles_size), items, back);
    }

    // ------------------------------------------------ reproducao

    void showSpeed(Runnable back) {
        List<PlayerSheet.Item> items = new ArrayList<>();
        for (float speed : SPEEDS) {
            items.add(PlayerSheet.Item.choice(speedLabel(speed),
                    speed == playback.speed(), () -> {
                        playback.setSpeed(speed);
                        host.onSpeedChanged();
                    }));
        }
        sheet.show(text(R.string.vault_player_speed), items, back);
    }

    String speedLabel(float speed) {
        String value = String.format(Locale.ROOT, "%.2f", speed)
                .replaceAll("0+$", "").replaceAll("\\.$", "");
        return activity.getString(R.string.vault_player_speed_value,
                Lang.decimal(value));
    }

    private void showAspect() {
        List<PlayerSheet.Item> items = new ArrayList<>();
        String[] names = activity.getResources().getStringArray(
                R.array.video_aspects);
        for (int i = 0; i < names.length; i++) {
            int mode = i;
            items.add(PlayerSheet.Item.choice(names[i],
                    i == host.aspectMode(),
                    () -> host.setAspectMode(mode)));
        }
        sheet.show(text(R.string.video_aspect), items, this::showMain);
    }

    /** Sem trecho: marca o inicio. Com trecho: desliga. */
    private void toggleLoop() {
        if (playback.loopStart() < 0) {
            playback.markLoopStart();
        } else {
            playback.clearLoop();
        }
        host.onLoopChanged();
    }

    private String loopLabel() {
        long start = playback.loopStart();
        if (start < 0) return text(R.string.video_loop_detail);
        return playback.loopEnd() < 0
                ? activity.getString(R.string.video_loop_from,
                        PlayerFormat.formatTime((int) start))
                : PlayerFormat.formatTime((int) start) + " – "
                        + PlayerFormat.formatTime(
                                (int) playback.loopEnd());
    }

    private String timerLabel(int minutes) {
        return minutes == 0 ? text(R.string.video_timer_off)
                : minutes < 0 ? text(R.string.video_timer_end)
                : activity.getString(R.string.video_timer_minutes,
                        minutes);
    }

    private void showTimer() {
        List<PlayerSheet.Item> items = new ArrayList<>();
        int current = host.timerMinutes();
        items.add(PlayerSheet.Item.choice(timerLabel(0), current == 0,
                () -> host.setTimer(0)));
        for (int minutes : TIMERS) {
            items.add(PlayerSheet.Item.choice(timerLabel(minutes),
                    false, () -> host.setTimer(minutes)));
        }
        sheet.show(text(R.string.video_timer_title), items,
                this::showMain);
    }
}
