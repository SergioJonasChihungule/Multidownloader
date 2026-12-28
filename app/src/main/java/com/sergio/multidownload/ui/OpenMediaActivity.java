package com.sergio.multidownload.ui;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import com.sergio.multidownload.utils.Quiet;

/**
 * «Abrir com» de outras apps: entrega o audio ou o video a
 * MainActivity, na janela normal da app. Sem isto, cada ficheiro
 * abria mais uma copia da interface dentro da app que o enviou.
 */
public class OpenMediaActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent from = getIntent();
        if (from != null && from.getData() != null) {
            Intent open = new Intent(this, MainActivity.class)
                    .setAction(Intent.ACTION_VIEW)
                    .setDataAndType(from.getData(), from.getType())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            try {
                // A licenca para ler acaba com esta Activity:
                // passa a da MainActivity.
                startActivity(new Intent(open).addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION));
            } catch (SecurityException notGranted) {
                Quiet.note(notGranted);
                startActivity(open);
            }
        }
        finish();
    }
}
