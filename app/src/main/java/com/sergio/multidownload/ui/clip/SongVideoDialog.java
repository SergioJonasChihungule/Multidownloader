package com.sergio.multidownload.ui.clip;

import com.sergio.multidownload.R;
import com.sergio.multidownload.download.fetch.ClipPreviewFetcher;
import com.sergio.multidownload.download.fetch.VideoLister;
import com.sergio.multidownload.download.fetch.YouTubeQuick;
import com.sergio.multidownload.download.fetch.YouTubeSearch;
import com.sergio.multidownload.utils.FormatUtils;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.Map;

/** Video de uma musica reconhecida: o primeiro resultado do YouTube
 *  comeca logo a tocar, com Fechar e Baixar. Usa os leitores da
 *  pre-visualizacao do trecho, pela mesma ordem de reserva. */
public final class SongVideoDialog {

    public interface Host {
        /** afterStart: o download comecou mesmo. */
        void download(String url, String cookies, Runnable afterStart);
        default void onClosed(SongVideoDialog dialog) { }
    }

    private static final long TICK_MS = 500;
    private static final int SEEK_MAX = 1000;

    private final Activity activity;
    private final Host host;
    private final String query;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Dialog dialog;
    private final VideoLister lister;
    private final ClipAudioFocus focus;
    private final TextView name;
    private final FrameLayout frame;
    private final SurfaceView surface;
    private final View loading;
    private final TextView status;
    private final ImageButton toggle;
    private final View times;
    private final SeekBar seek;
    private final TextView position;
    private final TextView duration;
    private final TextView download;

