package com.sergio.multidownload.ui.identify;

import com.sergio.multidownload.R;
import com.sergio.multidownload.recognize.Song;
import com.sergio.multidownload.recognize.SongHistory;
import com.sergio.multidownload.recognize.SongListener;
import com.sergio.multidownload.ui.MainActivity;
import com.sergio.multidownload.ui.clip.SongVideoDialog;
import com.sergio.multidownload.utils.Lang;
import com.sergio.multidownload.utils.Quiet;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.widget.Toast;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Ouve a pedido do mosaico ou do dialogo, com a app que esta a tocar
 *  no ecra, e mostra o resultado no dialogo ou, sem ele a vista, numa
 *  notificacao. Do «ecra partilhado» que o
 *  Android autoriza usa so o som. */
public final class IdentifyService extends Service {
    public static final String EXTRA_TITLE = "identified_title";
    public static final String EXTRA_ARTIST = "identified_artist";

    private static final String EXTRA_RESULT = "result";
    private static final String EXTRA_DATA = "data";
    private static final String ACTION_CANCEL =
            "com.sergio.multidownload.IDENTIFY_CANCEL";
    private static final String PROGRESS_CHANNEL = "identify-progress";
    private static final String RESULT_CHANNEL = "identify-result";
    private static final int PROGRESS_ID = 7400;
    private static final int RESULT_ID = 7401;
    private static final int COVER_TIMEOUT_MS = 4000;

    /** O dialogo a vista: fica ele com o resultado. */
    interface Viewer extends SongListener.Listener {
        /** Parou sem resultado (na barra de estado, por exemplo). */
        void onEnded();
    }

    private static volatile boolean listening;
    /** So na thread principal. */
    private static Viewer viewer;

    private final Handler main = new Handler(Looper.getMainLooper());
    private NotificationManager notifications;
    private MediaProjection projection;
    private SongListener listener;
    // Falta so a capa: a captura ja pode parar.
    private boolean identified;

    static boolean isListening() { return listening; }

    /** result e data: a resposta do pedido de captura do Android. */
    static void start(Context context, int result, Intent data) {
        context.startForegroundService(
                new Intent(context, IdentifyService.class)
                        .putExtra(EXTRA_RESULT, result)
                        .putExtra(EXTRA_DATA, data));
    }

    /** null: o dialogo saiu do ecra. */
    static void setViewer(Viewer next) { viewer = next; }

