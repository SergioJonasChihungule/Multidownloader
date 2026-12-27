package com.sergio.multidownload.ui.vault;

import org.json.JSONArray;

import java.util.Set;

/**
 * Sessao do Cofre partilhada pelos controladores de fluxo
 * (importar, acoes): PIN/chave so em memoria, indice,
 * geracao e flags de trabalho. Implementada pelo
 * VaultController, que continua dono do estado; o monitor
 * e o dele, como nos synchronized originais.
 */
public interface VaultSession {
    boolean pinPresent();
    boolean keyPresent();
    char[] clonePin();
    byte[] cloneKey();
    byte[] cloneKeyOrNull();
    JSONArray index();
    void setIndex(JSONArray index);
    int generation();
    boolean moving();
    void setMoving(boolean moving);
    boolean selectionBusy();
    void setSelectionBusy(boolean busy);
    boolean imagesTab();
    boolean unlocking();
    void setUnlocking(boolean unlocking);
    /** PIN provado: guarda PIN/chave/indice da sessao. */
    void setSession(char[] pin, byte[] key, JSONArray index);
    Set<String> returning();
    Object monitor();
    void toast(String text);
    void ensureStorageAccess();
    void showLocked();
    /** Tranca ja (apaga PIN/chave da sessao). */
    void lock();
    void showUnlocked();
    boolean isVisible();
    void hideProgress(int generation);
}