    private String videoId;
    private String fallback;
    private Map<String, String> headers;
    private ClipPreviewPlayer player;
    // A tocar um stream do pedido direto: se falhar, ha o yt-dlp.
    private boolean quickStream;
    private boolean watchTried;
    private boolean embedTried;
    private boolean wantsPlay = true;
    private boolean failed;
    private boolean seeking;
    private boolean closed;
    private long durationMs;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (player != null && !seeking && durationMs > 0) {
                long now = Math.min(player.positionMs(), durationMs);
                seek.setProgress((int) (now * SEEK_MAX / durationMs));
                position.setText(FormatUtils.formatDuration(now / 1000));
            }
            handler.postDelayed(this, TICK_MS);
        }
    };

    public SongVideoDialog(Activity activity, String title,
                           String artist, Host host) {
        this.activity = activity;
        this.host = host;
        query = query(title, artist);
        View view = LayoutInflater.from(activity)
                .inflate(R.layout.dialog_song_video, null);
        name = view.findViewById(R.id.song_video_title);
        TextView by = view.findViewById(R.id.song_video_artist);
        frame = view.findViewById(R.id.song_video_frame);
        surface = view.findViewById(R.id.song_video_surface);
        loading = view.findViewById(R.id.song_video_loading);
        status = view.findViewById(R.id.song_video_status);
        toggle = view.findViewById(R.id.song_video_toggle);
        times = view.findViewById(R.id.song_video_times);
        seek = view.findViewById(R.id.song_video_seek);
        position = view.findViewById(R.id.song_video_position);
        duration = view.findViewById(R.id.song_video_duration);
        download = view.findViewById(R.id.song_video_download);
        name.setText(title);
        by.setText(artist);
        by.setVisibility(artist.isEmpty() ? View.GONE : View.VISIBLE);
        toggle.setOnClickListener(v -> toggle());
        surface.setOnClickListener(v -> toggle());
        download.setOnClickListener(v -> download());
        view.findViewById(R.id.song_video_close)
                .setOnClickListener(v -> close());
        seek.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar,
                    int progress, boolean fromUser) {
                if (fromUser) {
                    position.setText(FormatUtils.formatDuration(
                            durationMs * progress / SEEK_MAX / 1000));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {
                seeking = true;
            }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                seeking = false;
                if (player != null) {
                    player.seek(durationMs * bar.getProgress()
                            / SEEK_MAX);
                }
            }
        });
        focus = new ClipAudioFocus(activity, new FocusHost());
        lister = new VideoLister(activity, handler,
                new VideoLister.Listener() {
            @Override public void onVideo(JSONObject video) {
                // So interessa o primeiro que nao seja um direto.
                if (videoId != null || "is_live".equals(
                        video.optString("live_status"))) return;
                lister().cancel();
                found(video.optString("id"));
            }
            @Override public void onFinished(boolean error) {
                if (videoId != null) return;
                fail(error ? R.string.song_video_search_failed
                        : R.string.song_video_none);
            }
        });
        dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(view);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(d -> release());
    }

    /** Musica reconhecida: o video fica pronto antes de o pedirem. */
    public static void prepare(Context context, String title,
                               String artist) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            String id = YouTubeSearch.first(query(title, artist));
            if (id == null) return;
            String url = YouTubeSearch.url(id);
            if (streamOf(YouTubeQuick.get(url)) != null) return;
            // Pedido direto recusado: o yt-dlp adianta trabalho, e
            // o dialogo aproveita-o.
            ClipPreviewFetcher.fetchClipPreview(app, url,
                    CookieManager.getInstance().getCookie(url),
                    (name, length, stream, second, sent, offset) -> { });
        }, "song-video").start();
    }

    private static String streamOf(YouTubeQuick video) {
        return video == null ? null
                : video.stream != null ? video.stream : video.hls;
    }

    private static String query(String title, String artist) {
        return (artist + " " + title).trim();
    }

    // Dentro do construtor o campo ainda nao tem valor.
    private VideoLister lister() { return lister; }

    public void show() {
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(
                    new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        dialog.show();
        if (window != null) {
            window.setLayout((int) (activity.getResources()
                            .getDisplayMetrics().widthPixels * 0.94),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        handler.post(tick);
        search();
    }

    public void close() { dialog.dismiss(); }

    /** A app saiu do ecra. */
    public void onStop() { pause(); }

    private void release() {
        closed = true;
        handler.removeCallbacksAndMessages(null);
        lister.cancel();
        closePlayer();
        focus.abandon();
        host.onClosed(this);
    }

    // ------------------------------------------------------- video

    private void search() {
        showLoading(R.string.song_video_searching);
        download.setEnabled(false);
        download.setAlpha(0.45f);
        new Thread(() -> {
            String id = YouTubeSearch.first(query);
            handler.post(() -> {
                if (closed) return;
                if (id != null) found(id);
                // Mais lento, mas so depende do yt-dlp.
                else lister.search(query);
            });
        }, "song-video").start();
    }

    private void found(String id) {
        videoId = id;
        download.setEnabled(true);
        download.setAlpha(1f);
        open();
    }

    private String url() {
        return YouTubeSearch.url(videoId);
    }

    private void open() {
        watchTried = false;
        embedTried = false;
        showLoading(R.string.song_video_opening);
        String url = url();
        new Thread(() -> {
            YouTubeQuick video = YouTubeQuick.get(url);
            handler.post(() -> {
                if (!closed) openQuick(video);
            });
        }, "song-video").start();
    }

    private void openQuick(YouTubeQuick video) {
        String stream = streamOf(video);
        if (stream == null) {
            openSlow();
            return;
        }
        durationMs = video.duration * 1000;
        fallback = stream.equals(video.hls) ? null : video.hls;
        headers = YouTubeQuick.streamHeaders();
        quickStream = true;
        playStream(stream);
    }

    /** Pelo yt-dlp: demora segundos, mas serve quando o pedido
     *  direto e recusado. */
    private void openSlow() {
        quickStream = false;
        ClipPreviewFetcher.fetchClipPreview(activity, url(),
                CookieManager.getInstance().getCookie(url()),
                (title, length, stream, second, sent, offset) -> {
                    if (closed || player != null) return;
                    if (length > 0) durationMs = length;
                    fallback = second;
                    headers = sent;
                    if (stream != null && !stream.isEmpty()) {
                        playStream(stream);
                    } else {
                        playPage();
                    }
                });
    }

    private void playStream(String stream) {
        surface.setVisibility(View.VISIBLE);
        use(new ClipExoPreview(activity, surface, stream, headers, 0,
                Long.MIN_VALUE, new PlayerListener()));
    }

    /** O leitor do proprio YouTube, quando o stream nao serve. */
    private void playPage() {
        if (embedTried) {
            fail(R.string.song_video_failed);
            return;
        }
        surface.setVisibility(View.GONE);
        if (!watchTried) {
            watchTried = true;
            use(new ClipWatchPreview(activity, videoId,
                    new PlayerListener()));
        } else {
            embedTried = true;
            use(new ClipWebPreview(activity, videoId,
                    new PlayerListener()));
        }
        frame.addView(player.view(), 0);
    }

    private void use(ClipPreviewPlayer next) {
        player = next;
        player.setVolume(focus.volume());
    }

    private void closePlayer() {
        if (player == null) return;
        ClipPreviewPlayer old = player;
        player = null;
        if (old.view() != surface) frame.removeView(old.view());
        old.close();
    }

    private final class PlayerListener
            implements ClipPreviewPlayer.Listener {
        @Override public void onReady(long length) {
            if (closed || player == null) return;
            if (length > 0) durationMs = length;
            loading.setVisibility(View.GONE);
            status.setVisibility(View.GONE);
            onState(player.isPlaying());
            toggle.setVisibility(View.VISIBLE);
            if (durationMs > 0) {
                times.setVisibility(View.VISIBLE);
                duration.setText(FormatUtils.formatDuration(
                        durationMs / 1000));
            }
            if (wantsPlay && !player.isPlaying()) play();
        }

        @Override public void onError() {
            if (closed || player == null) return;
            closePlayer();
            showLoading(R.string.song_video_opening);
            String second = fallback;
            fallback = null;
            if (second != null && !second.isEmpty() && !watchTried) {
                playStream(second);
            } else if (quickStream) {
                openSlow();
            } else {
                playPage();
            }
        }

        @Override public void onState(boolean playing) {
            if (closed || player == null) return;
            toggle.setImageResource(playing
                    ? android.R.color.transparent : R.drawable.ic_play);
            toggle.setBackgroundResource(playing
                    ? android.R.color.transparent
                    : R.drawable.bg_player_play);
            toggle.setContentDescription(activity.getString(playing
                    ? R.string.menu_pause : R.string.menu_play));
        }

        @Override public void onVideoSize(int width, int height) {
            if (!closed) fit(width, height);
        }
    }

    /** O video inteiro dentro da moldura, sem o esticar. */
    private void fit(int width, int height) {
        int maxWidth = frame.getWidth();
        int maxHeight = frame.getHeight();
        if (maxWidth == 0 || maxHeight == 0) return;
        float scale = Math.min(maxWidth / (float) width,
                maxHeight / (float) height);
        ViewGroup.LayoutParams size = surface.getLayoutParams();
        size.width = Math.round(width * scale);
        size.height = Math.round(height * scale);
        surface.setLayoutParams(size);
    }

    // ---------------------------------------------------- controlos

    private void toggle() {
        if (failed) {
            if (videoId == null) search(); else open();
        } else if (player != null && player.isPlaying()) {
            pause();
        } else {
            play();
        }
    }

    private void play() {
        wantsPlay = true;
        if (player == null || !focus.request()) return;
        if (player.hasEnded()) player.seek(0);
        player.play();
    }

    private void pause() {
        wantsPlay = false;
        if (player != null) player.pause();
    }

    private void download() {
        pause();
        host.download(url(), CookieManager.getInstance()
                .getCookie(url()), this::close);
    }

    private void showLoading(int text) {
        failed = false;
        loading.setVisibility(View.VISIBLE);
        toggle.setVisibility(View.GONE);
        times.setVisibility(View.INVISIBLE);
        status.setText(text);
        status.setVisibility(View.VISIBLE);
    }

    /** Fica o botao no meio, para tentar outra vez. */
    private void fail(int text) {
        showLoading(text);
        failed = true;
        loading.setVisibility(View.GONE);
        toggle.setImageResource(R.drawable.ic_play);
        toggle.setBackgroundResource(R.drawable.bg_player_play);
        toggle.setContentDescription(
                activity.getString(R.string.identify_retry));
        toggle.setVisibility(View.VISIBLE);
    }

    private final class FocusHost implements ClipAudioFocus.Host {
        @Override public boolean wantsPlayback() { return wantsPlay; }

        @Override public void pauseForFocusLoss() {
            if (player != null) player.pause();
        }

        @Override public void resumeAfterFocusGain() {
            if (wantsPlay && player != null) player.play();
        }

        @Override public void setVolume(float volume) {
            if (player != null) player.setVolume(volume);
        }

        @Override public void reopenAudio() {
            if (player != null) player.reopenAudio();
        }

        @Override public boolean playerTakesFocus() {
            return player != null && player.takesFocus();
        }

        @Override public boolean isClosed() { return closed; }
    }
}
