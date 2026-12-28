package com.sergio.multidownload.ui;

import com.sergio.multidownload.download.fetch.VideoLinks;
import com.sergio.multidownload.ui.download.DownloadOptionsDialog;
import com.sergio.multidownload.ui.download.NotVideoDialog;
import com.sergio.multidownload.ui.download.StorageAccessGate;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recebe links partilhados de outras apps e mostra só o diálogo
 * compacto Completo / Trecho, sem abrir a interface principal.
 */
public class ShareActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String shared = null;
        Intent intent = getIntent();
        if (intent != null && Intent.ACTION_SEND.equals(intent.getAction())) {
            shared = intent.getStringExtra(Intent.EXTRA_TEXT);
        }
        String url = extractUrl(shared);
        if (url == null) {
            Toast.makeText(this, "Não encontrei um link válido.",
                    Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        if (VideoLinks.check(url) == VideoLinks.Kind.NOT_VIDEO) {
            NotVideoDialog.show(this, url, this::finish);
            return;
        }
        if (!android.os.Environment.isExternalStorageManager()) {
            StorageAccessGate.ask(this,
                    text -> Toast.makeText(this, text,
                            Toast.LENGTH_LONG).show(),
                    this::finish);
            return;
        }
        showDialog(url);
    }

    private void showDialog(String url) {
        // Mesmo dialogo compacto da app (Completo | Trecho,
        // duracao primeiro, tamanhos conforme descobertos).
        String cookies = android.webkit.CookieManager.getInstance()
                .getCookie(url);
        com.sergio.multidownload.ui.download.DownloadOptionsDialog
                .show(this, url, cookies, this::finish,
                        new com.sergio.multidownload.ui.download
                                .DownloadOptionsDialog.Host() {
                            @Override
                            public boolean ensureStorageAccess(
                                    Runnable proceed) {
                                // Ja autorizado em onCreate.
                                proceed.run();
                                return true;
                            }

                            @Override
                            public void toast(String text) {
                                Toast.makeText(ShareActivity.this,
                                        text, Toast.LENGTH_LONG)
                                        .show();
                            }

                            @Override
                            public void onCancel() {
                                finish();
                            }
                        });
    }

    private String extractUrl(String text) {
        if (text == null) return null;
        Matcher matcher = Pattern.compile("https?://\\S+").matcher(text);
        if (!matcher.find()) return null;
        return matcher.group().replaceAll("[),.]+$", "");
    }
}
