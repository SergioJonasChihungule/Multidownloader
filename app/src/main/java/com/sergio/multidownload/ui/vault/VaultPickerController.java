package com.sergio.multidownload.ui.vault;


import android.app.Activity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.data.models.PickItem;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.services.vault.VaultDeviceMedia;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Adicionar (interno): videos/imagens do telemovel agrupados
 * por data, selecao individual ou do grupo, cache da ultima
 * abertura. Sessao/fluxos vem do host.
 */
public final class VaultPickerController {
    public interface Host {
        boolean pinPresent();
        boolean selectionBusy();
        boolean imagesTab();
        int generation();
        boolean moving();
        void clearSelection();
        void moveSelected();
        void hideLockedAndUnlocked();
    }

    private final Activity activity;
    private final Host host;
    private final VaultDeviceMedia deviceMedia;
    private final PickVideoAdapter.Host pickVideoHost;
    private final PickImageAdapter.Host pickImageHost;
    private View pickerView;
    private LinearLayout pickListView;
    private View pickScrollView;
    private ListView pickGridView;
    private PickImageAdapter pickImageAdapter;
    // Ultima lista de cada aba: reabrir o picker mostra a
    // grelha/lista na hora (capas em cache) e refresca atras.
    private List<PickItem> cachedPickImages;
    private List<PickItem> cachedPickVideos;
    private long cachedPickImagesAt;
    private long cachedPickVideosAt;
    private TextView pickEmptyText;
    private View pickLoadingProgress;
    private Button pickMoveButton;
    private CheckBox pickSelectionAll;
    private List<PickItem> pickItems = new ArrayList<>();

    public VaultPickerController(Activity activity, Host host,
                                 VaultDeviceMedia deviceMedia,
                                 VaultThumbLoader thumbLoader) {
        this.activity = activity;
        this.host = host;
        this.deviceMedia = deviceMedia;
        pickVideoHost = new PickVideoAdapter.Host() {
            @Override
            public void loadThumb(android.widget.ImageView view,
                                  PickItem item) {
                thumbLoader.loadPickThumb(view, item);
            }

            @Override public void updatePickButton() {
                VaultPickerController.this.updatePickButton();
            }

        };
        pickImageHost = new PickImageAdapter.Host() {
            @Override
            public void loadThumb(android.widget.ImageView view,
                                  PickItem item) {
                thumbLoader.loadPickThumb(view, item);
            }

            @Override public void updatePickButton() {
                VaultPickerController.this.updatePickButton();
            }

        };
    }

    public void bindViews(Activity activity) {
        pickerView = activity.findViewById(R.id.vault_picker);
        pickListView = activity.findViewById(R.id.vault_pick_list);
        pickScrollView = activity.findViewById(
                R.id.vault_pick_scroll);
        pickGridView = activity.findViewById(R.id.vault_pick_grid);
        pickEmptyText = activity.findViewById(R.id.vault_pick_empty);
        pickLoadingProgress = activity.findViewById(
                R.id.vault_pick_loading_progress);
        pickMoveButton = activity.findViewById(
                R.id.vault_pick_move_button);
        pickSelectionAll = activity.findViewById(
                R.id.vault_pick_selection_all);
        if (pickSelectionAll != null) {
            pickSelectionAll.setOnClickListener(
                    v -> pickSelectAllOrNone());
        }
        pickMoveButton.setOnClickListener(
                v -> host.moveSelected());
    }

    public List<PickItem> items() {
        return pickItems;
    }

    public boolean isPanelVisible() {
        return pickerView != null
                && pickerView.getVisibility() == View.VISIBLE;
    }

    public void hidePanel() {
        pickerView.setVisibility(View.GONE);
    }

    /** Item encriptado e no indice: sai do picker/cache. */
    public void removePublished(PickItem item, boolean images) {
        String key = VaultDeviceMedia.pickKey(item);
        pickItems.removeIf(
                it -> key.equals(VaultDeviceMedia.pickKey(it)));
        if (images && cachedPickImages != null) {
            cachedPickImages.removeIf(
                    it -> key.equals(VaultDeviceMedia.pickKey(it)));
        }
        if (!images && cachedPickVideos != null) {
            cachedPickVideos.removeIf(
                    it -> key.equals(VaultDeviceMedia.pickKey(it)));
        }
        updatePickButton();
    }

    /** Movidos saem do picker/cache por chave. */
    public void removeMoved(Set<String> movedKeys,
                            boolean images) {
        pickItems.removeIf(item -> movedKeys.contains(
                VaultDeviceMedia.pickKey(item)));
        if (images && cachedPickImages != null) {
            cachedPickImages.removeIf(item -> movedKeys.contains(
                    VaultDeviceMedia.pickKey(item)));
        }
        if (!images && cachedPickVideos != null) {
            cachedPickVideos.removeIf(item -> movedKeys.contains(
                    VaultDeviceMedia.pickKey(item)));
        }
        updatePickButton();
    }

    /** Ao trancar: selecao limpa, cache fica para reabrir. */
    public void onLock() {
        pickItems = new ArrayList<>();
        if (cachedPickImages != null) {
            for (PickItem item : cachedPickImages) {
                item.selected = false;
            }
        }
        if (cachedPickVideos != null) {
            for (PickItem item : cachedPickVideos) {
                item.selected = false;
            }
        }
        pickImageAdapter = null;
        if (pickGridView != null) pickGridView.setAdapter(null);
    }

    /** Listener sempre ligado ao botao visivel do picker. */
    public void bindPickMove() {
        if (pickMoveButton == null) return;
        pickMoveButton.setOnClickListener(v -> host.moveSelected());
        pickMoveButton.bringToFront();
    }

