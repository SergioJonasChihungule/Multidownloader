package com.sergio.multidownload.ui.cleanup;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.media.MediaScannerConnection;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.sergio.multidownload.R;
import com.sergio.multidownload.cleanup.AppCache;
import com.sergio.multidownload.cleanup.CleanFile;
import com.sergio.multidownload.cleanup.Cleaner;
import com.sergio.multidownload.cleanup.Kind;
import com.sergio.multidownload.cleanup.PhoneIndex;
import com.sergio.multidownload.cleanup.PhoneScan;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.music.MusicLibrary;
import com.sergio.multidownload.ui.download.StorageAccessGate;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.Lang;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.video.VideoLibrary;

import java.io.File;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Limpeza (aba Mais): mostra o que ocupa espaco e apaga so o que
 *  se escolher. O Cofre fica de fora (VaultGuard). */
public final class CleanupActivity extends Activity {
    /** O navegador esvazia a cache dele em segundo plano. */
    private static final long BROWSER_CLEAR_MS = 1500;

    /** Pela ordem de Kind. */
    private static final int[] NAMES = {R.string.cleanup_duplicates,
            R.string.cleanup_large, R.string.cleanup_trash,
            R.string.cleanup_temporary, R.string.cleanup_installers};
    private static final int[] HINTS = {
            R.string.cleanup_duplicates_hint,
            R.string.cleanup_large_hint, R.string.cleanup_trash_hint,
            R.string.cleanup_temporary_hint,
            R.string.cleanup_installers_hint};

    private static final int[] ICONS = {R.drawable.ic_copy,
            R.drawable.ic_file, R.drawable.ic_delete,
            R.drawable.ic_timer, R.drawable.ic_download};
    /** Circulos: turquesa, roxo, vermelho, azul e verde. */
    private static final int[] COLORS = {0xFF00796B, 0xFF6A3FB5,
            0xFFC62828, 0xFF1565C0, 0xFF1E7A46};

    private final ExecutorService worker =
            Executors.newSingleThreadExecutor();
    private final Cleaner cleaner = new Cleaner();
    private volatile boolean closed;
    private boolean started;
    /** Percentagem dos duplicados ja comparados. */
    private volatile int compared;
    /** Texto do cartao dos duplicados enquanto se compara. */
    private TextView comparing;
    private boolean deleting;
    /** -1 enquanto se mede. */
    private long cacheSize = -1;
    /** Ferramenta aberta, ou null na lista das ferramentas. */
    private Kind open;

