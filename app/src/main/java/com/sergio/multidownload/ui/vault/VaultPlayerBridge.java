package com.sergio.multidownload.ui.vault;

import android.app.Activity;

import com.sergio.multidownload.R;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.services.vault.VaultShareService;
import com.sergio.multidownload.utils.vault.VaultCrypto;
import com.sergio.multidownload.utils.vault.VaultErrors;
import com.sergio.multidownload.utils.vault.VaultNames;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Ponte para o leitor interno do Cofre: desencripta o item
 * para a cache interna e navega anterior/seguinte. O leitor
 * em si (VaultPlayerController, pacote ui) entra pela
 * interface Player; sessao (PIN/chave/geracao) vem do host.
 */
public final class VaultPlayerBridge {
    public interface Player {
        boolean isVisible();
        /** Aberto pelos Recentes (sem PIN): o Cofre nao o
         *  fecha ao trancar/esconder o painel. */
        boolean isRecentMode();
        void hide();
        void showLoading(String title, int index, int count,
                         boolean image);
        void showVideo(File file, String title, int index,
                       int count);
        void showImage(File file, String title, int index,
                       int count);
        void onVaultClosedOrLocked();
        void onPause();
    }

    public interface Host {
        boolean pinPresent();
        boolean selectionBusy();
        List<JSONObject> currentItems();
        char[] clonePin();
        byte[] cloneKeyOrNull();
        int generation();
        void hideProgress(int generation);
        boolean isVisible();
        void showUnlocked();
        void toast(String text);
    }

    private final Activity activity;
    private final Host host;
    private final VaultShareService shareService;
    private final VaultProgressReporter.Host progressHost;
    private Player player;
    private List<JSONObject> playerItems = new ArrayList<>();
    private int playerIndex = -1;
    private int playerToken;

    public VaultPlayerBridge(Activity activity, Host host,
                             VaultShareService shareService,
                             VaultProgressReporter.Host progressHost) {
        this.activity = activity;
        this.host = host;
        this.shareService = shareService;
        this.progressHost = progressHost;
    }

    public void setPlayer(Player player) {
        this.player = player;
    }

    public boolean isVisible() {
        return player != null && player.isVisible();
    }

    /** Esconder o painel: invalida o token e esconde. O
     *  leitor dos Recentes nao e do Cofre: fica aberto. */
    public void invalidateAndHide() {
        playerToken++;
        if (player != null && player.isVisible()
                && !player.isRecentMode()) player.hide();
    }

    /** Trancar: invalida, esconde e esquece brilho/som.
     *  Com o leitor dos Recentes aberto (ex.: onPause a
     *  reproduzir), so pausa (onPause) -- nao fecha. */
    public void onLock() {
        playerToken++;
        if (player != null && player.isVisible()
                && !player.isRecentMode()) player.hide();
        if (player != null) player.onVaultClosedOrLocked();
    }

    public void onPause() {
        if (player != null && player.isVisible()) {
            player.onPause();
        }
    }

    /** Activity destruida (ex.: tema escuro automatico ou
     *  outra config fora do configChanges recria a
     *  Activity): fechar o leitor seja qual for o modo.
     *  Sem isto, o leitor dos Recentes -- que o lock()
     *  deliberadamente nao fecha -- ficava com o
     *  MediaPlayer a tocar sem UI para o parar. */
    public void onDestroy() {
        playerToken++;
        if (player != null && player.isVisible()) {
            player.hide();
        }
    }

    /**
     * Abre o leitor interno avancado do Cofre. Desencriptado so
     * na cache interna da app, apagado ao sair/navegar; voltar
     * vai a lista sem trancar nem pedir PIN.
     */
    public void play(JSONObject item) {
        if (!host.pinPresent() || host.selectionBusy() || player == null) return;
        playerItems = host.currentItems();
        playerIndex = -1;
        String id = item.optString("id", "");
        for (int i = 0; i < playerItems.size(); i++) {
            if (id.equals(playerItems.get(i).optString("id", ""))) {
                playerIndex = i;
                break;
            }
        }
        if (playerIndex < 0) {
            playerItems = new ArrayList<>();
            playerItems.add(item);
            playerIndex = 0;
        }
        openPlayerItem(playerIndex);
    }