    public void pickSelectAllOrNone() {
        if (host.moving()) { updatePickButton(); return; }
        boolean all = !pickItems.isEmpty();
        for (PickItem item : pickItems) {
            if (!item.selected) { all = false; break; }
        }
        for (PickItem item : pickItems) item.selected = !all;
        renderPicker();
    }

    public void show() {
        if (!host.pinPresent() || host.selectionBusy()) return;
        host.clearSelection();
        final boolean images = host.imagesTab();
        // Sem permissao de media (e sem todo o armazenamento) a
        // lista do MediaStore vinha vazia: pede e ele reabre.
        String permission = images
                ? "android.permission.READ_MEDIA_IMAGES"
                : "android.permission.READ_MEDIA_VIDEO";
        if (!StoragePaths.hasAccess()
                && activity.checkSelfPermission(permission)
                        != android.content.pm.PackageManager
                                .PERMISSION_GRANTED) {
            activity.requestPermissions(
                    new String[]{permission}, 4712);
        }
        bindPickMove();
        host.hideLockedAndUnlocked();
        pickerView.setVisibility(View.VISIBLE);
        // Na hora: cache da ultima abertura (grelha de imagens
        // com placeholder/capas em cache) enquanto a consulta
        // nova corre atras; sem cache, progresso circular
        // indeterminado (sem texto «a carregar»).
        List<PickItem> cached = images ? cachedPickImages
                : cachedPickVideos;
        pickItems = cached != null ? cached : new ArrayList<>();
        long cachedAt = images ? cachedPickImagesAt
                : cachedPickVideosAt;
        if (cached != null) {
            renderPicker();
            // Cache fresca: nao voltar a consultar/processar.
            if (System.currentTimeMillis() - cachedAt < 60000) {
                return;
            }
        } else {
            pickEmptyText.setVisibility(View.GONE);
            if (pickLoadingProgress != null) {
                pickLoadingProgress.setVisibility(View.VISIBLE);
            }
            pickListView.removeAllViews();
            if (pickGridView != null) {
                pickGridView.setVisibility(View.VISIBLE);
                pickGridView.setAdapter(null);
            }
            if (pickScrollView != null) {
                pickScrollView.setVisibility(View.GONE);
            }
            updatePickButton();
        }
        final int gen = host.generation();
        new Thread(() -> {
            List<PickItem> items = deviceMedia.queryDeviceItems(images);
            activity.runOnUiThread(() -> {
                if (!host.pinPresent() || gen != host.generation()) return;
                // A meio do mover nao trocar a lista por baixo
                // da selecao/botao (objetos novos, contagem e
                // remocao dos movidos falhavam).
                if (host.moving()) return;
                // Selecao feita na cache sobrevive ao refresco.
                Set<String> chosen = new HashSet<>();
                for (PickItem item : pickItems) {
                    if (item.selected) chosen.add(VaultDeviceMedia.pickKey(item));
                }
                for (PickItem item : items) {
                    item.selected = chosen.contains(VaultDeviceMedia.pickKey(item));
                }
                if (images) {
                    cachedPickImages = items;
                    cachedPickImagesAt =
                            System.currentTimeMillis();
                } else {
                    cachedPickVideos = items;
                    cachedPickVideosAt =
                            System.currentTimeMillis();
                }
                pickItems = items;
                renderPicker();
            });
        }).start();
    }

    /**
     * Imagens: grelha de 4 colunas na hora, celulas recicladas
     * com placeholder enquanto a capa carrega. Videos: listas
     * separadas por data, aspeto dos Recentes.
     */
    public void renderPicker() {
        if (pickLoadingProgress != null) {
            pickLoadingProgress.setVisibility(View.GONE);
        }
        // Videos e imagens: ListView reciclada (so linhas
        // visiveis infladas/capas pedidas). Antes os videos
        // inflavam TODAS as linhas numa LinearLayout e pediam
        // todas as capas: Adicionar ficava a processar.
        if (pickGridView != null) {
            pickGridView.setVisibility(View.VISIBLE);
        }
        if (pickScrollView != null) {
            pickScrollView.setVisibility(View.GONE);
        }
        pickEmptyText.setVisibility(pickItems.isEmpty()
                ? View.VISIBLE : View.GONE);
        if (pickItems.isEmpty()) {
            pickEmptyText.setText(R.string.vault_pick_empty);
        }
        if (host.imagesTab()) {
            pickImageAdapter = new PickImageAdapter(activity,
                    pickImageHost, pickItems);
            pickGridView.setAdapter(pickImageAdapter);
        } else {
            pickImageAdapter = null;
            pickGridView.setAdapter(new PickVideoAdapter(
                    activity, pickVideoHost, pickItems));
        }
        updatePickButton();
    }

    public void updatePickButton() {
        int count = 0;
        for (PickItem item : pickItems) {
            if (item.selected) count++;
        }
        if (pickSelectionAll != null) {
            boolean all = !pickItems.isEmpty()
                    && count == pickItems.size();
            pickSelectionAll.setChecked(all);
            pickSelectionAll.setText(all
                    ? R.string.recents_deselect_all
                    : R.string.recents_select_all);
            pickSelectionAll.setEnabled(
                    !pickItems.isEmpty() && !host.moving());
        }
        bindPickMove();
        pickMoveButton.setEnabled(count > 0 && !host.moving());
        pickMoveButton.setAlpha(count > 0 ? 1f : 0.55f);
        pickMoveButton.setText(count > 0
                ? activity.getString(R.string.vault_pick_move_count,
                        count)
                : activity.getString(R.string.vault_pick_move));
    }
}
