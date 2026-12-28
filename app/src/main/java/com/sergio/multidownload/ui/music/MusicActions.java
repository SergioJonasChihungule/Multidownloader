package com.sergio.multidownload.ui.music;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ContentUris;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.text.InputType;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.view.Menu;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.PopupMenu;

import com.sergio.multidownload.R;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.music.MusicStore;
import com.sergio.multidownload.music.Track;
import com.sergio.multidownload.ui.MainActivity;
import com.sergio.multidownload.ui.status.StatusFileProvider;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.Quiet;

import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/** O que se pode fazer a uma musica (menu ⋮) e as listas. */
public final class MusicActions {
    private static final int NEXT = 1;
    private static final int ENQUEUE = 2;
    private static final int ADD = 3;
    private static final int FAVOURITE = 4;
    private static final int TAKE_OUT = 5;
    private static final int SHARE = 6;
    private static final int DETAILS = 7;
    private static final int DELETE = 8;

    private final MainActivity activity;
    private final MusicPlayback playback;
    private final MusicStore store;
    private final Runnable onDeleted;

    public MusicActions(MainActivity activity, MusicPlayback playback,
                        MusicStore store, Runnable onDeleted) {
        this.activity = activity;
        this.playback = playback;
        this.store = store;
        this.onDeleted = onDeleted;
    }

