package com.sergio.multidownload.ui.download;

import com.sergio.multidownload.data.AppSettings;
import com.sergio.multidownload.ui.clip.ClipParams;

import com.sergio.multidownload.ui.clip.ClipController;

import com.sergio.multidownload.download.engine.DownloadStarter;

import com.sergio.multidownload.download.fetch.ClipPreviewFetcher;

import com.sergio.multidownload.download.fetch.PlaylistLinks;

import com.sergio.multidownload.download.fetch.SizeFetcher;

import android.app.Activity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.StorageSpace;

import java.util.ArrayList;
import java.util.List;

/** Dialogo compacto de download: 1) descobre a duracao,
 *  2) Completo | Trecho, 3) Baixar. Completo: video com
 *  spinner todas as qualidades possiveis ate 1080p (720p preferido) ou
 *  audio MP3/M4A; tamanhos apresentados conforme sao
 *  descobertos. Trecho abre o dialogo de recorte. */
public final class DownloadOptionsDialog {

    public interface Host {
        boolean ensureStorageAccess(Runnable proceed);
        void toast(String text);
        default void onCancel() { }
    }

    private DownloadOptionsDialog() { }

    public static void show(Activity activity, String url,
            String cookies, Runnable afterStart, Host host) {
        show(activity, url, cookies, afterStart, host, null);
    }

