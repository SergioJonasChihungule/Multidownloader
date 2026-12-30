package com.sergio.multidownload.ui.identify;

import com.sergio.multidownload.ui.clip.SongVideoDialog;
import com.sergio.multidownload.ui.download.DownloadOptionsDialog;
import com.sergio.multidownload.ui.download.StorageAccessGate;
import com.sergio.multidownload.utils.Lang;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/** Transparente: o dialogo do video da musica identificada por cima
 *  do que estiver no ecra, sem abrir a app. Sai quando ele fecha. */
public final class SongActivity extends Activity {
    private static final String TITLE = "identified_title";
    private static final String ARTIST = "identified_artist";

    private SongVideoDialog dialog;

    static Intent intent(Context context, String title, String artist) {
        return new Intent(context, SongActivity.class)
                .putExtra(TITLE, title)
                .putExtra(ARTIST, artist)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Lang.update(this);
        open();
    }

    /** Outra musica, com o dialogo da anterior ainda aberto. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        open();
    }

    private void open() {
        SongVideoDialog previous = dialog;
        dialog = new SongVideoDialog(this,
                getIntent().getStringExtra(TITLE),
                getIntent().getStringExtra(ARTIST), new VideoHost());
        if (previous != null) previous.close();
        dialog.show();
    }

    @Override
    protected void onStop() {
        super.onStop();
        dialog.onStop();
    }

    @Override
    protected void onDestroy() {
        dialog.close();
        super.onDestroy();
    }

    private final class VideoHost implements SongVideoDialog.Host {
        @Override public void download(String url, String cookies,
                                       Runnable afterStart) {
            DownloadOptionsDialog.show(SongActivity.this, url, cookies,
                    afterStart, new DownloadHost());
        }

        @Override public void onClosed(SongVideoDialog closed) {
            if (closed == dialog) finish();
        }
    }

    private final class DownloadHost
            implements DownloadOptionsDialog.Host {
        @Override public boolean ensureStorageAccess(Runnable proceed) {
            return StorageAccessGate.ensure(SongActivity.this, proceed,
                    this::toast);
        }

        @Override public void toast(String text) {
            Toast.makeText(SongActivity.this, text, Toast.LENGTH_LONG)
                    .show();
        }
    }
}