    /** list: lista do utilizador onde a musica esta, ou null. */
    public void showMenu(View anchor, Track track,
                         MusicStore.Playlist list) {
        PopupMenu popup = new PopupMenu(activity, anchor);
        Menu menu = popup.getMenu();
        menu.add(0, NEXT, 0, R.string.music_play_next);
        menu.add(0, ENQUEUE, 0, R.string.music_enqueue);
        menu.add(0, ADD, 0, R.string.music_add_to_list);
        menu.add(0, FAVOURITE, 0, store.isFavourite(track.id)
                ? R.string.music_unfavourite
                : R.string.music_favourite);
        if (list != null) {
            menu.add(0, TAKE_OUT, 0, R.string.music_remove_from_list);
        }
        addFileItems(menu, track);
        popup.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == NEXT) {
                playback.playNext(track);
                activity.toast(activity.getString(
                        R.string.music_will_play_next));
            } else if (item.getItemId() == ENQUEUE) {
                playback.enqueue(track);
                activity.toast(activity.getString(
                        R.string.music_enqueued));
            } else if (item.getItemId() == FAVOURITE) {
                store.toggleFavourite(track);
            } else if (item.getItemId() == TAKE_OUT) {
                store.remove(list.id, track);
            } else {
                onFileItem(item.getItemId(), track);
            }
            return true;
        });
        popup.show();
    }

    /** Opcoes comuns a lista e ao ecra «A tocar». */
    void addFileItems(Menu menu, Track track) {
        menu.add(0, SHARE, 1, R.string.menu_share);
        menu.add(0, DETAILS, 1, R.string.music_details);
        if (track.isOnline()) return;
        SpannableString red = new SpannableString(
                activity.getString(R.string.music_delete));
        red.setSpan(new ForegroundColorSpan(
                activity.getColor(R.color.error)), 0, red.length(), 0);
        menu.add(0, DELETE, 3, red);
    }

    void addListItem(Menu menu) {
        menu.add(0, ADD, 0, R.string.music_add_to_list);
    }

    boolean onFileItem(int id, Track track) {
        if (id == ADD) {
            addToList(Collections.singletonList(track));
        } else if (id == SHARE) {
            share(track);
        } else if (id == DETAILS) {
            showDetails(track);
        } else if (id == DELETE) {
            confirmDelete(track);
        } else {
            return false;
        }
        return true;
    }

    // --------------------------------------------------- listas

    public void addToList(List<Track> tracks) {
        List<MusicStore.Playlist> lists = store.playlists();
        String[] names = new String[lists.size() + 1];
        names[0] = "+ " + activity.getString(R.string.music_new_list);
        for (int i = 0; i < lists.size(); i++) {
            names[i + 1] = lists.get(i).name;
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.music_add_to_list)
                .setItems(names, (d, which) -> {
                    if (which == 0) {
                        createList(tracks);
                    } else {
                        addTo(lists.get(which - 1), tracks);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    public void createList(List<Track> tracks) {
        askName(R.string.music_new_list, R.string.music_list_create,
                "", name -> {
                    MusicStore.Playlist list = store.create(name);
                    if (!tracks.isEmpty()) addTo(list, tracks);
                });
    }

    private void addTo(MusicStore.Playlist list, List<Track> tracks) {
        int added = store.add(list.id, tracks);
        activity.toast(activity.getString(added > 0
                ? R.string.music_added_to
                : R.string.music_already_in, list.name));
    }

    public void showListMenu(View anchor, MusicStore.Playlist list) {
        PopupMenu popup = new PopupMenu(activity, anchor);
        popup.getMenu().add(0, 1, 0, R.string.music_list_rename);
        popup.getMenu().add(0, 2, 0, R.string.music_list_delete);
        popup.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) {
                askName(R.string.music_list_rename,
                        R.string.music_save, list.name,
                        name -> store.rename(list.id, name));
            } else {
                new AlertDialog.Builder(activity)
                        .setTitle(R.string.music_list_delete)
                        .setMessage(activity.getString(
                                R.string.music_list_delete_message,
                                list.name))
                        .setPositiveButton(R.string.menu_delete,
                                (d, w) -> store.delete(list.id))
                        .setNegativeButton(R.string.cancel, null)
                        .show();
            }
            return true;
        });
        popup.show();
    }

    private void askName(int title, int action, String current,
                         Consumer<String> done) {
        EditText input = new EditText(activity);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setHint(R.string.music_list_name);
        input.setSingleLine(true);
        input.setText(current);
        input.setSelection(input.length());
        FrameLayout box = new FrameLayout(activity);
        box.setPadding(activity.dp(20), activity.dp(8),
                activity.dp(20), 0);
        box.addView(input);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(box)
                .setPositiveButton(action, (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) done.accept(name);
                })
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams
                .SOFT_INPUT_STATE_VISIBLE);
        dialog.show();
        input.requestFocus();
    }

    // ------------------------------------------------- ficheiro

    private void share(Track track) {
        Intent send = new Intent(Intent.ACTION_SEND);
        if (track.isOnline()) {
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_TEXT, track.pageUrl());
        } else {
            Uri uri = shareUri(track);
            if (uri == null) {
                activity.toast(activity.getString(
                        R.string.recents_file_missing));
                return;
            }
            send.setType("audio/*");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.setClipData(ClipData.newRawUri("", uri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        activity.startActivity(Intent.createChooser(send, null));
    }

    private Uri shareUri(Track track) {
        if (!track.exists()) return null;
        // O provider da app so serve a pasta dela.
        if (track.id.startsWith(StoragePaths.root() + "/")) {
            return StatusFileProvider.uriFor(new File(track.id));
        }
        Uri audio = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        try (Cursor cursor = activity.getContentResolver().query(audio,
                new String[]{MediaStore.Audio.Media._ID},
                MediaStore.Audio.Media.DATA + "=?",
                new String[]{track.id}, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                return ContentUris.withAppendedId(audio,
                        cursor.getLong(0));
            }
        } catch (Exception gone) {
            Quiet.note(gone);
        }
        return null;
    }

    private void showDetails(Track track) {
        String text = activity.getString(R.string.music_details_text,
                track.title, artistOf(track),
                track.album.isEmpty() ? "—" : track.album,
                FormatUtils.formatDuration(track.durationMs / 1000));
        if (!track.isOnline()) {
            text += activity.getString(R.string.music_details_file,
                    FormatUtils.formatSize(new File(track.id).length()),
                    track.id);
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.music_details)
                .setMessage(text)
                .setPositiveButton(R.string.music_done, null)
                .show();
    }

    private void confirmDelete(Track track) {
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.music_delete)
                .setMessage(activity.getString(
                        R.string.music_delete_message, track.title))
                .setPositiveButton(R.string.menu_delete,
                        (d, w) -> delete(track))
                .setNegativeButton(R.string.cancel, null)
                .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setTextColor(activity.getColor(R.color.error));
    }

    private void delete(Track track) {
        File file = new File(track.id);
        if (file.exists() && !file.delete()) {
            activity.toast(activity.getString(R.string.delete_failed));
            return;
        }
        StoragePaths.scanAsync(activity, file, null);
        playback.removeAll(track);
        store.forget(track);
        activity.toast(activity.getString(R.string.music_deleted));
        onDeleted.run();
    }

    String artistOf(Track track) {
        return track.artist.isEmpty()
                ? activity.getString(R.string.music_unknown_artist)
                : track.artist;
    }
}
