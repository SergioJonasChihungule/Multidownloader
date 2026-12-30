package com.sergio.multidownload.ui.video;

import android.content.Context;
import android.media.audiofx.LoudnessEnhancer;
import android.os.Looper;
import android.view.SurfaceView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.PlayerMessage;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.extractor.DefaultExtractorsFactory;

import com.sergio.multidownload.utils.Lang;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.utils.CallFocus;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.video.IndexedExtractors;
import com.sergio.multidownload.video.SubtitleFiles;
import com.sergio.multidownload.video.Video;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Motor do leitor da aba Video (ExoPlayer): um video de cada vez,
 *  com faixas de audio e legendas, repeticao A-B, passo de uma
 *  imagem e volume acima do maximo. So na thread principal. */
final class VideoPlayback {

    interface Host {
        void onStateChanged();
        /** Largura/altura como se ve. */
        void onAspect(float aspect);
        void onFirstFrame();
        void onCues(CharSequence text);
        /** Sem descodificador no telemovel: so imagem ou so som. */
        void onUnsupported(boolean sound);
        void onEnded();
        void onFailed();
    }

    /** Uma faixa de audio ou de legendas do video. */
    static final class Choice {
        final String label;
        final boolean selected;
        private final Tracks.Group group;
        private final int index;

        private Choice(String label, boolean selected,
                       Tracks.Group group, int index) {
            this.label = label;
            this.selected = selected;
            this.group = group;
            this.index = index;
        }
    }

    private final Context context;
    private final SurfaceView surface;
    private final Host host;
    private final CallFocus focus;
    private ExoPlayer player;
    private float speed = 1f;
    private float boost;
    private LoudnessEnhancer enhancer;
    private int enhancerSession;
    private long loopStart = -1;
    private long loopEnd = -1;
    private PlayerMessage loopMessage;
    private boolean ownSubtitles;
    /** Duracao que o telemovel indica para o video aberto. */
    private long knownDuration;

    private final Player.Listener events = new Player.Listener() {
        @Override public void onPlaybackStateChanged(int state) {
            host.onStateChanged();
            if (state != Player.STATE_ENDED) return;
            if (loopEnd > 0) {
                // O fim do trecho e o fim do video.
                player.seekTo(loopStart);
                player.play();
            } else {
                host.onEnded();
            }
        }
        @Override public void onIsPlayingChanged(boolean playing) {
            host.onStateChanged();
        }
        @Override public void onVideoSizeChanged(VideoSize size) {
            if (size.width > 0 && size.height > 0) {
                host.onAspect(size.width * size.pixelWidthHeightRatio
                        / size.height);
            }
        }
        @Override public void onRenderedFirstFrame() {
            host.onFirstFrame();
        }
        @Override public void onCues(CueGroup group) {
            host.onCues(textOf(group.cues));
        }
        @Override public void onTracksChanged(Tracks tracks) {
            if (tracks.isEmpty()) return;
            if (lacksDecoder(tracks, C.TRACK_TYPE_VIDEO)) {
                host.onUnsupported(false);
            } else if (lacksDecoder(tracks, C.TRACK_TYPE_AUDIO)) {
                host.onUnsupported(true);
            }
            showOwnSubtitles();
        }
        @Override public void onAudioSessionIdChanged(int id) {
            applyBoost();
        }
        @Override public void onPlayerError(PlaybackException error) {
            Quiet.note(error);
            host.onFailed();
        }
    };

    VideoPlayback(Context context, SurfaceView surface, Host host) {
        this.context = context;
        this.surface = surface;
        this.host = host;
        focus = new CallFocus(context, () -> player);
    }

    private static boolean lacksDecoder(Tracks tracks, int type) {
        return tracks.containsType(type)
                && !tracks.isTypeSupported(type, true);
    }

    // ------------------------------------------------ abrir/fechar

    /** beside: legenda com o nome do video, ou null. */
    void open(Video video, long positionMs, File beside) {
        if (player == null) create();
        focus.beforePlay();
        clearLoop();
        knownDuration = video.durationMs;
        // Escolhas do video anterior nao passam para este.
        player.setTrackSelectionParameters(
                player.getTrackSelectionParameters().buildUpon()
                        .clearOverrides()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .build());
        ownSubtitles = beside == null && video.path.startsWith(
                StoragePaths.videoDir().getAbsolutePath());
        load(new MediaItem.Builder()
                .setUri(video.uri()).build(),
                beside, positionMs);
        player.play();
    }

