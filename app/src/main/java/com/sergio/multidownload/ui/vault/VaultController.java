package com.sergio.multidownload.ui.vault;

import com.sergio.multidownload.ui.status.StatusFileProvider;

import com.sergio.multidownload.ui.MainActivity;

import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.services.vault.VaultDeviceMedia;
import com.sergio.multidownload.services.vault.VaultIndexStore;
import com.sergio.multidownload.services.vault.VaultKeyMetaStore;
import com.sergio.multidownload.services.vault.VaultOriginMatcher;
import com.sergio.multidownload.services.vault.VaultPinLockout;
import com.sergio.multidownload.services.vault.VaultPinVerifier;
import com.sergio.multidownload.services.vault.VaultShareService;
import com.sergio.multidownload.ui.vault.VaultChangePinController;
import com.sergio.multidownload.ui.vault.VaultImportController;
import com.sergio.multidownload.ui.vault.VaultItemActionsController;
import com.sergio.multidownload.ui.vault.VaultListController;
import com.sergio.multidownload.ui.vault.VaultPinEntryController;
import com.sergio.multidownload.ui.vault.VaultPickerController;
import com.sergio.multidownload.ui.vault.VaultPinDialog;
import com.sergio.multidownload.ui.vault.VaultPlayerBridge;
import com.sergio.multidownload.ui.vault.VaultProgressReporter;
import com.sergio.multidownload.ui.vault.VaultSession;
import com.sergio.multidownload.ui.vault.VaultSnackbar;
import com.sergio.multidownload.ui.vault.VaultThumbLoader;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Cofre: videos privados encriptados AES-GCM com chave derivada
 * do PIN (PBKDF2). Ficheiros, capas e indice encriptados em
 * /storage/emulated/0/MultiDownloader/.private (oculta, com
 * .nomedia), fora dos dados internos da app. Lista como os Recentes (capa,
 * titulo, Video - tamanho - duracao). Adicionar e um ecra
 * interno com os videos do telemovel (MediaStore) agrupados
 * por data, selecao individual ou do grupo inteiro: sem
 * explorador exterior nem dialogos de escolha.
 */
public final class VaultController implements VaultSession {
    private final MainActivity activity;

    // Servicos/UI extraidos (pacotes services, utils,
    // data.models, ui.vault): este controlador fica com o
    // estado da sessao e a orquestracao dos fluxos.
    private final VaultKeyMetaStore keyMeta;
    private final VaultPinLockout lockout;
    private final VaultIndexStore indexStore;
    private final VaultPinVerifier verifier;
    private final VaultDeviceMedia deviceMedia;
    private final VaultOriginMatcher originMatcher;
    private final VaultShareService shareService;
    private final VaultSnackbar snackbar = new VaultSnackbar();
    private final VaultPinDialog pinDialogs;
    private final VaultThumbLoader thumbLoader;
    private final VaultListController vaultList;
    private final VaultPickerController picker;
    private final VaultPlayerBridge playerBridge;
    private final VaultImportController vaultImport;
    private final VaultItemActionsController itemActions;
    private final VaultPinEntryController pinEntry;
    private final VaultChangePinController changePin;
    private final VaultProgressReporter.Host progressHost;
    private View panel;
    private View lockedView;
    private View unlockedView;
    private TextView pinWaitText;
    private TextView progressText;
    private Button unlockButton;
    private Button tabVideos;
    private Button tabImages;
    private boolean selectionBusy;
    private View blackOverlay;
    private boolean imagesTab;
    private boolean pausedBlack;
    private int generation;
    private boolean unlocking;
    private boolean moving;
    private char[] pin; // so em memoria, apagado ao bloquear
    private byte[] vaultKey; // derivada do PIN, apagada ao bloquear
    private JSONArray index = new JSONArray();
    // Leitor interno avancado (video/imagens) do Cofre,
    // partilhado com os Recentes (sem PIN nesse modo).
    private VaultPlayerController player;
    private Runnable recentPlayerClose;
    private java.util.function.IntConsumer recentPlayerNavigate;
    private java.util.function.BooleanSupplier recentPlayerError;
    private final Set<String> returning = new HashSet<>();