    private FileThumbs thumbs;
    private CleanupAdapter adapter;
    private LinearLayout tools;
    private TextView title;
    private TextView selectAll;
    private Button delete;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Lang.update(this);
        setContentView(R.layout.activity_cleanup);
        tools = findViewById(R.id.cleanup_tools);
        title = findViewById(R.id.cleanup_title);
        selectAll = findViewById(R.id.cleanup_select_all);
        delete = findViewById(R.id.cleanup_delete);
        thumbs = new FileThumbs(this);
        adapter = new CleanupAdapter(this, thumbs, Environment
                .getExternalStorageDirectory().getPath());
        ListView list = findViewById(R.id.cleanup_list);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (deleting) return;
            adapter.toggle(position);
            showSelection();
        });
        selectAll.setOnClickListener(v -> {
            if (deleting) return;
            adapter.chooseAll(!adapter.isAllChosen());
            showSelection();
        });
        delete.setOnClickListener(v -> confirmDelete());
        findViewById(R.id.cleanup_back)
                .setOnClickListener(v -> onBackPressed());
        findViewById(R.id.cleanup_root)
                .setOnApplyWindowInsetsListener((v, insets) -> {
                    Insets bars = insets.getInsets(
                            WindowInsets.Type.systemBars()
                                    | WindowInsets.Type.displayCutout());
                    v.setPadding(bars.left, bars.top, bars.right,
                            bars.bottom);
                    return WindowInsets.CONSUMED;
                });
    }

    @Override
    protected void onResume() {
        super.onResume();
        // O acesso aos ficheiros pode ter sido dado la fora.
        if (!started && StoragePaths.hasAccess()) {
            started = true;
            scan();
        }
        if (cacheSize < 0) measureCache();
        showTools();
    }

    @Override
    protected void onDestroy() {
        closed = true;
        // O que ja se mandou apagar acaba; a procura para.
        worker.shutdown();
        thumbs.close();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (open == null) {
            super.onBackPressed();
        } else {
            showFiles(null);
        }
    }

    private void onUi(Runnable run) {
        runOnUiThread(() -> {
            if (!closed) run.run();
        });
    }

    // ------------------------------------------------------ procura

    private void scan() {
        worker.execute(() -> {
            PhoneScan scan = new PhoneScan(
                    Environment.getExternalStorageDirectory(),
                    System.currentTimeMillis(), () -> closed);
            if (!PhoneIndex.addTo(getApplicationContext(), scan)) {
                scan.walk();
            }
            scan.sort();
            for (Kind kind : Kind.values()) {
                if (kind != Kind.DUPLICATES) {
                    cleaner.put(kind, scan.of(kind));
                }
            }
            onUi(this::showTools);
            scan.findDuplicates(percent -> {
                if (percent == compared) return;
                compared = percent;
                onUi(this::showCompared);
            });
            cleaner.put(Kind.DUPLICATES, scan.of(Kind.DUPLICATES));
            // Entretanto pode ter-se apagado alguma coisa.
            cleaner.dropGone();
            onUi(this::showTools);
        });
    }

    /** So o texto do cartao: refazer todos piscava. */
    private void showCompared() {
        if (comparing != null) {
            comparing.setText(getString(R.string.cleanup_comparing,
                    compared));
        }
    }

    private void measureCache() {
        Thread measure = new Thread(() -> {
            long size = AppCache.size(getCacheDir(),
                    System.currentTimeMillis());
            onUi(() -> {
                cacheSize = size;
                showTools();
            });
        });
        measure.start();
    }

    // -------------------------------------------------- ferramentas

    private void showTools() {
        showSpace();
        tools.removeAllViews();
        comparing = null;
        card(R.string.cleanup_cache, R.drawable.ic_broom, 0,
                getString(cacheSize < 0 ? R.string.cleanup_searching
                        : cacheSize == 0 ? R.string.cleanup_nothing
                        : R.string.cleanup_cache_detail),
                cacheSize,
                cacheSize > 0 ? this::confirmClearCache : null);
        if (!StoragePaths.hasAccess()) {
            card(R.string.cleanup_access, R.drawable.ic_lock,
                    COLORS[1], getString(R.string.cleanup_access_detail),
                    0, () -> StorageAccessGate.ask(this, this::toast,
                            () -> { }));
            return;
        }
        for (Kind kind : Kind.values()) {
            List<CleanFile> files = cleaner.of(kind);
            boolean some = files != null && !files.isEmpty();
            View card = card(NAMES[kind.ordinal()], ICONS[kind.ordinal()],
                    COLORS[kind.ordinal()], files == null
                            ? getString(R.string.cleanup_searching)
                            : some ? getResources().getQuantityString(
                                    R.plurals.cleanup_files, files.size(),
                                    files.size())
                            : getString(R.string.cleanup_nothing),
                    some ? bytes(files) : 0,
                    some ? () -> showFiles(kind) : null);
            // So depois de os outros aparecerem se comparam estes.
            if (kind == Kind.DUPLICATES && files == null
                    && cleaner.of(Kind.LARGE) != null) {
                comparing = card.findViewById(R.id.cleanup_tool_detail);
                showCompared();
            }
        }
    }

    private void showSpace() {
        long free = 0;
        long total = 0;
        try {
            StatFs space = new StatFs(Environment
                    .getExternalStorageDirectory().getPath());
            free = space.getAvailableBytes();
            total = space.getTotalBytes();
        } catch (RuntimeException unavailable) {
            Quiet.note(unavailable);
        }
        ((TextView) findViewById(R.id.cleanup_free)).setText(getString(
                R.string.cleanup_free, FormatUtils.formatSize(free)));
        ((TextView) findViewById(R.id.cleanup_total)).setText(getString(
                R.string.cleanup_total,
                FormatUtils.formatSize(total - free),
                FormatUtils.formatSize(total)));
        int used = total == 0 ? 0
                : (int) ((total - free) * 1000 / total);
        ((ProgressBar) findViewById(R.id.cleanup_used))
                .setProgress(used);
        ((TextView) findViewById(R.id.cleanup_percent)).setText(
                getString(R.string.cleanup_percent, used / 10));
    }

    /** color 0: amarelo da app. Sem onClick, o cartao fica apagado. */
    private View card(int name, int icon, int color, String detail,
                      long bytes, Runnable onClick) {
        View card = getLayoutInflater().inflate(
                R.layout.item_cleanup_tool, tools, false);
        ImageView image = card.findViewById(R.id.cleanup_tool_icon);
        image.setImageResource(icon);
        image.setColorFilter(color == 0 ? getColor(R.color.on_primary)
                : Color.WHITE);
        View circle = card.findViewById(R.id.cleanup_tool_circle);
        if (color != 0) {
            circle.setBackgroundTintList(ColorStateList.valueOf(color));
        }
        ((TextView) card.findViewById(R.id.cleanup_tool_name))
                .setText(name);
        ((TextView) card.findViewById(R.id.cleanup_tool_detail))
                .setText(detail);
        ((TextView) card.findViewById(R.id.cleanup_tool_size)).setText(
                bytes > 0 ? FormatUtils.formatSize(bytes) : "");
        if (onClick == null) {
            circle.setAlpha(0.45f);
            card.findViewById(R.id.cleanup_tool_arrow)
                    .setVisibility(View.GONE);
        } else {
            card.setOnClickListener(v -> onClick.run());
        }
        tools.addView(card);
        return card;
    }

    private static long bytes(List<CleanFile> files) {
        long bytes = 0;
        for (CleanFile one : files) bytes += one.size;
        return bytes;
    }

    private String count(int plural, List<CleanFile> files) {
        return getResources().getQuantityString(plural, files.size(),
                files.size(), FormatUtils.formatSize(bytes(files)));
    }

    // ------------------------------------------------ cache da app

    private void confirmClearCache() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.cleanup_cache)
                .setMessage(R.string.cleanup_cache_message)
                .setPositiveButton(R.string.cleanup_clear,
                        (d, w) -> clearCache())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void clearCache() {
        cacheSize = -1;
        showTools();
        // Vale para todas as janelas do navegador da app.
        WebView browser = new WebView(this);
        browser.clearCache(true);
        browser.destroy();
        new Thread(() -> AppCache.clear(getCacheDir(),
                System.currentTimeMillis())).start();
        tools.postDelayed(() -> {
            if (!closed) measureCache();
        }, BROWSER_CLEAR_MS);
    }

    // ---------------------------------------------------- ficheiros

    /** null volta as ferramentas. */
    private void showFiles(Kind kind) {
        open = kind;
        boolean files = kind != null;
        findViewById(R.id.cleanup_tools_scroll).setVisibility(
                files ? View.GONE : View.VISIBLE);
        findViewById(R.id.cleanup_files).setVisibility(
                files ? View.VISIBLE : View.GONE);
        selectAll.setVisibility(files ? View.VISIBLE : View.GONE);
        title.setText(files ? NAMES[kind.ordinal()]
                : R.string.cleanup_title);
        title.setTextSize(files ? 20 : 24);
        if (!files) {
            showTools();
            return;
        }
        ((TextView) findViewById(R.id.cleanup_hint))
                .setText(HINTS[kind.ordinal()]);
        adapter.show(cleaner.of(kind));
        ((ListView) findViewById(R.id.cleanup_list)).setSelection(0);
        showSelection();
    }

    private void showSelection() {
        List<CleanFile> chosen = adapter.chosen();
        selectAll.setText(adapter.isAllChosen()
                ? R.string.recents_deselect_all
                : R.string.recents_select_all);
        boolean ready = !deleting && !chosen.isEmpty();
        delete.setEnabled(ready);
        delete.setAlpha(ready ? 1f : 0.5f);
        delete.setText(deleting ? getString(R.string.cleanup_deleting)
                : chosen.isEmpty() ? getString(R.string.cleanup_choose)
                : count(R.plurals.cleanup_delete, chosen));
    }

    private void confirmDelete() {
        List<CleanFile> chosen = adapter.chosen();
        if (deleting || chosen.isEmpty()) return;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.cleanup_delete_title)
                .setMessage(count(R.plurals.cleanup_delete_message,
                        chosen))
                .setPositiveButton(R.string.menu_delete,
                        (d, w) -> delete(chosen))
                .setNegativeButton(R.string.cancel, null)
                .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setTextColor(getColor(R.color.error));
    }

    private void delete(List<CleanFile> chosen) {
        deleting = true;
        showSelection();
        // Fora da fila da procura, que pode ainda estar a comparar
        // duplicados.
        new Thread(() -> {
            Cleaner.Outcome outcome = Cleaner.delete(chosen, done ->
                    onUi(() -> delete.setText(getString(
                            R.string.cleanup_deleting_count, done,
                            chosen.size()))));
            cleaner.dropGone();
            if (!outcome.paths.isEmpty()) {
                // A galeria e as listas da app deixam de os mostrar.
                MediaScannerConnection.scanFile(getApplicationContext(),
                        outcome.paths.toArray(new String[0]), null, null);
                MusicLibrary.refresh(getApplicationContext(), () -> { });
                VideoLibrary.refresh(getApplicationContext(), () -> { });
            }
            onUi(() -> showOutcome(outcome));
        }).start();
    }

    private void showOutcome(Cleaner.Outcome outcome) {
        deleting = false;
        String text = getString(R.string.cleanup_freed,
                FormatUtils.formatSize(outcome.bytes));
        if (outcome.failed > 0) {
            String failed = getResources().getQuantityString(
                    R.plurals.cleanup_failed, outcome.failed,
                    outcome.failed);
            text = outcome.bytes > 0 ? text + " " + failed : failed;
        }
        toast(text);
        if (open == null) {
            showTools();
        } else {
            showFiles(cleaner.of(open).isEmpty() ? null : open);
        }
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }
}
