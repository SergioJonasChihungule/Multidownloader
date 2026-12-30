package com.sergio.multidownload.ui;

import com.sergio.multidownload.ui.status.StatusController;

import com.sergio.multidownload.ui.music.EditTagsDialog;
import com.sergio.multidownload.ui.music.MusicController;

import com.sergio.multidownload.ui.video.VideosController;

import com.sergio.multidownload.ui.recents.RecentsController;

import com.sergio.multidownload.ui.vault.VaultController;

import com.sergio.multidownload.download.engine.PausedJobs;

import com.sergio.multidownload.download.engine.StaleStateCleaner;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.webkit.CookieManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.Lang;
import com.sergio.multidownload.download.engine.YtDlpService;
import com.sergio.multidownload.music.MusicService;
import com.sergio.multidownload.music.MusicLibrary;
import com.sergio.multidownload.music.Track;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.recognize.Song;
import com.sergio.multidownload.ui.browser.BrowserController;
import com.sergio.multidownload.ui.browser.MediaRanker;
import com.sergio.multidownload.ui.browser.PlatformShortcuts;
import com.sergio.multidownload.ui.cleanup.CleanupActivity;
import com.sergio.multidownload.ui.clip.SongVideoDialog;
import com.sergio.multidownload.ui.download.DownloadOptionsDialog;
import com.sergio.multidownload.ui.download.PlaylistDialog;
import com.sergio.multidownload.ui.download.StorageAccessGate;
import com.sergio.multidownload.ui.home.HomeController;
import com.sergio.multidownload.ui.home.VideoSearchController;
import com.sergio.multidownload.ui.identify.IdentifyController;
import com.sergio.multidownload.ui.identify.IdentifyService;
import com.sergio.multidownload.ui.identify.SongHistoryDialog;
import com.sergio.multidownload.ui.nav.BottomNavController;
import com.sergio.multidownload.video.Video;
import com.sergio.multidownload.video.VideoLibrary;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * MultiDownloader (protótipo versátil).
 *
 * Aceita links colados ou partilhados a partir de outras apps. Resolve links
 * diretos para ficheiros de vídeo e páginas públicas que expõem o vídeo em
 * metadados Open Graph / Twitter Card / JSON-LD ou em elementos <video>.
 * Não contorna login, privacidade ou DRM: quando a plataforma não expõe um
 * ficheiro acessível, a app explica isso ao utilizador.
 *
 * Orquestra os ecras: Inicio (ui.home.HomeController), Mais/
 * navegador (ui.browser.BrowserController), Musica
 * (MusicController), Video (VideosController), Recentes
 * (RecentsController), Estados
 * (StatusController) e Cofre (VaultController), com a barra
 * inferior em ui.nav.BottomNavController e o dialogo de
 * download em ui.download. Comportamento inalterado.
 */
public class MainActivity extends Activity {
    private final ExecutorService executor =
            Executors.newSingleThreadExecutor();
    public final Handler uiHandler = new Handler(Looper.getMainLooper());
    private SharedPreferences preferences;
    private FrameLayout frame;
    private ScrollView homeScroll;
    public android.widget.ImageButton fab;
    public LinearLayout bottomNav;

    public final MusicController music = new MusicController(this);
    public final VideosController gallery = new VideosController(this);
    public final RecentsController recents = new RecentsController(this);
    public final StatusController estados = new StatusController(this);
    public final VaultController cofre = new VaultController(this);

    private final OpenedMedia opened = new OpenedMedia(this);
    private final IdentifyController identify =
            new IdentifyController(this, new IdentifyController.Host() {
                @Override public boolean onListening() {
                    boolean playing = music.isPlaying();
                    music.pause();
                    return playing;
                }
                @Override public void resumeMusic() { music.resume(); }
                @Override public void playSong(Song song) {
                    showSongVideo(song.title, song.artist);
                }
            });
    private SongVideoDialog songVideo;
    private android.app.Dialog songHistory;