    public VaultController(MainActivity activity) {
        this.activity = activity;
        keyMeta = new VaultKeyMetaStore(activity);
        // O monitor dos metodos synchronized originais
        // (bloqueio PIN, indice) continua a ser este objeto.
        lockout = new VaultPinLockout(activity, keyMeta, this);
        indexStore = new VaultIndexStore(activity, this,
                keyMeta::hasPin);
        verifier = new VaultPinVerifier(keyMeta, indexStore);
        deviceMedia = new VaultDeviceMedia(activity);
        originMatcher = new VaultOriginMatcher(activity);
        shareService = new VaultShareService(activity,
                StatusFileProvider::uriFor);
        pinDialogs = new VaultPinDialog(activity,
                lockout::pinWaitMessage);
        thumbLoader = new VaultThumbLoader(activity,
                new VaultThumbLoader.Host() {
                    @Override public boolean pinPresent() {
                        return pin != null;
                    }

                    @Override public char[] clonePin() {
                        return pin.clone();
                    }

                    @Override public byte[] cloneKeyOrNull() {
                        return vaultKey == null ? null
                                : vaultKey.clone();
                    }

                    @Override public int generation() {
                        return generation;
                    }
                });
        progressHost = new VaultProgressReporter.Host() {
            @Override public boolean isCurrent(int gen) {
                return gen == generation;
            }

            @Override public void showSnackbar(String text) {
                snackbar.show(text, true);
            }

            @Override public void showProgressText(String text) {
                if (progressText != null) {
                    progressText.setText(text);
                    progressText.setVisibility(View.VISIBLE);
                }
            }
        };
        vaultList = new VaultListController(activity,
                new VaultListController.Host() {
                    @Override public JSONArray index() {
                        return index;
                    }

                    @Override public boolean imagesTab() {
                        return imagesTab;
                    }

                    @Override public boolean pinPresent() {
                        return pin != null;
                    }

                    @Override public boolean selectionBusy() {
                        return selectionBusy;
                    }

                    @Override public boolean moving() {
                        return moving;
                    }

                    @Override public boolean returningEmpty() {
                        return returning.isEmpty();
                    }

                    @Override public void play(JSONObject item) {
                        // Sem duas reproducoes ao mesmo tempo
                        // (como nos Recentes): video do Cofre
                        // poe a musica em pausa.
                        if (!"image".equals(
                                item.optString("type"))) {
                            activity.music.pause();
                        }
                        playerBridge.play(item);
                    }

                    @Override public void confirmDelete() {
                        itemActions.confirmDeleteSelected();
                    }

                    @Override public void restoreSelected() {
                        itemActions.restoreSelected();
                    }

                    @Override public void shareSelected() {
                        itemActions.shareSelected();
                    }

                    @Override public void showPicker() {
                        picker.show();
                    }

                    @Override public LinearLayout bottomNav() {
                        return activity.bottomNav;
                    }

                    @Override public int dp(int value) {
                        return activity.dp(value);
                    }

                    @Override
                    public void showSelectionNav(Runnable onDelete,
                                                 Runnable onRestore) {
                        activity.showVaultSelectionNav(onDelete,
                                onRestore);
                    }

                    @Override public void restoreSelectionNav() {
                        activity.restoreVaultSelectionNav();
                    }
                }, thumbLoader);
        picker = new VaultPickerController(activity,
                new VaultPickerController.Host() {
                    @Override public boolean pinPresent() {
                        return pin != null;
                    }

                    @Override public boolean selectionBusy() {
                        return selectionBusy;
                    }

                    @Override public boolean imagesTab() {
                        return imagesTab;
                    }

                    @Override public int generation() {
                        return generation;
                    }

                    @Override public boolean moving() {
                        return moving;
                    }

                    @Override public void clearSelection() {
                        vaultList.clearSelection();
                    }

                    @Override public void moveSelected() {
                        vaultImport.moveSelected();
                    }

                    @Override public void hideLockedAndUnlocked() {
                        lockedView.setVisibility(View.GONE);
                        unlockedView.setVisibility(View.GONE);
                    }
                }, deviceMedia, thumbLoader);
        playerBridge = new VaultPlayerBridge(activity,
                new VaultPlayerBridge.Host() {
                    @Override public boolean pinPresent() {
                        return pin != null;
                    }

                    @Override public boolean selectionBusy() {
                        return selectionBusy;
                    }

                    @Override
                    public List<JSONObject> currentItems() {
                        return vaultList.currentItems();
                    }

                    @Override public char[] clonePin() {
                        return pin.clone();
                    }

                    @Override public byte[] cloneKeyOrNull() {
                        return vaultKey == null ? null
                                : vaultKey.clone();
                    }

                    @Override public int generation() {
                        return generation;
                    }

                    @Override
                    public void hideProgress(int gen) {
                        VaultController.this.hideProgress(gen);
                    }

                    @Override public boolean isVisible() {
                        return VaultController.this.isVisible();
                    }

                    @Override public void showUnlocked() {
                        VaultController.this.showUnlocked();
                    }

                    @Override public void toast(String text) {
                        activity.toast(text);
                    }
                }, shareService, progressHost);
        vaultImport = new VaultImportController(activity, this,
                vaultList, picker, snackbar, pinDialogs, lockout,
                verifier, indexStore, deviceMedia, originMatcher,
                progressHost);
        itemActions = new VaultItemActionsController(activity,
                this, vaultList, snackbar, pinDialogs, lockout,
                verifier, indexStore, shareService, thumbLoader,
                progressHost);
        pinEntry = new VaultPinEntryController(activity, this,
                pinDialogs, lockout, verifier, indexStore,
                originMatcher);
        changePin = new VaultChangePinController(activity, this,
                pinDialogs, lockout, verifier);
    }