    /** initialClip: parametros do trecho anterior (Repetir
     *  nos Recentes) — formato/qualidade pre-selecionados e
     *  inicio/fim lembrados ao abrir o recorte. */
    public static void show(Activity activity, String url,
            String cookies, Runnable afterStart, Host host,
            com.sergio.multidownload.ui.clip.ClipParams
                    initialClip) {
        View view = activity.getLayoutInflater()
                .inflate(R.layout.dialog_download, null);
        android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(activity)
                        .setView(view)
                        .create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(
                            android.graphics.Color.TRANSPARENT));
        }
        AppSettings settings = new AppSettings(activity);
        DownloadChoice choice =
                new DownloadChoice(settings.quality());
        choice.videoSelected = settings.format()
                == AppSettings.FORMAT_VIDEO;
        choice.audioMp3 = settings.format()
                != AppSettings.FORMAT_M4A;
        if (initialClip != null) {
            choice.videoSelected = !initialClip.audioMp3;
            choice.audioMp3 = true;
            choice.rememberQuality(initialClip.quality);
        }
        // O utilizador mexeu na escolha completa depois de
        // abrir: ao entrar no recorte manda a escolha nova,
        // nao o formato/qualidade lembrados (os tempos
        // lembrados mantem-se).
        boolean[] choiceTouched = {false};
        boolean[] finished = {false};
        boolean[] clipPreloaded = {false};
        TextView durationView =
                view.findViewById(R.id.option_duration);
        TextView storageView =
                view.findViewById(R.id.option_storage);
        TextView clipView = view.findViewById(R.id.option_clip);
        TextView videoSize =
                view.findViewById(R.id.option_video_size);
        TextView audioSize =
                view.findViewById(R.id.option_audio_size);
        Spinner qualitySpinner =
                view.findViewById(R.id.option_quality_spinner);
        Spinner audioSpinner =
                view.findViewById(R.id.option_audio_spinner);

        // Espaco livre do armazenamento interno, sempre
        // visivel; se a escolha conhecida nao couber, avisa
        // a vermelho (nao bloqueia: o tamanho pode mudar).
        Runnable refreshStorage = () -> {
            long free = StorageSpace.availableBytes();
            long selected = choice.videoSelected
                    ? choice.selectedVideoBytes()
                    : choice.selectedAudioBytes();
            // Pico real ~2x a escolha (faixas + mux antes
            // de apagar as faixas): avisar abaixo disso.
            boolean insufficient = free >= 0 && selected > 0
                    && selected > free / 2;
            storageView.setText(StorageSpace.label(activity, free)
                    + (insufficient ? activity.getString(
                            R.string
                                    .storage_insufficient_for_choice)
                            : ""));
            storageView.setTextColor(activity.getColor(
                    insufficient ? R.color.error
                            : R.color.text_secondary));
        };
        Runnable refreshSelection = () -> {
            view.findViewById(R.id.option_video)
                    .setBackgroundResource(choice.videoSelected
                            ? R.drawable.bg_option_selected
                            : R.drawable.bg_input);
            view.findViewById(R.id.option_audio_card)
                    .setBackgroundResource(choice.videoSelected
                            ? R.drawable.bg_input
                            : R.drawable.bg_option_selected);
            refreshStorage.run();
        };
        Runnable refreshSizes = () -> {
            videoSize.setText(sizeText(activity,
                    choice.selectedVideoBytes(),
                    choice.sizesComplete));
            audioSize.setText(sizeText(activity,
                    choice.selectedAudioBytes(),
                    choice.sizesComplete));
            refreshStorage.run();
        };
        Runnable refreshQualities = () -> {
            List<String> labels = new ArrayList<>();
            int selected = 0;
            for (int i = 0; i < choice.qualities().size(); i++) {
                int quality = choice.qualities().get(i);
                labels.add(quality + "p");
                if (quality == choice.selectedQuality) selected = i;
            }
            ArrayAdapter<String> adapter = new ArrayAdapter<>(
                    activity, R.layout.spinner_item,
                    labels);
            adapter.setDropDownViewResource(
                    R.layout.spinner_dropdown_item);
            qualitySpinner.setAdapter(adapter);
            qualitySpinner.setSelection(selected);
        };

        qualitySpinner.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(AdapterView<?> parent,
                            View item, int position, long id) {
                        if (position < choice.qualities().size()) {
                            // So conta como escolha do utilizador
                            // se mudar a qualidade preferida; o
                            // setSelection programatico nao trava
                            // a preferencia pelos 720p.
                            int quality =
                                    choice.qualities().get(position);
                            if (quality != choice.selectedQuality) {
                                choice.pickQuality(quality);
                                choice.videoSelected = true;
                                choiceTouched[0] = true;
                            }
                            refreshSelection.run();
                            refreshSizes.run();
                        }
                    }

                    @Override
                    public void onNothingSelected(
                            AdapterView<?> parent) { }
                });
        ArrayAdapter<String> audioAdapter = new ArrayAdapter<>(
                activity, R.layout.spinner_item,
                new String[] {"MP3", "M4A"});
        audioAdapter.setDropDownViewResource(
                R.layout.spinner_dropdown_item);
        audioSpinner.setAdapter(audioAdapter);
        audioSpinner.setSelection(choice.audioMp3 ? 0 : 1);
        audioSpinner.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(AdapterView<?> parent,
                            View item, int position, long id) {
                        boolean mp3 = position == 0;
                        // A primeira chamada vem do proprio spinner.
                        boolean mp3Changed = mp3 != choice.audioMp3;
                        if (mp3Changed) choiceTouched[0] = true;
                        choice.audioMp3 = mp3;
                        if (mp3Changed) choice.videoSelected = false;
                        refreshSelection.run();
                        refreshSizes.run();
                    }

                    @Override
                    public void onNothingSelected(
                            AdapterView<?> parent) { }
                });

        view.findViewById(R.id.option_video).setOnClickListener(v -> {
            if (!choice.videoSelected) choiceTouched[0] = true;
            choice.videoSelected = true;
            refreshSelection.run();
        });
        view.findViewById(R.id.option_audio_card)
                .setOnClickListener(v -> {
                    if (choice.videoSelected) choiceTouched[0] = true;
                    choice.videoSelected = false;
                    refreshSelection.run();
                });
        // Completo ja esta aberto; Trecho abre o recorte
        // (so acima de 4 min, quando a duracao o confirma;
        // no Repetir de um trecho ja se sabe que era trecho,
        // fica disponivel logo, sem esperar pela duracao).
        clipView.setEnabled(initialClip != null);
        clipView.setAlpha(initialClip != null ? 1f : 0.45f);
        clipView.setOnClickListener(v -> {
            finished[0] = true;
            dialog.dismiss();
            com.sergio.multidownload.ui.clip.ClipParams
                    clipParams = initialClip;
            if (clipParams != null && choiceTouched[0]) {
                clipParams = clipParams.withFormat(
                        !choice.videoSelected,
                        choice.selectedQuality);
            }
            com.sergio.multidownload.ui.clip.ClipController.show(
                    activity, url, cookies,
                    choice.maxQuality > 0 ? choice.maxQuality
                            : choice.selectedQuality,
                    clipParams,
                    (audioMp3, quality, startMs, endMs,
                                    liveClip, timelineMs) -> {
                        host.ensureStorageAccess(() -> {
                            DownloadStarter.startClip(activity, url,
                                    cookies, audioMp3, quality,
                                    startMs, endMs,
                                    Math.max(timelineMs / 1000,
                                            com.sergio.multidownload
                                                    .download.fetch
                                                    .SizeFetcher
                                                    .durationSecondsFor(url)),
                                    liveClip);
                            host.toast(activity.getString(
                                    R.string.download_starting));
                        });
                        if (afterStart != null) afterStart.run();
                    }, host::onCancel);
        });
        view.findViewById(R.id.option_download)
                .setOnClickListener(v -> {
                    finished[0] = true;
                    dialog.dismiss();
                    host.ensureStorageAccess(() -> {
                        if (choice.videoSelected) {
                            DownloadStarter.start(activity, url, cookies,
                                    false, choice.selectedQuality);
                        } else {
                            DownloadStarter.start(activity, url, cookies,
                                    true, 1080, choice.audioMp3);
                        }
                        host.toast(activity.getString(
                                R.string.download_starting));
                    });
                    if (afterStart != null) afterStart.run();
                });
        view.findViewById(R.id.option_cancel)
                .setOnClickListener(v -> {
                    finished[0] = true;
                    dialog.dismiss();
                    host.onCancel();
                });
        // Video aberto a partir de uma playlist: pode-se passar a
        // escolher dela, sem ir buscar o link da playlist.
        String playlist = PlaylistLinks.playlistOf(url);
        if (playlist != null && initialClip == null) {
            View playlistView =
                    view.findViewById(R.id.option_playlist);
            playlistView.setVisibility(View.VISIBLE);
            playlistView.setOnClickListener(v -> {
                finished[0] = true;
                dialog.dismiss();
                PlaylistDialog.show(activity, playlist, afterStart,
                        host);
            });
        }
        dialog.setOnCancelListener(d -> {
            if (!finished[0]) host.onCancel();
        });

        refreshQualities.run();
        refreshSelection.run();
        refreshSizes.run();
        dialog.show();
        if (initialClip != null && !clipPreloaded[0]) {
            // Repetir de trecho: pre-visualizacao a caminho
            // ja, sem esperar pela duracao confirmar >4 min.
            clipPreloaded[0] = true;
            ClipPreviewFetcher.fetchClipPreview(activity, url, cookies,
                    (t2, d2, s2, f2, h2, o2) -> { });
        }
        // 1) Duracao primeiro (corrida rapida em paralelo com
        // os tamanhos): mal chega, o Trecho fica disponivel
        // se passar de 4 min. 2) Tamanhos um a um conforme
        // sao descobertos, sem esperar pelo conjunto.
        SizeFetcher.fetchSizes(activity, url, cookies,
                (qualities, videoBytes, audioBytes, mp3Bytes,
                        complete) -> {
                    if (!dialog.isShowing()) return;
                    if (complete && SizeFetcher.hasNoVideo(url)) {
                        finished[0] = true;
                        dialog.dismiss();
                        NotVideoDialog.show(activity, url,
                                host::onCancel);
                        return;
                    }
                    long durSec =
                            SizeFetcher.durationSecondsFor(url);
                    if (durSec > 0) {
                        // Live a decorrer: durSec e o tempo
                        // decorrido; Trecho disponivel com
                        // >4 min de live, como nos outros.
                        boolean live =
                                com.sergio.multidownload.utils
                                        .LiveInfo.isLive(url);
                        durationView.setText(activity.getString(
                                live ? R.string
                                        .download_duration_live
                                        : R.string.download_duration,
                                FormatUtils.formatDuration(durSec)));
                        boolean clipOk = durSec > 240
                                || initialClip != null;
                        clipView.setEnabled(clipOk);
                        clipView.setAlpha(clipOk ? 1f : 0.45f);
                        if (clipOk && !clipPreloaded[0]) {
                            clipPreloaded[0] = true;
                            ClipPreviewFetcher.fetchClipPreview(activity,
                                    url, cookies,
                                    (t2, d2, s2, f2, h2, o2) -> { });
                        }
                    } else if (complete) {
                        durationView.setText(activity.getString(
                                R.string.download_duration_unknown));
                    }
                    if (choice.updateSizes(qualities, videoBytes,
                            audioBytes, mp3Bytes, complete)) {
                        refreshQualities.run();
                    }
                    refreshSizes.run();
                });
        if (dialog.getWindow() != null) {
            int width = (int) (activity.getResources()
                    .getDisplayMetrics().widthPixels * 0.92);
            dialog.getWindow().setLayout(width,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private static String sizeText(Activity activity, long bytes,
                                   boolean complete) {
        if (bytes > 0) return FormatUtils.formatSize(bytes);
        return activity.getString(complete
                ? R.string.download_size_unknown
                : R.string.download_size_loading);
    }
}