    private final BottomNavController nav =
            new BottomNavController(this, this::onNavClicked);
    private final HomeController home = new HomeController(
            this, uiHandler, executor, new HomeController.Host() {
                @Override public boolean ensureStorageAccess(
                        Runnable proceed) {
                    return MainActivity.this
                            .ensureStorageAccess(proceed);
                }
                @Override public void showDownloadOptions(
                        String url, String cookies,
                        Runnable afterStart) {
                    MainActivity.this.showDownloadOptions(
                            url, cookies, afterStart);
                }
                @Override public void showPlaylist(String url) {
                    PlaylistDialog.show(MainActivity.this, url,
                            () -> onNavClicked(3), downloadHost());
                }
                @Override public void openBrowser(String url) {
                    browser.open(url);
                }
                @Override public void toast(String text) {
                    MainActivity.this.toast(text);
                }
                @Override public void onOpenRecents() {
                    // Nada por cima dos Recentes: um leitor aberto
                    // tapava-os e o toque parecia nao fazer nada.
                    music.closePlayer();
                    if (cofre.isRecentPlayerVisible()) {
                        recents.onBack();
                    }
                    onNavClicked(3);
                }
                @Override public void onLinkReceived() {
                    videos.closeResults();
                }
            });
    // Video da pesquisa aberto no navegador: voltar regressa
    // aos resultados.
    private boolean openedFromSearch;
    private final VideoSearchController videos =
            new VideoSearchController(this, uiHandler,
                    new VideoSearchController.Host() {
                        @Override public void showDownloadOptions(
                                String url, String cookies) {
                            MainActivity.this.showDownloadOptions(
                                    url, cookies, null);
                        }
                        @Override public void openVideo(String url) {
                            browser.open(url);
                            openedFromSearch = true;
                        }
                        @Override public void openRecents() {
                            onNavClicked(3);
                        }
                        @Override public void onLink() {
                            home.startDownload();
                        }
                        @Override public void onPaste(String url) {
                            home.pasteLink(url);
                        }
                        @Override public boolean isHomeVisible() {
                            return nav.selected() == 0;
                        }
                        @Override public void toast(String text) {
                            MainActivity.this.toast(text);
                        }
                    });
    private final BrowserController browser =
            new BrowserController(this, uiHandler, executor,
                    new BrowserController.Host() {
                        @Override public void selectNav(int index) {
                            MainActivity.this.selectNav(index);
                        }
                        @Override public void showDownloadOptions(
                                String url, String cookies,
                                Runnable afterStart) {
                            MainActivity.this.showDownloadOptions(
                                    url, cookies, afterStart);
                        }
                        @Override public boolean ensureStorageAccess(
                                Runnable proceed) {
                            return MainActivity.this
                                    .ensureStorageAccess(proceed);
                        }
                        @Override public boolean isBusy() {
                            return home.isBusy();
                        }
                        @Override public void setStatus(String text) {
                            home.setStatus(text);
                        }
                        @Override public void toast(String text) {
                            MainActivity.this.toast(text);
                        }
                        @Override public String linkInputText() {
                            return home.linkText();
                        }
                        @Override public void allowScreenshots() {
                            if (!cofre.isVisible()) {
                                applyScreenshotPolicy(false);
                            }
                        }
                    },
                    new MediaRanker(this, new MediaRanker.Host() {
                        @Override public void setStatus(String text) {
                            home.setStatus(text);
                        }
                        @Override public void onProgress(int percent) {
                            home.onProgress(percent);
                        }
                    }));

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Lang.update(this);
        // Arranque fora do Cofre: captura permitida desde o
        // primeiro frame (nunca herdar FLAG_SECURE).
        applyScreenshotPolicy(false);
        // Sem veu do sistema sobre a barra inferior (era parte
        // do aspecto deslavado na captura em modo claro).
        getWindow().setNavigationBarContrastEnforced(false);
        // Pre-aquecer yt-dlp + FFmpeg e a actualizacao diaria em
        // fundo: o primeiro download ja nao paga isso no
        // «A preparar» (uma vez por processo, com cadeado).
        YtDlpService.prewarm(this);
        preferences = getSharedPreferences("multidownload", MODE_PRIVATE);
        StaleStateCleaner.reconcileGhosts(this);
        // Pausados de antes de um reinicio/morte do processo:
        // restaurar como Pausado com \u25b6 pronto mesmo que o
        // BootReceiver nao tenha corrido.
        PausedJobs.restorePausedOnBootOrOpen(this);
        buildUi();
        // Ja aberto antes de a Activity ser recriada: nao repete.
        boolean openMedia = savedInstanceState == null
                && OpenedMedia.isIn(getIntent());
        // Notificacoes pedidas logo na entrada da app; nao por cima
        // de um ficheiro que outra app mandou abrir.
        boolean notificationsGranted = Build.VERSION.SDK_INT < 33
                || checkSelfPermission(
                        "android.permission.POST_NOTIFICATIONS")
                        == android.content.pm.PackageManager
                                .PERMISSION_GRANTED;
        if (!notificationsGranted && !openMedia) {
            requestPermissions(new String[]{
                    "android.permission.POST_NOTIFICATIONS"}, 7);
        }
        if (notificationsGranted && !openMedia
                && !android.os.Environment.isExternalStorageManager()
                && !preferences.getBoolean("all_files_asked", false)) {
            preferences.edit().putBoolean("all_files_asked", true).apply();
            StorageAccessGate.ask(this, this::toast, () -> { });
        }
        home.startProgressLoop();
        // Musicas e videos prontos antes de se abrir o separador.
        if (StoragePaths.hasAccess()) {
            MusicLibrary.refresh(this, () -> { });
            VideoLibrary.refresh(this, () -> { });
        }
        if (openMedia) {
            opened.open(getIntent());
        } else if (!handleCompletedNotification(getIntent())
                && !handleSongNotification(getIntent())
                && !handleMusicNotification(getIntent())) {
            home.handleIntent(getIntent());
        }
        home.refreshHistory();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (OpenedMedia.isIn(intent)) {
            opened.open(intent);
        } else if (!handleCompletedNotification(intent)
                && !handleSongNotification(intent)
                && !handleMusicNotification(intent)) {
            home.handleIntent(intent);
        }
    }

    /** Clique na notificacao de download concluido: abre
     *  o ficheiro no leitor interno (Recentes por baixo,
     *  voltar fecha para a lista). Consome o extra para
     *  uma recriacao da Activity nao reabrir o leitor. */
    private boolean handleCompletedNotification(Intent intent) {
        if (intent == null
                || !intent.hasExtra("open_download_id")) {
            return false;
        }
        long downloadId =
                intent.getLongExtra("open_download_id", -1);
        intent.removeExtra("open_download_id");
        intent.removeExtra("open_recents");
        if (downloadId < 0) return false;
        applyScreenshotPolicy(false);
        browser.close();
        music.hidePanel();
        gallery.hidePanel();
        estados.hidePanel();
        cofre.hidePanel();
        recents.openCompleted(downloadId);
        return true;
    }

    /** Audio que outra app mandou abrir. */
    void playOpened(Track track) {
        showTabForOpened(2);
        music.playFromOutside(track);
    }

    /** Video que outra app mandou abrir. */
    void playOpened(Video video) {
        showTabForOpened(4);
        gallery.playFromOutside(video);
    }

    private void showTabForOpened(int index) {
        if (cofre.isRecentPlayerVisible()) recents.onBack();
        onNavClicked(index);
    }

    private void showSongVideo(String title, String artist) {
        music.pause();
        if (songVideo != null) songVideo.close();
        songVideo = new SongVideoDialog(this, title, artist,
                this::showDownloadOptions);
        songVideo.show();
    }

    /** Toque na musica reconhecida pelo mosaico: abre o video. */
    private boolean handleSongNotification(Intent intent) {
        if (intent == null || !intent.hasExtra(
                IdentifyService.EXTRA_TITLE)) return false;
        String title =
                intent.getStringExtra(IdentifyService.EXTRA_TITLE);
        String artist =
                intent.getStringExtra(IdentifyService.EXTRA_ARTIST);
        intent.removeExtra(IdentifyService.EXTRA_TITLE);
        if (cofre.isRecentPlayerVisible()) recents.onBack();
        gallery.closePlayer();
        // Sai do Cofre, que nao pode ficar aberto por baixo.
        if (cofre.isVisible()) onNavClicked(0);
        showSongVideo(title, artist);
        return true;
    }

    /** Toque na notificacao da musica: abre o reprodutor. */
    private boolean handleMusicNotification(Intent intent) {
        if (intent == null
                || !intent.hasExtra(MusicService.EXTRA_OPEN)) {
            return false;
        }
        intent.removeExtra(MusicService.EXTRA_OPEN);
        if (cofre.isRecentPlayerVisible()) recents.onBack();
        gallery.closePlayer();
        // Sai do Cofre, que nao pode ficar aberto por baixo.
        if (cofre.isVisible()) onNavClicked(2);
        music.openFromNotification();
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int request,
            String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == IdentifyController.PERMISSION_REQUEST) {
            identify.onPermissionResult();
        }
    }

    @Override
    protected void onStop() {
        identify.onStop();
        if (songVideo != null) songVideo.onStop();
        cofre.onActivityStop();
        gallery.onStop();
        music.onStop();
        opened.onStop();
        super.onStop();
    }

    @Override
    protected void onStart() {
        super.onStart();
        music.onStart();
        gallery.onStart();
        opened.onStart();
        if (!cofre.isVisible()) applyScreenshotPolicy(false);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) videos.checkClipboard();
        // Samsung/A26: a camada segura pode sobreviver ao
        // clearFlags feito na mesma frame em que o painel do
        // Cofre saiu; ao recuperar foco fora do Cofre, limpa
        // outra vez ja com a janela relayoutada.
        if (hasFocus && !cofre.isVisible()) {
            applyScreenshotPolicy(false);
        }
    }

    @Override
    protected void onPause() {
        // Watcher do FAB (16x/s) nao corre com a app em segundo plano.
        browser.stopWatcher();
        // Sair da app tambem para video/carregamento do site.
        if (browser.isSiteOpen()) browser.pauseMedia(true);
        CookieManager.getInstance().flush();
        gallery.onPause();
        cofre.onActivityPause();
        super.onPause();
    }

    /** Janela flutuante do video dos Recentes ou da aba Video. */
    @Override
    public void onPictureInPictureModeChanged(boolean floating,
            android.content.res.Configuration newConfig) {
        super.onPictureInPictureModeChanged(floating, newConfig);
        if (gallery.isPlayerVisible()) {
            gallery.onFloatingModeChanged(floating);
        } else {
            cofre.onFloatingModeChanged(floating);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (browser.isPanelVisible()) {
            // Retoma a pagina guardada sem recarregar, mas nao
            // por tras dos Estados/Cofre (dentro do Mais).
            if (browser.isSiteOpen()
                    && !browser.isShortcutsVisible()
                    && !estados.isVisible() && !cofre.isVisible()) {
                browser.resumeMedia(true);
            }
            browser.restartWatcher();
        }
        if (estados.isVisible()) estados.refresh(false);
        // Fora do Cofre a captura volta a ser permitida, mesmo
        // que a saida anterior nao tenha passado por hidePanel.
        if (!cofre.isVisible()) applyScreenshotPolicy(false);
        cofre.onActivityResume();
        // Autorizacao concedida nas Definicoes: limpeza de
        // orfaos que ficou por fazer sem acesso corre agora.
        YtDlpService.cleanupOrphansAsync(this);
        // Progresso animado preso de download ja concluido
        // nao sobrevive a voltar a app.
        StaleStateCleaner.cleanupStaleNotifications(this);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode,
                                    Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == IdentifyController.CAPTURE_REQUEST) {
            identify.onCaptureResult(resultCode, data);
        } else if (requestCode == EditTagsDialog.COVER_REQUEST) {
            music.onCoverPicked(resultCode == RESULT_OK && data != null
                    ? data.getData() : null);
        }
    }

    private void showSongHistory() {
        if (songHistory != null) songHistory.dismiss();
        songHistory = SongHistoryDialog.show(this, song ->
                showSongVideo(song.title, song.artist));
    }

    @Override
    protected void onDestroy() {
        identify.close();
        if (songHistory != null) songHistory.dismiss();
        if (songVideo != null) songVideo.close();
        cofre.lock();
        // O lock nao fecha o leitor dos Recentes (sair/
        // voltar); destruida a Activity, tem de libertar
        // o MediaPlayer ou o som fica sem UI.
        cofre.onActivityDestroy();
        gallery.release();
        videos.destroy();
        uiHandler.removeCallbacksAndMessages(null);
        music.release();
        executor.shutdownNow();
        browser.destroy();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ UI

    public int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    public void selectNav(int index) {
        nav.select(index);
        if (index == 0) videos.checkClipboard();
        music.refreshMini();
    }

    public int selectedNav() { return nav.selected(); }

    /** Barra inferior em modo selecao dos Recentes. */
    public void showSelectionNav(Runnable onDelete, Runnable onRemove,
                          Runnable onShare, Runnable onLock,
                          boolean onlyRemove) {
        nav.showSelectionNav(onDelete, onRemove, onShare, onLock,
                onlyRemove);
    }

    /** Barra inferior em modo selecao do Cofre. */
    public void showVaultSelectionNav(Runnable onDelete,
                               Runnable onRestore) {
        nav.showVaultSelectionNav(onDelete, onRestore);
    }

    public void restoreBottomNav() {
        nav.restoreBottomNav();
    }

    /** Barra inferior em modo selecao da Musica e do Video. */
    void showSelectionActions(
            java.util.List<BottomNavController.Action> actions) {
        nav.showActions(actions);
    }

    void restoreSelectionActions() { nav.restoreActions(); }

    public void restoreVaultSelectionNav() {
        nav.restoreVaultSelectionNav();
    }

    public boolean ensureStorageAccess(Runnable proceed) {
        return StorageAccessGate.ensure(this, proceed, this::toast);
    }

    private void showDownloadOptions(String url, String cookies,
                                     Runnable afterStart) {
        DownloadOptionsDialog.show(this, url, cookies, afterStart,
                downloadHost());
    }

    private DownloadOptionsDialog.Host downloadHost() {
        return new DownloadOptionsDialog.Host() {
            @Override public boolean ensureStorageAccess(
                    Runnable proceed) {
                return MainActivity.this.ensureStorageAccess(proceed);
            }
            @Override public void toast(String text) {
                MainActivity.this.toast(text);
            }
        };
    }


    public void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    /** Liga a interface definida em XML (res/layout) à lógica. */
    private void buildUi() {
        setContentView(R.layout.activity_main);
        frame = findViewById(R.id.root_frame);
        homeScroll = findViewById(R.id.home_scroll);
        home.bind(findViewById(R.id.video_search_input),
                findViewById(R.id.video_search_button),
                findViewById(R.id.progress_bar),
                findViewById(R.id.status_text),
                findViewById(R.id.history_text), preferences);
        videos.bind(preferences);
        LinearLayout browserPanel = findViewById(R.id.browser_panel);
        TextView browserStatus = findViewById(R.id.browser_status);
        View shortcutsPanel = findViewById(R.id.shortcuts_panel);
        android.webkit.WebView webView = findViewById(R.id.web_view);
        android.widget.EditText addressInput =
                findViewById(R.id.address_input);
        android.widget.Button addressGoButton =
                findViewById(R.id.address_go_button);
        bottomNav = findViewById(R.id.bottom_nav);
        fab = findViewById(R.id.fab);
        browser.bind(browserPanel, browserStatus, shortcutsPanel,
                webView, addressInput, addressGoButton, fab,
                bottomNav);
        browser.bindAddress();
        music.bind();
        gallery.bind();
        recents.bind();
        estados.bind();
        cofre.bind();
        // Edge-to-edge (targetSdk 36): sem insets a barra ficava
        // sob a navegacao do sistema, deslavada e sobreposta.
        // O padding inferior da nav (e a margem do FAB) passa a
        // incluir o inset inferior do sistema.
        frame.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(
                    android.view.WindowInsets.Type.systemBars());
            int bottom = bars.bottom;
            music.setInsets(bars.top, bottom);
            gallery.setTopInset(bars.top);
            bottomNav.setPadding(0, dp(6), 0, dp(8) + bottom);
            FrameLayout.LayoutParams lp =
                    (FrameLayout.LayoutParams) fab.getLayoutParams();
            lp.bottomMargin = dp(88) + bottom;
            fab.setLayoutParams(lp);
            return insets;
        });
        TextView[] navItems = new TextView[]{
                findViewById(R.id.nav_home),
                findViewById(R.id.nav_browser),
                findViewById(R.id.nav_music),
                findViewById(R.id.nav_recents),
                findViewById(R.id.nav_videos)};
        nav.bind(bottomNav, navItems);

        findViewById(R.id.identify_home).setOnClickListener(
                v -> identify.open());
        findViewById(R.id.identify_music).setOnClickListener(
                v -> identify.open());
        findViewById(R.id.identify_history_home).setOnClickListener(
                v -> showSongHistory());
        findViewById(R.id.identify_history_music).setOnClickListener(
                v -> showSongHistory());
        // FAB só no navegador, quando há vídeo detetado.
        fab.setOnClickListener(v -> browser.downloadDetected());
        findViewById(R.id.settings_button).setOnClickListener(v ->
                startActivity(new Intent(this,
                        SettingsActivity.class)));
        // Status Saver dentro do ecra Mais (plataformas).
        findViewById(R.id.status_entry).setOnClickListener(v -> {
            applyScreenshotPolicy(false);
            music.hidePanel();
            gallery.hidePanel();
            recents.hideRecents();
            cofre.hidePanel();
            estados.showStatus();
        });
        findViewById(R.id.vault_entry).setOnClickListener(v -> {
            music.hidePanel();
            gallery.hidePanel();
            recents.hideRecents();
            estados.hidePanel();
            cofre.showVault();
        });
        findViewById(R.id.cleanup_entry).setOnClickListener(v ->
                startActivity(new Intent(this,
                        CleanupActivity.class)));
        for (int i = 0; i < navItems.length; i++) {
            final int index = i;
            navItems[i].setOnClickListener(
                    v -> onNavClicked(index));
        }
        selectNav(0);
        browser.setupWebView();
        PlatformShortcuts.build(this,
                findViewById(R.id.shortcuts_grid),
                url -> browser.open(url));
    }

    /**
     * Capturas de ecra: permitidas em toda a app EXCETO dentro
     * do Cofre e nos dialogos de PIN. FLAG_SECURE so se poe
     * nesses sitios (VaultController/VaultPlayerController/
     * VaultPinDialog) e limpa-se em todas as outras telas --
     * antes so era limpo num caminho de saida do Cofre, e a
     * primeira tela do Mais herdava a proibicao.
     */
    public void applyScreenshotPolicy(boolean insideVault) {
        int secure = android.view.WindowManager.LayoutParams
                .FLAG_SECURE;
        // setFlags com mascara (nao add/clear soltos): o bit
        // fica exactamente como a politica manda.
        getWindow().setFlags(insideVault ? secure : 0, secure);
        android.view.View decor = getWindow().getDecorView();
        decor.requestLayout();
        if (!insideVault) {
            // Reaplicar no frame seguinte, ja com o painel do
            // Cofre GONE e a janela relayoutada: no A26 o
            // clearFlags na mesma frame da saida deixava a
            // camada segura posta e o Mais negava captura.
            // Se entretanto o Cofre reabriu, nao limpar.
            decor.post(() -> {
                if (!cofre.isVisible()) {
                    getWindow().setFlags(0, secure);
                    decor.requestLayout();
                }
            });
        }
        android.util.Log.i("MultiDownloader",
                "captura: FLAG_SECURE="
                        + ((getWindow().getAttributes().flags
                                & secure) != 0)
                        + " cofreVisivel=" + cofre.isVisible());
    }

    private void onNavClicked(int index) {
        // Nenhuma aba (incl. a primeira tela do Mais) nega captura.
        applyScreenshotPolicy(false);
        openedFromSearch = false;
        if (index == 0) {
            // Inicio tocado ja no Inicio: sai da pesquisa.
            if (nav.selected() == 0) videos.close();
            browser.close();
            recents.hideRecents();
            music.hidePanel();
            gallery.hidePanel();
            estados.hidePanel();
            cofre.hidePanel();
            selectNav(0);
        } else if (index == 1) {
            recents.hideRecents();
            music.hidePanel();
            gallery.hidePanel();
            estados.hidePanel();
            cofre.hidePanel();
            browser.onNavMore();
        } else if (index == 2) {
            browser.close();
            recents.hideRecents();
            gallery.hidePanel();
            estados.hidePanel();
            cofre.hidePanel();
            music.showMusic();
        } else if (index == 4) {
            browser.close();
            recents.hideRecents();
            music.hidePanel();
            estados.hidePanel();
            cofre.hidePanel();
            gallery.show();
        } else {
            browser.close();
            music.hidePanel();
            gallery.hidePanel();
            estados.hidePanel();
            cofre.hidePanel();
            recents.showRecents();
        }
    }

    @Override
    public void onBackPressed() {
        if (gallery.isPlayerVisible() && gallery.onBack()) return;
        if (music.onBack()) return;
        // Leitor interno dos Recentes: voltar fecha para a
        // lista, sem PIN (nao e o Cofre).
        if (cofre.isRecentPlayerVisible()) {
            recents.onBack();
            return;
        }
        if (recents.recentsPanel != null && recents.recentsPanel.getVisibility() == View.VISIBLE) {
            if (recents.onBack()) return;
            recents.hideRecents();
            return;
        }
        if (cofre.isVisible()) {
            if (cofre.onBack()) return;
            cofre.hidePanel();
            browser.showHome();
            return;
        }
        if (estados.isVisible()) {
            estados.hidePanel();
            browser.showHome();
            return;
        }
        if (gallery.isVisible()) {
            if (gallery.onBack()) return;
            gallery.hidePanel();
            selectNav(0);
            return;
        }
        if (music.musicPanel != null && music.musicPanel.getVisibility() == View.VISIBLE) {
            music.hidePanel();
            selectNav(0);
            return;
        }
        if (openedFromSearch && browser.isPanelVisible()) {
            openedFromSearch = false;
            browser.close();
            return;
        }
        if (browser.onBack()) return;
        if (videos.isOpen()) {
            videos.close();
            return;
        }
        super.onBackPressed();
    }
}
