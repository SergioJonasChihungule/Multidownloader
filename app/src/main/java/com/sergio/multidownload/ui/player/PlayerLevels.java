package com.sergio.multidownload.ui.player;

import android.app.Activity;
import android.content.Context;
import android.media.AudioManager;
import android.view.WindowManager;

/** Brilho/volume do leitor do Cofre: "normal" = valores de
 *  fora do leitor, capturados a cada abertura e repostos ao
 *  sair; "lembrado" = valores escolhidos no leitor,
 *  reaplicados entre videos/imagens sem sair do Cofre e
 *  esquecidos ao sair/trancar o Cofre. Extraido de
 *  VaultPlayerController sem mudar comportamento. O leitor da
 *  aba Video usa-o da mesma forma, ate se sair da aba. */
public final class PlayerLevels {
    private final Activity activity;
    private float normalBrightness = -1f;
    private int normalVolume = -1;
    private boolean levelsApplied;
    private boolean hasRememberedBrightness;
    private float rememberedBrightness;
    private float appliedBrightness = -1f;
    private boolean hasRememberedVolume;
    private int rememberedVolume;
    private int appliedVolume = -1;

    public PlayerLevels(Activity activity) {
        this.activity = activity;
    }

    /** Sair/trancar o Cofre: esquece os lembrados e repoe ja
     *  os normais se o leitor ainda estiver aberto. */
    public void onVaultClosedOrLocked(boolean imageMode) {
        syncRemembered(imageMode);
        restoreNormal();
        hasRememberedBrightness = false;
        hasRememberedVolume = false;
        appliedBrightness = -1f;
        appliedVolume = -1;
    }

    /** Gesto de brilho: aplica e fica lembrado. */
    public void rememberBrightness(float value) {
        setBrightness(value);
        rememberedBrightness = value;
        hasRememberedBrightness = true;
        appliedBrightness = value;
    }

    /** Gesto de volume ja aplicado: fica lembrado. */
    public void noteVolumeApplied(int value) {
        rememberedVolume = value;
        hasRememberedVolume = true;
        appliedVolume = value;
    }

    public void captureNormal() {
        normalBrightness = activity.getWindow()
                .getAttributes().screenBrightness;
        try {
            normalVolume = currentVolume();
        } catch (Exception ignored) {
            normalVolume = -1;
        }
        levelsApplied = true;
        appliedBrightness = normalBrightness;
        appliedVolume = normalVolume;
    }

    public void applyRemembered(boolean imageMode) {
        if (imageMode) {
            // Brilho definido no video nao se aplica nas
            // imagens: volta ao normal (o lembrado fica
            // guardado para o proximo video).
            setBrightness(normalBrightness);
            appliedBrightness = normalBrightness;
        } else if (hasRememberedBrightness) {
            setBrightness(rememberedBrightness);
            appliedBrightness = rememberedBrightness;
        }
        if (hasRememberedVolume) {
            try {
                AudioManager audio = audioManager();
                int max = audio.getStreamMaxVolume(
                        AudioManager.STREAM_MUSIC);
                int value = Math.max(0,
                        Math.min(max, rememberedVolume));
                audio.setStreamVolume(
                        AudioManager.STREAM_MUSIC, value, 0);
                appliedVolume = value;
            } catch (Exception ignored) {
            }
        }
    }

    /** Mudancas fora dos gestos (teclas de volume) tambem sao
     *  valores escolhidos no leitor: passam a lembrados. */
    public void syncRemembered(boolean imageMode) {
        if (!levelsApplied) return;
        try {
            int volume = currentVolume();
            if (volume != appliedVolume) {
                rememberedVolume = volume;
                hasRememberedVolume = true;
                appliedVolume = volume;
            }
        } catch (Exception ignored) {
        }
        float brightness = activity.getWindow()
                .getAttributes().screenBrightness;
        if (!imageMode && brightness >= 0
                && Math.abs(brightness - appliedBrightness)
                        > 0.001f) {
            rememberedBrightness = brightness;
            hasRememberedBrightness = true;
            appliedBrightness = brightness;
        }
    }

    public void restoreNormal() {
        if (!levelsApplied) return;
        levelsApplied = false;
        WindowManager.LayoutParams attrs =
                activity.getWindow().getAttributes();
        attrs.screenBrightness = normalBrightness;
        activity.getWindow().setAttributes(attrs);
        if (normalVolume >= 0) {
            try {
                audioManager().setStreamVolume(
                        AudioManager.STREAM_MUSIC, normalVolume, 0);
            } catch (Exception ignored) {
            }
        }
        appliedBrightness = normalBrightness;
        appliedVolume = normalVolume;
    }

    public AudioManager audioManager() {
        return (AudioManager) activity.getSystemService(
                Context.AUDIO_SERVICE);
    }

    public int currentVolume() {
        return audioManager().getStreamVolume(
                AudioManager.STREAM_MUSIC);
    }

    public float currentBrightness() {
        float value = activity.getWindow().getAttributes()
                .screenBrightness;
        return value < 0 ? 0.5f : value;
    }

    public void setBrightness(float value) {
        WindowManager.LayoutParams attrs =
                activity.getWindow().getAttributes();
        attrs.screenBrightness = value;
        activity.getWindow().setAttributes(attrs);
    }
}
