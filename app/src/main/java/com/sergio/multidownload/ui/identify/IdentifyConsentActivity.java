package com.sergio.multidownload.ui.identify;

import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.Lang;
import com.sergio.multidownload.utils.Quiet;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

/** Transparente: so pede as autorizacoes do mosaico e sai, para a app
 *  que esta a tocar voltar ao ecra enquanto o servico ouve. */
public final class IdentifyConsentActivity extends Activity {
    private static final int PERMISSIONS = 1;
    private static final int CAPTURE = 2;

    static Intent intent(Context context) {
        return new Intent(context, IdentifyConsentActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /** O pedido do Android para ouvir o que o telemovel toca. */
    static Intent captureIntent(Context context) {
        MediaProjectionManager manager = context.getSystemService(
                MediaProjectionManager.class);
        // O ecra inteiro: escolhendo uma so app, ela abria outra vez
        // por cima do que esta a tocar.
        return Build.VERSION.SDK_INT >= 34
                ? manager.createScreenCaptureIntent(MediaProjectionConfig
                        .createConfigForDefaultDisplay())
                : manager.createScreenCaptureIntent();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Lang.update(this);
        // Refeita com um pedido ja no ecra: a resposta chega na mesma.
        if (savedInstanceState != null) return;
        if (allowed(Manifest.permission.RECORD_AUDIO)
                && allowed(Manifest.permission.POST_NOTIFICATIONS)) {
            askCapture();
        } else {
            requestPermissions(new String[]{
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.POST_NOTIFICATIONS},
                    PERMISSIONS);
        }
    }

    private boolean allowed(String permission) {
        return checkSelfPermission(permission)
                == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int request,
            String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        // Sem notificacoes o resultado aparece num aviso curto.
        if (allowed(Manifest.permission.RECORD_AUDIO)) {
            askCapture();
        } else {
            leave(R.string.identify_permission);
        }
    }

    private void askCapture() {
        try {
            startActivityForResult(captureIntent(this), CAPTURE);
        } catch (RuntimeException e) {
            Quiet.note(e);
            leave(R.string.identify_failed);
        }
    }

    @Override
    protected void onActivityResult(int request, int result,
                                    Intent data) {
        super.onActivityResult(request, result, data);
        if (request != CAPTURE) return;
        if (result != RESULT_OK || data == null) {
            finish();
            return;
        }
        try {
            IdentifyService.start(this, result, data);
            finish();
        } catch (RuntimeException e) {
            Quiet.note(e);
            leave(R.string.identify_failed);
        }
    }

    private void leave(int text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
        finish();
    }
}
