package com.sergio.multidownload.ui.status;

import com.sergio.multidownload.ui.ThumbLoader;

import com.sergio.multidownload.ui.MainActivity;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Environment;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.services.StatusSaver;
import com.sergio.multidownload.ui.status.StatusFiles;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * WhatsApp Status Saver: le os estados ja vistos no WhatsApp
 * (pasta .Statuses) e guarda os escolhidos na galeria.
 * So funciona com a permissao de todo o armazenamento.
 */
public final class StatusController {
    private final MainActivity activity;
    public View statusPanel;
    private GridView grid;
    private TextView emptyText;
    private final List<File> items = new ArrayList<>();
    private BaseAdapter adapter;
    private boolean permissionAsked;
    // Guardados (nome:tamanho) persistidos: o visto de guardado
    // fica mesmo depois de fechar e reabrir a app.
    private final Set<String> savedKeys = new HashSet<>();
    private final Set<String> savingKeys = new HashSet<>();

    public StatusController(MainActivity activity) {
        this.activity = activity;
    }

    public void bind() {
        savedKeys.addAll(prefs().getStringSet("saved", new HashSet<>()));
        statusPanel = activity.findViewById(R.id.status_panel);
        grid = activity.findViewById(R.id.status_grid);
        emptyText = activity.findViewById(R.id.status_empty);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return items.size(); }
            @Override public Object getItem(int position) {
                return items.get(position);
            }
            @Override public long getItemId(int position) {
                return position;
            }
            @Override
            public View getView(int position, View convertView,
                                ViewGroup parent) {
                View cell = convertView;
                if (cell == null) {
                    cell = activity.getLayoutInflater().inflate(
                            R.layout.item_status, parent, false);
                }
                File file = items.get(position);
                boolean video = StatusFiles.isVideo(file);
                ImageView thumb = cell.findViewById(R.id.status_thumb);
                thumb.setImageBitmap(null);
                if (video) {
                    ThumbLoader.loadVideoFile(thumb, file.getAbsolutePath(),
                            thumbPx());
                } else {
                    ThumbLoader.loadFile(thumb, file.getAbsolutePath(),
                            thumbPx());
                }
                cell.findViewById(R.id.status_play).setVisibility(
                        video ? View.VISIBLE : View.GONE);
                cell.setOnClickListener(v -> preview(file));
                View download = cell.findViewById(
                        R.id.status_download_button);
                // Ja guardado: um visto no lugar do botao de guardar.
                boolean saved = savedKeys.contains(StatusFiles.keyOf(file));
                download.setVisibility(saved ? View.GONE : View.VISIBLE);
                cell.findViewById(R.id.status_saved_mark).setVisibility(
                        saved ? View.VISIBLE : View.GONE);
                download.setOnClickListener(v -> saveOne(file));
                cell.findViewById(R.id.status_share_button)
                        .setOnClickListener(v -> share(file));
                return cell;
            }
        };
        grid.setAdapter(adapter);
        activity.findViewById(R.id.status_refresh_button)
                .setOnClickListener(v -> {
                    // Atualizar manual volta a pedir a permissao.
                    permissionAsked = false;
                    refresh(true);
                });
        View saveAll = activity.findViewById(R.id.status_save_all_button);
        saveAll.setSelected(true); // amarelo, como o separador ativo
        saveAll.setOnClickListener(v -> saveAll());
    }

    /** Largura de uma coluna: a celula nova ainda nao tem medidas
     *  e a capa vinha em 64dp, desfocada. */
    private int thumbPx() {
        return activity.getResources().getDisplayMetrics().widthPixels / 3;
    }

    public void showStatus() {
        statusPanel.setVisibility(View.VISIBLE);
        if (activity.bottomNav != null) activity.bottomNav.bringToFront();
        if (activity.fab != null) activity.fab.setVisibility(View.GONE);
        activity.selectNav(1); // dentro do Mais
        refresh(true);
    }

    public void hidePanel() {
        if (statusPanel != null) statusPanel.setVisibility(View.GONE);
    }

    public boolean isVisible() {
        return statusPanel != null
                && statusPanel.getVisibility() == View.VISIBLE;
    }


    static java.util.List<File> statusDirs() {
        return StatusFiles.dirs();
    }

    public static String mimeOf(File file) {
        return StatusFiles.mimeOf(file);
    }

    public void refresh(boolean askPermission) {
        if (!Environment.isExternalStorageManager()) {
            items.clear();
            adapter.notifyDataSetChanged();
            emptyText.setText(R.string.status_no_permission);
            emptyText.setVisibility(View.VISIBLE);
            if (askPermission && !permissionAsked) {
                permissionAsked = true;
                new android.app.AlertDialog.Builder(activity)
                        .setTitle(R.string.status_permission_title)
                        .setMessage(R.string.status_permission_message)
                        .setPositiveButton(R.string.status_authorize,
                                (d, w) -> {
                                    Intent intent = new Intent(
                                            android.provider.Settings
                                                    .ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                            Uri.parse("package:"
                                                    + activity.getPackageName()));
                                    activity.startActivity(intent);
                                })
                        .setNegativeButton(R.string.cancel, null)
                        .show();
            }
            return;
        }
        permissionAsked = false;
        // Leitura da pasta fora da UI; grelha atualiza no fim.
        new Thread(() -> {
            List<File> found = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (File dir : StatusFiles.dirs()) {
                File[] files = dir.listFiles();
                if (files == null) continue;
                for (File file : files) {
                    if (!file.isFile() || file.length() <= 0) continue;
                    if (!StatusFiles.isStatusMedia(file)) continue;
                    // Mesmo estado na pasta nova e na antiga: uma vez.
                    String key = file.getName() + ":" + file.length();
                    if (!seen.add(key)) continue;
                    found.add(file);
                }
            }
            Collections.sort(found, (a, b) -> Long.compare(
                    b.lastModified(), a.lastModified()));
            activity.runOnUiThread(() -> {
                // Estados expiram em 24h: esquece guardados que ja
                // nao existem, para a lista nao crescer sem fim.
                Set<String> current = new HashSet<>();
                for (File f : found) current.add(StatusFiles.keyOf(f));
                if (savedKeys.retainAll(current)) persistSaved();
                items.clear();
                items.addAll(found);
                adapter.notifyDataSetChanged();
                emptyText.setText(R.string.status_empty);
                emptyText.setVisibility(found.isEmpty()
                        ? View.VISIBLE : View.GONE);
            });
        }).start();
    }

    private void preview(File file) {
        try {
            Uri uri = StatusFileProvider.uriFor(file);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, StatusFiles.mimeOf(file));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(intent);
        } catch (Exception e) {
            activity.toast(activity.getString(R.string.status_preview_failed));
        }
    }

    private void share(File file) {
        try {
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType(StatusFiles.mimeOf(file));
            intent.putExtra(Intent.EXTRA_STREAM,
                    StatusFileProvider.uriFor(file));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(Intent.createChooser(intent,
                    activity.getString(R.string.status_share)));
        } catch (Exception e) {
            activity.toast(activity.getString(
                    R.string.status_share_failed));
        }
    }


    private SharedPreferences prefs() {
        return activity.getSharedPreferences("multidownload_status",
                Context.MODE_PRIVATE);
    }

    private void persistSaved() {
        prefs().edit().putStringSet("saved",
                new HashSet<>(savedKeys)).apply();
    }

    /** Marca guardado (UI thread): persiste e mostra o visto. */
    private void markSaved(File file) {
        if (savedKeys.add(StatusFiles.keyOf(file))) persistSaved();
        adapter.notifyDataSetChanged();
    }

    private void saveOne(File file) {
        String key = StatusFiles.keyOf(file);
        if (savedKeys.contains(key) || !savingKeys.add(key)) return;
        new Thread(() -> {
            String error = StatusSaver.save(activity, file);
            activity.runOnUiThread(() -> {
                savingKeys.remove(key);
                if (error == null) {
                    markSaved(file);
                    activity.toast(activity.getString(
                            R.string.status_saved));
                } else {
                    activity.toast(activity.getString(
                            R.string.status_save_failed, error));
                }
            });
        }).start();
    }

    private void saveAll() {
        if (items.isEmpty()) {
            activity.toast(activity.getString(R.string.status_empty));
            return;
        }
        // So os ainda nao guardados: sem duplicados na galeria.
        List<File> copy = new ArrayList<>();
        for (File file : items) {
            if (!savedKeys.contains(StatusFiles.keyOf(file))
                    && savingKeys.add(StatusFiles.keyOf(file))) {
                copy.add(file);
            }
        }
        if (copy.isEmpty()) {
            activity.toast(activity.getString(R.string.status_all_saved));
            return;
        }
        new Thread(() -> {
            List<File> done = new ArrayList<>();
            for (File file : copy) {
                if (StatusSaver.save(activity, file) == null) done.add(file);
            }
            activity.runOnUiThread(() -> {
                for (File file : copy) savingKeys.remove(StatusFiles.keyOf(file));
                for (File file : done) markSaved(file);
                int failed = copy.size() - done.size();
                activity.toast(failed == 0
                        ? activity.getString(R.string.status_saved)
                        : activity.getString(
                                R.string.status_saved_all_partial,
                                done.size(), copy.size(), failed));
            });
        }).start();
    }




}