    public void bind() {
        panel = activity.findViewById(R.id.vault_panel);
        lockedView = activity.findViewById(R.id.vault_locked);
        unlockedView = activity.findViewById(R.id.vault_unlocked);
        pinWaitText = activity.findViewById(R.id.vault_pin_wait);
        progressText = activity.findViewById(R.id.vault_progress);
        snackbar.bind(activity.findViewById(R.id.vault_snackbar),
                activity.findViewById(R.id.vault_snackbar_text),
                activity.findViewById(
                        R.id.vault_snackbar_progress));
        unlockButton = activity.findViewById(
                R.id.vault_unlock_button);
        tabVideos = activity.findViewById(R.id.vault_tab_videos);
        tabImages = activity.findViewById(R.id.vault_tab_images);
        blackOverlay = activity.findViewById(
                R.id.vault_black_overlay);
        vaultList.bindViews(activity);
        picker.bindViews(activity);
        tabVideos.setOnClickListener(v -> selectTab(false));
        tabImages.setOnClickListener(v -> selectTab(true));
        unlockButton.setOnClickListener(
                v -> pinEntry.showEntry());
        activity.findViewById(R.id.vault_options_button)
                .setOnClickListener(this::showOptionsMenu);
        activity.findViewById(R.id.vault_pick_back_button)
                .setOnClickListener(v -> showUnlocked());
        player = new VaultPlayerController(activity,
                new VaultPlayerController.Host() {
                    @Override
                    public void onPlayerClose() {
                        // Recentes: volta a lista dos Recentes,
                        // sem PIN nem trancar nada.
                        if (isRecentPlayerVisible()
                                && recentPlayerClose != null) {
                            recentPlayerClose.run();
                        } else {
                            playerBridge.close();
                        }
                    }

                    @Override
                    public void onPlayerNavigate(int delta) {
                        if (isRecentPlayerVisible()
                                && recentPlayerNavigate != null) {
                            recentPlayerNavigate.accept(delta);
                        } else {
                            playerBridge.navigate(delta);
                        }
                    }

                    @Override
                    public boolean onPlayerError() {
                        return isRecentPlayerVisible()
                                && recentPlayerError != null
                                && recentPlayerError.getAsBoolean();
                    }
                });
        player.bind();
        final VaultPlayerController boundPlayer = player;
        playerBridge.setPlayer(new VaultPlayerBridge.Player() {
            @Override public boolean isVisible() {
                return boundPlayer.isVisible();
            }

            @Override public boolean isRecentMode() {
                return boundPlayer.isRecentMode();
            }

            @Override public void hide() {
                boundPlayer.hide();
            }

            @Override
            public void showLoading(String title, int index,
                                    int count, boolean image) {
                boundPlayer.showLoading(title, index, count,
                        image);
            }

            @Override
            public void showVideo(File file, String title,
                                  int index, int count) {
                boundPlayer.showVideo(file, title, index, count);
            }

            @Override
            public void showImage(File file, String title,
                                  int index, int count) {
                boundPlayer.showImage(file, title, index, count);
            }

            @Override public void onVaultClosedOrLocked() {
                boundPlayer.onVaultClosedOrLocked();
            }

            @Override public void onPause() {
                boundPlayer.onPause();
            }
        });
        // Cofre existente (salt so nas prefs): copia ja o salt
        // para .private, sem esperar abrir o Cofre. Se limpar
        // dados/desinstalar antes da primeira abertura nesta
        // versao, o salt continua junto aos encriptados.
        keyMeta.ensureKeyMetaCopyAsync();
    }

