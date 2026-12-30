package com.sergio.multidownload.ui.music;

import android.app.AlertDialog;
import android.content.ContentUris;
import android.database.Cursor;
import android.media.MediaScannerConnection;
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
import com.sergio.multidownload.services.TagEditor;
import com.sergio.multidownload.ui.DeviceFiles;
import com.sergio.multidownload.ui.MainActivity;
import com.sergio.multidownload.ui.status.StatusFileProvider;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.Quiet;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    private static final int SELECT = 9;
    private static final int EDIT = 10;

    private final MainActivity activity;
    private final MusicPlayback playback;
    private final MusicStore store;
    private final Runnable onChanged;
    private final EditTagsDialog editor;

    public MusicActions(MainActivity activity, MusicPlayback playback,
                        MusicStore store, Runnable onChanged) {
        this.activity = activity;
        this.playback = playback;
        this.store = store;
        this.onChanged = onChanged;
        editor = new EditTagsDialog(activity, this::onEdited);
    }

    /** list: lista do utilizador onde a musica esta, ou null. */
    public void showMenu(View anchor, Track track,
                         MusicStore.Playlist list, Runnable onSelect) {
        PopupMenu popup = new PopupMenu(activity, anchor);
        Menu menu = popup.getMenu();
        menu.add(0, SELECT, 0, R.string.selection_start);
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
            if (item.getItemId() == SELECT) {
                onSelect.run();
            } else if (item.getItemId() == NEXT) {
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
                store.remove(list.id,
                        Collections.singletonList(track));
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
        menu.add(0, EDIT, 1, R.string.music_edit);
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
            addToList(Collections.singletonList(track), () -> { });
        } else if (id == SHARE) {
            share(Collections.singletonList(track));
        } else if (id == DETAILS) {
            showDetails(track);
        } else if (id == EDIT) {
            if (TagEditor.supports(track.id)) {
                editor.open(track);
            } else {
                activity.toast(activity.getString(
                        R.string.music_edit_formats));
            }
        } else if (id == DELETE) {
            confirmDelete(Collections.singletonList(track), () -> { });
        } else {
            return false;
        }
        return true;
    }

    // --------------------------------------------------- listas

    /** done: so quando ficam mesmo na lista. */
    void addToList(List<Track> tracks, Runnable done) {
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
                        createList(tracks, done);
                    } else {
                        addTo(lists.get(which - 1), tracks);
                        done.run();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    public void createList(List<Track> tracks) {
        createList(tracks, () -> { });
    }

    private void createList(List<Track> tracks, Runnable done) {
        askName(R.string.music_new_list, R.string.music_list_create,
                "", name -> {
                    MusicStore.Playlist list = store.create(name);
                    if (!tracks.isEmpty()) addTo(list, tracks);
                    done.run();
                });
    }

    private void addTo(MusicStore.Playlist list, List<Track> tracks) {
        int added = store.add(list.id, tracks);
        activity.toast(added == 0 ? activity.getString(
                R.string.music_already_in, list.name)
                : activity.getResources().getQuantityString(
                        R.plurals.music_added_to, added, added,
                        list.name));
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

    void share(List<Track> tracks) {
        List<String> links = new ArrayList<>();
        for (Track track : tracks) {
            if (track.isOnline()) links.add(track.pageUrl());
        }
        DeviceFiles.share(activity, "audio/*", () -> {
            List<Uri> uris = new ArrayList<>();
            for (Track track : tracks) {
                Uri uri = track.isOnline() ? null : shareUri(track);
                if (uri != null) uris.add(uri);
            }
            return uris;
        }, String.join("\n", links));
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

    /** A imagem escolhida para a capa. */
    void onCoverPicked(Uri image) { editor.onCoverPicked(image); }

    void release() { editor.close(); }

    private void onEdited(Track track) {
        playback.replace(track);
        // So depois de o Android reler o ficheiro.
        MediaScannerConnection.scanFile(activity,
                new String[]{track.id}, null, (path, uri) ->
                        activity.runOnUiThread(() -> {
                            if (!activity.isDestroyed()) onChanged.run();
                        }));
    }

    /** As da internet nao tem ficheiro e ficam de fora. */
    void confirmDelete(List<Track> chosen, Runnable done) {
        Map<String, Track> files = new LinkedHashMap<>();
        for (Track track : chosen) {
            if (!track.isOnline()) files.put(track.id, track);
        }
        int count = files.size();
        String message = count == 1 ? activity.getString(
                R.string.music_delete_message,
                files.values().iterator().next().title)
                : activity.getResources().getQuantityString(
                        R.plurals.music_delete_many, count, count);
        DeviceFiles.confirmDelete(activity, R.string.music_delete,
                message, new ArrayList<>(files.keySet()), gone -> {
                    files.keySet().retainAll(gone);
                    playback.removeAll(files.values());
                    store.forget(files.values());
                    activity.toast(activity.getResources()
                            .getQuantityString(R.plurals.music_deleted,
                                    files.size(), files.size()));
                    done.run();
                    onChanged.run();
                });
    }

    String artistOf(Track track) {
        return track.artist.isEmpty()
                ? activity.getString(R.string.music_unknown_artist)
                : track.artist;
    }
}