    public void navigate(int delta) {
        int target = playerIndex + delta;
        if (!host.pinPresent() || target < 0
                || target >= playerItems.size()) {
            return;
        }
        openPlayerItem(target);
    }

    public void close() {
        playerToken++;
        if (player != null) player.hide();
        shareService.deleteTemp();
        host.hideProgress(host.generation());
        if (host.pinPresent() && host.isVisible()) host.showUnlocked();
    }

    private void openPlayerItem(int targetIndex) {
        if (!host.pinPresent() || targetIndex < 0
                || targetIndex >= playerItems.size()) {
            return;
        }
        playerIndex = targetIndex;
        JSONObject item = playerItems.get(targetIndex);
        boolean image = "image".equals(item.optString("type"));
        String id = item.optString("id", "");
        String name = item.optString("name",
                image ? "imagem.jpg" : "video.mp4");
        int dot = name.lastIndexOf('.');
        final String title = dot > 0 ? name.substring(0, dot) : name;
        player.showLoading(title, targetIndex,
                playerItems.size(), image);
        char[] pinCopy = host.clonePin();
        byte[] keyCopy = host.cloneKeyOrNull();
        final int gen = host.generation();
        final int token = ++playerToken;
        new Thread(() -> {
            try {
                File enc = new File(StoragePaths.privateDir(), id + ".vault");
                // Desencriptado so dentro da app (cache interna):
                // na pasta partilhada qualquer app com acesso ao
                // armazenamento copiava o conteudo do Cofre.
                File tempDir = new File(activity.getCacheDir(),
                        "vault_temp");
                if (!tempDir.isDirectory()) tempDir.mkdirs();
                // Um so desencriptado de cada vez.
                File[] old = tempDir.listFiles();
                if (old != null) {
                    for (File f : old) f.delete();
                }
                File temp = new File(tempDir,
                        "player-" + id + VaultNames.extensionOf(name));
                long playBytes = item.optLong("size", 0);
                if (playBytes <= 0) playBytes = enc.length();
                if (tempDir.getUsableSpace() > 0
                        && tempDir.getUsableSpace() < playBytes) {
                    throw new IOException("ENOSPC");
                }
                VaultProgressReporter progress = new VaultProgressReporter(activity, progressHost,
                        1, playBytes, gen,
                        VaultProgressReporter.PROGRESS_DECRYPT_TEXT);
                progress.startItem(1, 0, playBytes);
                VaultCrypto.decryptFile(enc, temp, pinCopy, keyCopy,
                        progress::bytes);
                progress.finish();
                host.hideProgress(gen);
                Arrays.fill(pinCopy, '\0');
                if (keyCopy != null) Arrays.fill(keyCopy, (byte) 0);
                if (gen != host.generation() || token != playerToken) {
                    temp.delete();
                    return;
                }
                activity.runOnUiThread(() -> {
                    if (gen != host.generation() || token != playerToken
                            || !host.pinPresent()) {
                        temp.delete();
                        return;
                    }
                    if (image) {
                        player.showImage(temp, title, targetIndex,
                                playerItems.size());
                    } else {
                        player.showVideo(temp, title, targetIndex,
                                playerItems.size());
                    }
                });
            } catch (Exception e) {
                host.hideProgress(gen);
                Arrays.fill(pinCopy, '\0');
                if (keyCopy != null) Arrays.fill(keyCopy, (byte) 0);
                if (token == playerToken) shareService.deleteTemp();
                String reason = VaultErrors.failureReason(activity, e);
                activity.runOnUiThread(() -> {
                    if (token != playerToken) return;
                    if (player != null) player.hide();
                    host.toast(reason != null ? reason
                            : activity.getString(
                                    R.string.vault_play_failed));
                    if (host.pinPresent() && host.isVisible()) host.showUnlocked();
                });
            }
        }).start();
    }
}