    @Override public boolean isVisible() {
        return panel != null && panel.getVisibility() == View.VISIBLE;
    }

    // --------------------------------------- leitor nos Recentes

    /** Fechar/navegar do leitor quando aberto pelos
     *  Recentes (playlist em ui.recents.RecentsPlayer). */
    public void setRecentPlayerCallbacks(Runnable onClose,
            java.util.function.IntConsumer onNavigate,
            java.util.function.BooleanSupplier onError) {
        recentPlayerClose = onClose;
        recentPlayerNavigate = onNavigate;
        recentPlayerError = onError;
    }

    public boolean isRecentPlayerVisible() {
        return player != null && player.isRecentMode();
    }

    /** Recentes: reproduz no leitor interno, sem PIN nem
     *  FLAG_SECURE. Nao abre nem tranca o Cofre. */
    public void showRecentPlayer(android.net.Uri uri, String title,
                          int index, int count, boolean audio,
                          String coverPath) {
        if (player == null) return;
        player.showRecent(uri, title, index, count, audio,
                coverPath);
    }

    public void hideRecentPlayer() {
        if (player != null && player.isRecentMode()) {
            player.hide();
        }
    }

    /** Recentes: navegacao sem item tocavel -- controlos
     *  visiveis e icone do estado real. */
    public void showRecentPlayerControls() {
        if (player != null && player.isRecentMode()) {
            player.showControlsAfterFailedNavigate();
        }
    }

