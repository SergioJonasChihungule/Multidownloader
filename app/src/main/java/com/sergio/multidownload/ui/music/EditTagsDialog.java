package com.sergio.multidownload.ui.music;

import android.app.Dialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.provider.MediaStore;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.music.AddedDates;
import com.sergio.multidownload.music.Covers;
import com.sergio.multidownload.music.LyricsLoader;
import com.sergio.multidownload.music.Track;
import com.sergio.multidownload.services.TagEditor;
import com.sergio.multidownload.ui.MainActivity;
import com.sergio.multidownload.utils.Quiet;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Editar o titulo, o artista e a capa de uma musica do telemovel. */
public final class EditTagsDialog {
    public static final int COVER_REQUEST = 10;
    /** Lado maior da capa que fica no ficheiro, em pixeis. */
    private static final int COVER_PX = 1200;

    private static final ExecutorService WORKER =
            Executors.newSingleThreadExecutor();

    private final MainActivity activity;
    private final Consumer<Track> onSaved;
    private Dialog dialog;
    private Track track;
    private ImageView cover;
    private EditText title;
    private EditText artist;
    private TextView save;
    /** A escolhida agora; null mantem a do ficheiro. */
    private byte[] image;

    EditTagsDialog(MainActivity activity, Consumer<Track> onSaved) {
        this.activity = activity;
        this.onSaved = onSaved;
    }

    void open(Track chosen) {
        close();
        track = chosen;
        image = null;
        View view = LayoutInflater.from(activity)
                .inflate(R.layout.dialog_edit_tags, null);
        cover = view.findViewById(R.id.edit_cover);
        cover.setClipToOutline(true);
        Covers.into(cover, track, activity.dp(160));
        title = view.findViewById(R.id.edit_title);
        title.setText(track.title);
        artist = view.findViewById(R.id.edit_artist);
        artist.setText(track.artist);
        save = view.findViewById(R.id.edit_save);
        cover.setOnClickListener(v -> pickCover());
        view.findViewById(R.id.edit_cover_pick)
                .setOnClickListener(v -> pickCover());
        view.findViewById(R.id.edit_cancel)
                .setOnClickListener(v -> close());
        save.setOnClickListener(v ->
                activity.ensureStorageAccess(this::save));
        dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(view);
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(
                    new ColorDrawable(Color.TRANSPARENT));
            window.setLayout((int) (activity.getResources()
                            .getDisplayMetrics().widthPixels * 0.9),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    void close() {
        if (dialog != null) dialog.dismiss();
        dialog = null;
    }

    private void pickCover() {
        if (!save.isEnabled()) return;
        try {
            activity.startActivityForResult(
                    new Intent(MediaStore.ACTION_PICK_IMAGES)
                            .setType("image/*"), COVER_REQUEST);
        } catch (RuntimeException noPicker) {
            Quiet.note(noPicker);
            activity.toast(activity.getString(
                    R.string.music_edit_cover_failed));
        }
    }

    void onCoverPicked(Uri uri) {
        Dialog open = dialog;
        if (open == null) return;
        WORKER.execute(() -> {
            Bitmap bitmap = null;
            byte[] jpeg = null;
            try {
                bitmap = ImageDecoder.decodeBitmap(
                        ImageDecoder.createSource(
                                activity.getContentResolver(), uri),
                        (decoder, info, source) -> {
                            int side = Math.max(info.getSize().getWidth(),
                                    info.getSize().getHeight());
                            float scale = Math.min(1f,
                                    COVER_PX / (float) side);
                            decoder.setTargetSize(
                                    Math.max(1, Math.round(scale * info
                                            .getSize().getWidth())),
                                    Math.max(1, Math.round(scale * info
                                            .getSize().getHeight())));
                            decoder.setAllocator(
                                    ImageDecoder.ALLOCATOR_SOFTWARE);
                        });
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                if (bitmap.compress(Bitmap.CompressFormat.JPEG, 92,
                        out)) jpeg = out.toByteArray();
            } catch (Exception | OutOfMemoryError unreadable) {
                Quiet.note(unreadable);
            }
            Bitmap shown = bitmap;
            byte[] ready = jpeg;
            activity.runOnUiThread(() -> {
                if (dialog != open) return;
                if (ready == null) {
                    activity.toast(activity.getString(
                            R.string.music_edit_cover_failed));
                    return;
                }
                image = ready;
                // A do ficheiro, se ainda vier a caminho, ja nao entra.
                cover.setTag(null);
                cover.setImageBitmap(shown);
            });
        });
    }

    private void save() {
        if (dialog == null || !save.isEnabled()) return;
        String newTitle = title.getText().toString().trim();
        String newArtist = artist.getText().toString().trim();
        if (newTitle.isEmpty()) {
            activity.toast(activity.getString(
                    R.string.music_edit_no_title));
            return;
        }
        if (image == null && newTitle.equals(track.title)
                && newArtist.equals(track.artist)) {
            close();
            return;
        }
        save.setEnabled(false);
        save.setText(R.string.music_edit_saving);
        Dialog open = dialog;
        TextView button = save;
        Track old = track;
        byte[] chosen = image;
        WORKER.execute(() -> {
            TagEditor.Result result = TagEditor.edit(new File(old.id),
                    newTitle, newArtist, chosen);
            if (result == TagEditor.Result.DONE) {
                AddedDates.keep(activity, old);
                Covers.forget(old.id);
                LyricsLoader.forget(activity, old.id);
            }
            activity.runOnUiThread(() -> {
                if (activity.isDestroyed()) return;
                activity.toast(activity.getString(
                        result == TagEditor.Result.DONE
                                ? R.string.music_edit_done
                                : result == TagEditor.Result.UNSUPPORTED
                                ? R.string.music_edit_unsupported
                                : R.string.music_edit_failed));
                if (result != TagEditor.Result.DONE) {
                    button.setEnabled(true);
                    button.setText(R.string.music_save);
                    return;
                }
                if (dialog == open) close();
                onSaved.accept(new Track(old.id, newTitle, newArtist,
                        old.album, old.durationMs, old.added));
            });
        });
    }
}
