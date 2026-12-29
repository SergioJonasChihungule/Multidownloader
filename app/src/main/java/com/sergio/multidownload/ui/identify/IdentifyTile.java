package com.sergio.multidownload.ui.identify;

import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.Quiet;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

/** Mosaico «Identificar musica» das definicoes rapidas. Um toque comeca
 *  a ouvir; outro, enquanto ouve, cancela. */
public final class IdentifyTile extends TileService {

    /** O estado mudou: o Android volta a pedir o mosaico. */
    static void refresh(Context context) {
        try {
            requestListeningState(context,
                    new ComponentName(context, IdentifyTile.class));
        } catch (RuntimeException notAdded) {
            Quiet.note(notAdded);
        }
    }

    /** Pede ao Android para juntar o mosaico as definicoes rapidas. */
    public static void offer(Context context) {
        context.getSystemService(StatusBarManager.class)
                .requestAddTileService(
                        new ComponentName(context, IdentifyTile.class),
                        context.getString(R.string.identify_open),
                        Icon.createWithResource(context,
                                R.drawable.ic_mic),
                        context.getMainExecutor(), result -> {
                            if (result == StatusBarManager
                                    .TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED) {
                                return;
                            }
                            boolean added = result == StatusBarManager
                                    .TILE_ADD_REQUEST_RESULT_TILE_ADDED
                                    || result == StatusBarManager
                                    .TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED;
                            Toast.makeText(context, added
                                    ? R.string.identify_tile_added
                                    : R.string.identify_tile_manual,
                                    Toast.LENGTH_LONG).show();
                        });
    }

    @Override
    public void onStartListening() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean listening = IdentifyService.isListening();
        tile.setState(listening ? Tile.STATE_ACTIVE
                : Tile.STATE_INACTIVE);
        tile.setLabel(getString(R.string.identify_open));
        tile.setSubtitle(listening
                ? getString(R.string.identify_listening) : null);
        tile.updateTile();
    }

    @Override
    public void onClick() {
        if (IdentifyService.isListening()) {
            IdentifyService.cancel(this);
        } else if (isLocked()) {
            unlockAndRun(this::ask);
        } else {
            ask();
        }
    }

    // Antes do Android 14 so existe a versao com Intent.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    @SuppressWarnings("deprecation")
    private void ask() {
        Intent intent = IdentifyConsentActivity.intent(this);
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 44,
                    intent, PendingIntent.FLAG_IMMUTABLE
                            | PendingIntent.FLAG_UPDATE_CURRENT));
        } else {
            startActivityAndCollapse(intent);
        }
    }
}