    public void showVault() {
        // Recentes do sistema/screenshots nunca mostram o Cofre.
        activity.getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_SECURE);
        panel.setVisibility(View.VISIBLE);
        if (activity.bottomNav != null) activity.bottomNav.bringToFront();
        if (activity.fab != null) activity.fab.setVisibility(View.GONE);
        activity.selectNav(1); // dentro do Mais
        // O Cofre vive so em MultiDownloader/.private na raiz:
        // sem todo o armazenamento pede autorizacao.
        if (!StoragePaths.hasAccess()) {
            activity.ensureStorageAccess(() -> { });
        } else {
            keyMeta.ensureKeyMetaCopyAsync();
        }
        // Ja aberto (ex.: regresso do player): lista, sem PIN.
        if (pin != null) showUnlocked();
        else {
            showLocked();
            pinEntry.maybeOpen();
        }
    }

    /** Voltar dentro do Cofre: picker -> lista, sem bloquear. */
    public boolean onBack() {
        if (playerBridge.isVisible()) {
            // Voltar do leitor: lista, sem trancar nem PIN.
            playerBridge.close();
            return true;
        }
        if (vaultList.selectionMode()) {
            // Voltar cancela a selecao, nao sai do Cofre.
            // Durante Eliminar/Restaurar consome sem cancelar.
            if (!selectionBusy) vaultList.exitSelection();
            return true;
        }
        if (picker.isPanelVisible() && pin != null) {
            showUnlocked();
            return true;
        }
        return false;
    }

    public void hidePanel() {
        // Limpar FLAG_SECURE logo a sair, antes do lock: se
        // algo no lock falhasse, a proibicao de captura ficava
        // posta na primeira tela do Mais (e no resto da app).
        activity.applyScreenshotPolicy(false);
        try {
            playerBridge.invalidateAndHide();
            shareService.deleteTemp();
            snackbar.hide();
            vaultList.clearSelection();
            pausedBlack = false;
            if (blackOverlay != null) {
                blackOverlay.setVisibility(View.GONE);
            }
            lock();
        } finally {
            // Painel GONE ANTES da limpeza final: limpar com o
            // Cofre ainda visivel deixava a camada segura da
            // janela posta no Mais (A26).
            if (panel != null) panel.setVisibility(View.GONE);
            activity.applyScreenshotPolicy(false);
        }
    }

    /** Menu de opcoes (⋮) do Cofre aberto. */
    private void showOptionsMenu(View anchor) {
        if (pin == null || selectionBusy
                || vaultList.selectionMode()) return;
        android.widget.PopupMenu menu =
                new android.widget.PopupMenu(activity, anchor);
        menu.getMenu().add(0, 1, 0, R.string.vault_change_pin);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) changePin.show();
            return true;
        });
        menu.show();
    }

    private void selectTab(boolean images) {
        if (pin == null || selectionBusy) return;
        if (images == imagesTab) return;
        vaultList.clearSelection();
        imagesTab = images;
        updateTabs();
        vaultList.invalidate();
        vaultList.renderList();
    }

    private void updateTabs() {
        if (tabVideos == null || tabImages == null) return;
        tabVideos.setBackgroundResource(imagesTab
                ? R.drawable.bg_button_secondary
                : R.drawable.bg_button_primary);
        tabImages.setBackgroundResource(imagesTab
                ? R.drawable.bg_button_primary
                : R.drawable.bg_button_secondary);
        tabVideos.setTextColor(imagesTab ? 0xFFFFFFFF
                : activity.getColor(R.color.on_primary));
        tabImages.setTextColor(imagesTab
                ? activity.getColor(R.color.on_primary)
                : 0xFFFFFFFF);
    }

    /** Bloqueia: apaga PIN da memoria e temporarios. */
    @Override public void lock() {
        generation++;
        playerBridge.onLock();
        snackbar.hide();
        pinDialogs.dismiss();
        unlocking = false;
        if (pin != null) {
            Arrays.fill(pin, '\0');
            pin = null;
        }
        if (vaultKey != null) {
            Arrays.fill(vaultKey, (byte) 0);
            vaultKey = null;
        }
        // So capas desencriptadas do Cofre saem da cache; as do
        // picker (media do telemovel) ficam para o Adicionar
        // abrir na hora outra vez.
        thumbLoader.clearVaultThumbs();
        selectionBusy = false;
        synchronized (returning) { returning.clear(); }
        vaultList.clearSelection();
        vaultList.onLock();
        if (!pausedBlack && blackOverlay != null) {
            blackOverlay.setVisibility(View.GONE);
        }
        index = new JSONArray();
        // Cache do picker fica (sem selecao): reabrir Adicionar
        // mostra na hora em vez de processar tudo outra vez.
        picker.onLock();
        shareService.deleteTemp();
        if (isVisible()) showLocked();
    }

    /**
     * onPause: ecra preto por cima de tudo + tranca (o leitor
     * interno para e o temporario desencriptado e apagado pelo
     * lock). FLAG_SECURE (posto ao abrir o Cofre) esconde
     * tambem nos recentes do sistema.
     */
    public void onActivityPause() {
        // Video dos Recentes a passar para a janela flutuante:
        // continua a tocar (onActivityStop trata do resto).
        if (!player.floatsOnLeave()) playerBridge.onPause();
        if (isVisible() && pin != null) {
            pausedBlack = true;
            if (blackOverlay != null) {
                blackOverlay.setVisibility(View.VISIBLE);
                blackOverlay.bringToFront();
            }
        }
        lock();
    }

    /**
     * Ao voltar a app: se saiu com o Cofre aberto, o preto sai
     * e o PIN e pedido outra vez antes de mostrar conteudo.
     * Voltar do leitor interno para a lista nao passa por aqui
     * (e interno, sem trancar nem pedir PIN).
     */
    /** Activity destruida: libertar o leitor partilhado
     *  (tambem no modo Recentes, que o lock nao fecha). */
    public void onActivityDestroy() {
        player.releaseFloating();
        playerBridge.onDestroy();
    }

    /** Ja nada se ve, nem a janela flutuante (fechada, ecra
     *  desligado ou recusada nas Definicoes): pausar. */
    public void onActivityStop() { playerBridge.onPause(); }

    public void onFloatingModeChanged(boolean floating) {
        player.onFloatingModeChanged(floating);
    }

    public void onActivityResume() {
        if (pausedBlack) {
            pausedBlack = false;
            if (blackOverlay != null) {
                blackOverlay.setVisibility(View.GONE);
            }
            if (isVisible()) {
                showLocked();
                pinEntry.maybeOpen();
            }
        } else if (isVisible() && pin == null) {
            // Ja estava no ecra do PIN: recalcula o tempo de
            // espera restante a partir da hora do sistema e
            // volta a pedir o PIN no dialogo.
            showLocked();
            pinEntry.maybeOpen();
        }
    }

    @Override public void showLocked() {
        boolean create = !indexStore.vaultExists();
        lockedView.setVisibility(View.VISIBLE);
        unlockedView.setVisibility(View.GONE);
        picker.hidePanel();
        ((TextView) activity.findViewById(R.id.vault_lock_title))
                .setText(create ? R.string.vault_create_pin
                        : R.string.vault_enter_pin);
        long waitMs = create ? 0 : lockout.pinLockRemainingMs();
        boolean waiting = waitMs > 0;
        if (pinWaitText != null) {
            pinWaitText.setVisibility(waiting
                    ? View.VISIBLE : View.GONE);
            if (waiting) pinWaitText.setText(lockout.pinWaitMessage(waitMs));
        }
        // O PIN pede-se no dialogo personalizado; o botao do
        // cartao so o (re)abre, tambem em espera (o dialogo
        // mostra o tempo restante com o campo desactivado).
        unlockButton.setEnabled(true);
        unlockButton.setText(create ? R.string.vault_create
                : R.string.vault_unlock);
    }

    @Override public void showUnlocked() {
        updateTabs();
        lockedView.setVisibility(View.GONE);
        picker.hidePanel();
        unlockedView.setVisibility(View.VISIBLE);
        vaultList.renderList();
    }

    // ------------------------------------------------- adicionar (interno)

    // ------------------------------------------------ Recentes no Cofre

    /** Cofre aberto: este registo esta no Cofre? Usado pelos
     *  Recentes para remover registos eliminados por estarem
     *  no Cofre em vez de os mostrar riscados. */
    public boolean isRecentInVault(JSONObject recent) {
        if (pin == null) return false;
        synchronized (VaultController.this) {
            for (int i = 0; i < index.length(); i++) {
                JSONObject entry = index.optJSONObject(i);
                if (entry != null
                        && VaultOriginMatcher.matchesVaultEntry(recent, entry)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Resultado do Trancar vindo dos Recentes. done=null =
     *  cancelado (PIN nao dado): a selecao fica como estava. */
    public interface LockCallback {
        void onLocked(Set<Long> doneIds, int failed);

        /** Encriptacao a arrancar (PIN ja aceite): quem
         *  chamou sai ja do modo selecao. */
        default void onLockStarted() { }

        /** Um item acabou de trancar (indice gravado e
         *  original apagado): sai ja da lista de quem chamou,
         *  sem esperar pelos restantes. */
        default void onItemLocked(long doneId) { }
    }

    // ------------------------------------------------------------ play/delete

    @Override public void hideProgress(int gen) {
        activity.runOnUiThread(() -> {
            if (gen == generation && progressText != null) {
                progressText.setVisibility(View.GONE);
            }
        });
    }

    // ---------------- VaultSession (estado partilhado)

    @Override public boolean pinPresent() {
        return pin != null;
    }

    @Override public boolean keyPresent() {
        return vaultKey != null;
    }

    @Override public char[] clonePin() {
        return pin.clone();
    }

    @Override public byte[] cloneKey() {
        return vaultKey.clone();
    }

    @Override public byte[] cloneKeyOrNull() {
        return vaultKey == null ? null : vaultKey.clone();
    }

    @Override public JSONArray index() {
        return index;
    }

    @Override public void setIndex(JSONArray index) {
        this.index = index;
    }

    @Override public int generation() {
        return generation;
    }

    @Override public boolean moving() {
        return moving;
    }

    @Override public void setMoving(boolean moving) {
        this.moving = moving;
    }

    @Override public boolean selectionBusy() {
        return selectionBusy;
    }

    @Override public void setSelectionBusy(boolean busy) {
        selectionBusy = busy;
    }

    @Override public boolean imagesTab() {
        return imagesTab;
    }

    @Override public Set<String> returning() {
        return returning;
    }

    @Override public Object monitor() {
        return this;
    }

    @Override public void toast(String text) {
        activity.toast(text);
    }

    @Override public void ensureStorageAccess() {
        activity.ensureStorageAccess(() -> { });
    }

    @Override public boolean unlocking() {
        return unlocking;
    }

    @Override public void setUnlocking(boolean unlocking) {
        this.unlocking = unlocking;
    }

    @Override
    public void setSession(char[] pin, byte[] key,
                           JSONArray index) {
        this.pin = pin;
        this.vaultKey = key;
        this.index = index;
    }

    /** Trancar videos dos Recentes (ver VaultImportController). */
    public void lockVideosFromRecents(List<JSONObject> recents,
                               LockCallback callback) {
        vaultImport.lockVideosFromRecents(recents,
                new VaultImportController.Callback() {
                    @Override
                    public void onLocked(Set<Long> doneIds,
                                         int failed) {
                        callback.onLocked(doneIds, failed);
                    }

                    @Override public void onLockStarted() {
                        callback.onLockStarted();
                    }

                    @Override public void onItemLocked(long id) {
                        callback.onItemLocked(id);
                    }
                });
    }

    private synchronized void saveIndex() throws Exception {
        if (vaultKey == null) return;
        byte[] keyCopy = vaultKey.clone();
        try {
            indexStore.saveIndexData(index, keyCopy);
        } finally {
            Arrays.fill(keyCopy, (byte) 0);
        }
    }

}