    static void cancel(Context context) {
        context.stopService(new Intent(context, IdentifyService.class));
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        Lang.update(this);
        notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(
                PROGRESS_CHANNEL,
                getString(R.string.identify_channel_progress),
                NotificationManager.IMPORTANCE_LOW));
        // Alta: o resultado desce por cima da app que esta a tocar.
        NotificationChannel result = new NotificationChannel(
                RESULT_CHANNEL, getString(R.string.identify_channel),
                NotificationManager.IMPORTANCE_HIGH);
        result.setSound(null, null);
        notifications.createNotificationChannel(result);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_CANCEL.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            // Tem de estar em primeiro plano antes de abrir a captura.
            goForeground();
            if (listener == null) listen(intent);
        } catch (RuntimeException e) {
            Quiet.note(e);
            Toast.makeText(this, R.string.identify_failed,
                    Toast.LENGTH_LONG).show();
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void goForeground() {
        int device = ServiceInfo
                .FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
        try {
            startForeground(PROGRESS_ID, progress(), device
                    | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } catch (SecurityException noMicrophone) {
            // Ja sem nada no ecra: fica so o som do telemovel.
            Quiet.note(noMicrophone);
            startForeground(PROGRESS_ID, progress(), device);
        }
    }

    private void listen(Intent intent) {
        notifications.cancel(RESULT_ID);
        projection = getSystemService(MediaProjectionManager.class)
                .getMediaProjection(intent.getIntExtra(EXTRA_RESULT, 0),
                        intent.getParcelableExtra(EXTRA_DATA,
                                Intent.class));
        if (projection == null) {
            throw new IllegalStateException("sem captura");
        }
        projection.registerCallback(new MediaProjection.Callback() {
            // Parada na barra de estado, ou o ecra foi bloqueado.
            @Override public void onStop() {
                if (!identified) stopSelf();
            }
        }, main);
        listener = new SongListener(new SongListener.Listener() {
            @Override public void onLevel(float level) {
                if (viewer != null) viewer.onLevel(level);
            }

            @Override public void onFound(Song song) {
                SongHistory.add(IdentifyService.this, song);
                Viewer dialog = takeViewer();
                if (dialog == null) {
                    showSong(song);
                    return;
                }
                dialog.onFound(song);
                stopSelf();
            }

            @Override public void onFailed(SongListener.Failure failure) {
                Viewer dialog = takeViewer();
                if (dialog == null) {
                    showFailure(failure);
                    return;
                }
                dialog.onFailed(failure);
                stopSelf();
            }
        }, projection);
        listener.start();
        listening = true;
        IdentifyTile.refresh(this);
    }

    private static Viewer takeViewer() {
        Viewer dialog = viewer;
        viewer = null;
        return dialog;
    }

    @Override
    public void onDestroy() {
        if (listener != null) listener.stop();
        if (projection != null) projection.stop();
        listening = false;
        IdentifyTile.refresh(this);
        Viewer dialog = takeViewer();
        if (dialog != null) dialog.onEnded();
        super.onDestroy();
    }

    // ------------------------------------------------- notificacoes

    private Notification progress() {
        PendingIntent cancel = PendingIntent.getService(this, 45,
                new Intent(this, IdentifyService.class)
                        .setAction(ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, PROGRESS_CHANNEL)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle(getString(R.string.identify_listening))
                .setContentText(getString(
                        R.string.identify_service_detail))
                .setProgress(0, 0, true)
                .setOngoing(true)
                .setForegroundServiceBehavior(
                        Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(action(R.string.cancel, cancel))
                .build();
    }

    private Notification.Action action(int text, PendingIntent run) {
        return new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_mic),
                getString(text), run).build();
    }

    private Notification.Builder result(String title, String text) {
        return new Notification.Builder(this, RESULT_CHANNEL)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true);
    }

    private void showSong(Song song) {
        SongVideoDialog.prepare(song.title, song.artist);
        PendingIntent open = PendingIntent.getActivity(this, 46,
                new Intent(this, MainActivity.class)
                        .putExtra(EXTRA_TITLE, song.title)
                        .putExtra(EXTRA_ARTIST, song.artist)
                        .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                                | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        String detail = song.album.isEmpty() ? song.artist
                : song.artist + " · " + song.album;
        Notification.Builder shown = result(song.title, detail)
                .setContentIntent(open)
                .addAction(action(R.string.identify_search, open))
                .addAction(action(R.string.identify_again, again()));
        identified = true;
        projection.stop();
        new Thread(() -> {
            Bitmap cover = cover(song.cover);
            if (cover != null) shown.setLargeIcon(cover);
            main.post(() -> finish(shown.build(),
                    song.title + "\n" + song.artist));
        }, "capa-identificada").start();
    }

    private void showFailure(SongListener.Failure failure) {
        String title = getString(IdentifyController.title(failure));
        String detail = getString(IdentifyController.detail(failure));
        if (failure == SongListener.Failure.SILENCE
                || failure == SongListener.Failure.NOT_FOUND) {
            detail += " " + getString(R.string.identify_device_blocked);
        }
        finish(result(title, detail).setContentIntent(again())
                .addAction(action(R.string.identify_retry, again()))
                .build(), title);
    }

    private PendingIntent again() {
        return PendingIntent.getActivity(this, 47,
                IdentifyConsentActivity.intent(this),
                PendingIntent.FLAG_IMMUTABLE);
    }

    private void finish(Notification notification, String text) {
        if (notifications.areNotificationsEnabled()) {
            notifications.notify(RESULT_ID, notification);
        } else {
            Toast.makeText(this, text, Toast.LENGTH_LONG).show();
        }
        stopSelf();
    }

    /** null sem capa: o titulo e o artista chegam na mesma. */
    private static Bitmap cover(String url) {
        if (url.isEmpty()) return null;
        try {
            HttpURLConnection connection =
                    (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(COVER_TIMEOUT_MS);
            connection.setReadTimeout(COVER_TIMEOUT_MS);
            try (InputStream in = connection.getInputStream()) {
                return BitmapFactory.decodeStream(in);
            } finally {
                connection.disconnect();
            }
        } catch (java.io.IOException e) {
            Quiet.note(e);
            return null;
        }
    }
}