    private void create() {
        player = new ExoPlayer.Builder(context,
                new DefaultRenderersFactory(context)
                        .setEnableDecoderFallback(true))
                .setMediaSourceFactory(new DefaultMediaSourceFactory(
                        context, new IndexedExtractors(context,
                                new DefaultExtractorsFactory())))
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(), true)
                .setHandleAudioBecomingNoisy(true)
                .build();
        player.addListener(events);
        player.setVideoSurfaceView(surface);
        player.setPlaybackSpeed(speed);
        applyBoost();
    }

    private void load(MediaItem item, File subtitle, long positionMs) {
        if (subtitle != null) {
            try {
                item = item.buildUpon().setSubtitleConfigurations(
                        Collections.singletonList(new MediaItem
                                .SubtitleConfiguration.Builder(
                                        SubtitleFiles.readable(context,
                                                subtitle))
                                .setMimeType(SubtitleFiles.mimeOf(
                                        subtitle.getName()))
                                .setLabel(subtitle.getName())
                                .setSelectionFlags(
                                        C.SELECTION_FLAG_DEFAULT)
                                .build())).build();
            } catch (IOException unreadable) {
                Quiet.note(unreadable);
            }
        }
        player.setMediaItem(item, positionMs);
        player.prepare();
    }

    /** Sem nenhum video aberto. */
    void stop() {
        clearLoop();
        if (player == null) return;
        player.stop();
        player.clearMediaItems();
    }

    /** A velocidade e o volume extra ficam para o proximo video. */
    void release() {
        clearLoop();
        releaseEnhancer();
        focus.release();
        if (player == null) return;
        player.removeListener(events);
        player.release();
        player = null;
    }

    // ----------------------------------------------------- estado

    boolean isPlaying() {
        return wantsToPlay() && player.getPlaybackSuppressionReason()
                == Player.PLAYBACK_SUPPRESSION_REASON_NONE;
    }

    /** A tocar, ou interrompido por uma chamada e a retomar quando
     *  ela acabar. */
    boolean wantsToPlay() {
        return player != null && player.getPlayWhenReady()
                && (player.getPlaybackState() == Player.STATE_READY
                || player.getPlaybackState()
                        == Player.STATE_BUFFERING);
    }

    boolean isBuffering() {
        return player != null && player.getPlaybackState()
                == Player.STATE_BUFFERING;
    }

    long position() {
        return player == null ? 0
                : Math.max(0, player.getCurrentPosition());
    }

    long duration() {
        if (player == null) return 0;
        long duration = player.getDuration();
        return duration == C.TIME_UNSET ? knownDuration : duration;
    }

    /** Ha ficheiros sem indice em que so se ve do principio ao fim:
     *  qualquer salto voltava ao inicio. */
    boolean canSeek() {
        return player != null
                && (player.getPlaybackState() != Player.STATE_READY
                || player.isCurrentMediaItemSeekable());
    }

    /** Tamanho da imagem, ou null se ainda nao ha. */
    int[] size() {
        VideoSize size = player == null ? VideoSize.UNKNOWN
                : player.getVideoSize();
        return size.width == 0 || size.height == 0 ? null
                : new int[]{Math.round(size.width
                        * size.pixelWidthHeightRatio), size.height};
    }

    // --------------------------------------------------- comandos

    void play() {
        if (player == null) return;
        if (player.getPlaybackState() == Player.STATE_ENDED) {
            player.seekTo(0);
        } else if (player.getPlaybackState() == Player.STATE_IDLE) {
            player.prepare();
        }
        focus.beforePlay();
        player.play();
    }

    void pause() {
        if (player != null) player.pause();
    }

    void seekTo(long positionMs) {
        if (positionMs > 0 && !canSeek()) return;
        if (player == null) return;
        long end = duration();
        player.seekTo(Math.max(0, end > 0
                ? Math.min(end, positionMs) : positionMs));
    }

    /** Uma imagem para tras (-1) ou para a frente (+1). */
    void step(int direction) {
        if (player == null) return;
        player.pause();
        Format format = player.getVideoFormat();
        float rate = format == null || format.frameRate <= 0 ? 30
                : format.frameRate;
        seekTo(position() + direction * (long) Math.ceil(1000 / rate));
    }

    float speed() { return speed; }

    void setSpeed(float speed) {
        this.speed = speed;
        if (player != null) player.setPlaybackSpeed(speed);
    }

    /** Dedo premido: pelo menos 2x, sem mudar a escolhida. */
    void setHurry(boolean on) {
        if (player == null) return;
        player.setPlaybackSpeed(on ? Math.max(2f, speed) : speed);
    }

    // ------------------------------------------------- repetir A-B

    long loopStart() { return loopStart; }

    long loopEnd() { return loopEnd; }

    void markLoopStart() {
        clearLoop();
        loopStart = position();
    }

    /** false se o fim ficar antes do inicio. */
    boolean markLoopEnd() {
        long end = position();
        if (loopStart < 0 || end < loopStart + 500) return false;
        loopEnd = end;
        armLoop();
        player.seekTo(loopStart);
        return true;
    }

    void clearLoop() {
        loopStart = -1;
        loopEnd = -1;
        if (loopMessage != null) loopMessage.cancel();
        loopMessage = null;
    }

    private void armLoop() {
        if (loopMessage != null) loopMessage.cancel();
        loopMessage = player.createMessage((type, payload) -> {
                    if (player != null && loopEnd > 0) {
                        player.seekTo(loopStart);
                    }
                })
                .setLooper(Looper.getMainLooper())
                .setPosition(loopEnd)
                .setDeleteAfterDelivery(false)
                .send();
    }

    // ------------------------------------------------------ faixas

    List<Choice> audioTracks() { return choices(C.TRACK_TYPE_AUDIO); }

    List<Choice> subtitles() { return choices(C.TRACK_TYPE_TEXT); }

    private List<Choice> choices(int type) {
        List<Choice> found = new ArrayList<>();
        if (player == null) return found;
        for (Tracks.Group group : player.getCurrentTracks()
                .getGroups()) {
            if (group.getType() != type) continue;
            for (int i = 0; i < group.length; i++) {
                Format format = group.getTrackFormat(i);
                if (!group.isTrackSupported(i) || isPicture(format)) {
                    continue;
                }
                found.add(new Choice(labelOf(format),
                        group.isTrackSelected(i), group, i));
            }
        }
        return found;
    }

    /** Legendas em imagem (Blu-ray, DVD, TV): o leitor so escreve
     *  texto. */
    private static boolean isPicture(Format format) {
        String type = format.sampleMimeType + " " + format.codecs;
        return type.contains("pgs") || type.contains("vobsub")
                || type.contains("dvbsubs");
    }

    /** Titulo e lingua da faixa; "" se o ficheiro nao os traz. */
    private static String labelOf(Format format) {
        List<String> parts = new ArrayList<>();
        if (format.language != null
                && !C.LANGUAGE_UNDETERMINED.equals(format.language)) {
            Locale pt = Lang.locale();
            String name = Locale.forLanguageTag(format.language)
                    .getDisplayLanguage(pt);
            if (!name.isEmpty()) {
                parts.add(name.substring(0, 1).toUpperCase(pt)
                        + name.substring(1));
            }
        }
        if (format.label != null && !parts.contains(format.label)) {
            parts.add(format.label);
        }
        if (format.channelCount == 6) parts.add("5.1");
        if (format.channelCount == 8) parts.add("7.1");
        return String.join(" · ", parts);
    }

    void select(Choice choice) {
        int type = choice.group.getType();
        player.setTrackSelectionParameters(
                player.getTrackSelectionParameters().buildUpon()
                        .setTrackTypeDisabled(type, false)
                        .setOverrideForType(new TrackSelectionOverride(
                                choice.group.getMediaTrackGroup(),
                                choice.index))
                        .build());
    }

    /** Nos videos descarregados pela app, as legendas de dentro
     *  aparecem sozinhas: o ExoPlayer nao le do MP4 a marca de
     *  faixa por omissao. So ao abrir, para nao contrariar quem as
     *  desligou. */
    private void showOwnSubtitles() {
        if (!ownSubtitles) return;
        ownSubtitles = false;
        List<Choice> found = subtitles();
        for (Choice choice : found) {
            if (choice.selected) return;
        }
        if (!found.isEmpty()) select(found.get(0));
    }

    void hideSubtitles() {
        player.setTrackSelectionParameters(
                player.getTrackSelectionParameters().buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        .build());
        host.onCues("");
    }

    /** Legenda de um ficheiro, sem sair do sitio. */
    void addSubtitle(File file) {
        MediaItem item = player == null ? null
                : player.getCurrentMediaItem();
        if (item == null) return;
        player.setTrackSelectionParameters(
                player.getTrackSelectionParameters().buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .build());
        load(item, file, position());
        if (loopEnd > 0) armLoop();
    }

    private static CharSequence textOf(List<Cue> cues) {
        android.text.SpannableStringBuilder text =
                new android.text.SpannableStringBuilder();
        for (Cue cue : cues) {
            if (cue.text == null) continue;
            if (text.length() > 0) text.append('\n');
            text.append(cue.text);
        }
        return text;
    }

    // ------------------------------------------------------ volume

    /** 0 = volume normal, 1 = o dobro. */
    float boost() { return boost; }

    void setBoost(float value) {
        if (value == boost) return;
        boost = value;
        applyBoost();
    }

    private void applyBoost() {
        int session = player == null ? 0 : player.getAudioSessionId();
        if (boost == 0 || session <= 0) {
            releaseEnhancer();
            return;
        }
        try {
            if (enhancer == null || enhancerSession != session) {
                releaseEnhancer();
                enhancer = new LoudnessEnhancer(session);
                enhancerSession = session;
            }
            // Em centesimos de dB: o dobro sao 6 dB.
            enhancer.setTargetGain((int) Math.round(
                    2000 * Math.log10(1 + boost)));
            enhancer.setEnabled(true);
        } catch (RuntimeException unsupported) {
            Quiet.note(unsupported);
        }
    }

    private void releaseEnhancer() {
        if (enhancer != null) enhancer.release();
        enhancer = null;
    }
}
